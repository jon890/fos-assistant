package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.dto.BrowserBusyWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserHandedWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import com.bifos.assistant.browser.lock.application.dto.BrowserWork;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import com.bifos.assistant.browser.lock.application.port.BrowserOwnerLabels;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.browser.login.application.ReloginGate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

/** 브라우저의 주인 판정을 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「주인 판정」 이다. */
class BrowserOwnershipTest {

    private static final Long USER = 7L;
    private static final Long BROWSER_ID = 11L;

    private final TestClock clock = new TestClock();
    private final UserBrowserRepository browsers = mock(UserBrowserRepository.class);
    private final BrowserHumanStops stops = mock(BrowserHumanStops.class);
    private final AtomicBoolean cardOpen = new AtomicBoolean();
    private final AtomicBoolean approvedRun = new AtomicBoolean();
    private final BrowserHumanCards cards = (userId, since, activeAt) -> cardOpen.get() ? Set.of(new HumanCard("turn:1", 99L)) : Set.of();
    private static final BrowserWork AGENT_WORK = new BrowserWork("깃허브 이슈 등록", UUID.randomUUID(), null);
    private static final BrowserWork CARD_WORK = new BrowserWork("쿠팡 로그인", UUID.randomUUID(), UUID.randomUUID());
    private final AtomicBoolean labelsFail = new AtomicBoolean();
    private final AtomicReference<HolderState> holderState = new AtomicReference<>(HolderState.ACTIVE);
    private final BrowserSeats seats = mock(BrowserSeats.class);
    private UserBrowser browser;
    private BrowserTurns turns;
    private BrowserOwnership ownership;


    @BeforeEach
    void setUp() {
        browser = UserBrowser.create(USER, "p7", clock.instant());
        browser.beginStart(clock.instant());
        browser.markRunning(new BrowserRef("c1"), clock.instant());
        ReflectionTestUtils.setField(browser, "id", BROWSER_ID);
        when(browsers.findByUserIdOrderBySeatNoAsc(USER)).thenReturn(List.of(browser));
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, cards, userId -> approvedRun.get(), stops, clock, noOtherSeats());
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        turns = new BrowserTurns(charge, (userId, key, human) -> holderState.get(), event -> {
        }, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, Mockito.mock(BrowserScreenLifecycle.class), seats);
        ownership = new BrowserOwnership(new ReloginGate(), charge, turns, labelProvider());
    }


    /** 쥔 열쇠 turn:1 의 이름과 부탁 카드 둘을 답하는 이름 대역이다. */
    @SuppressWarnings("unchecked")
    private ObjectProvider<BrowserOwnerLabels> labelProvider() {
        BrowserOwnerLabels labels = new BrowserOwnerLabels() {
            @Override
            public Optional<Instant> handedAt(Long userId, UUID card) {
                return Optional.empty();
            }


            @Override
            public Optional<BrowserWork> work(Long userId, String holderKey) {
                if (labelsFail.get()) {
                    throw new IllegalStateException("db");
                }
                return "turn:1".equals(holderKey) ? Optional.of(AGENT_WORK) : Optional.empty();
            }


            @Override
            public Optional<BrowserHandedWork> handed(Long userId, Set<HumanCard> seatCards, Instant since, Instant humanActiveAt) {
                return seatCards.contains(new HumanCard("turn:1", 99L)) ? Optional.of(new BrowserHandedWork(CARD_WORK, 1)) : Optional.empty();
            }
        };
        ObjectProvider<BrowserOwnerLabels> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(labels);
        return provider;
    }


    @Test
    @DisplayName("아무도 쓰지 않으면 주인이 없고, 비서 일이 차례를 쥐면 주인이 비서이며 차례를 쥔 동안은 도구 호출 사이에도 그대로다")
    void agentOwnsWhileHoldingTurn() {
        assertThat(ownership.owner(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.NONE);

        turns.request(USER, "turn:1", 3L, false);

        assertThat(ownership.owner(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.AGENT);
        assertThat(BrowserOwner.AGENT.blocksHuman()).isTrue();
        assertThat(BrowserOwner.NONE.blocksHuman()).isTrue();
        assertThat(BrowserOwner.HUMAN.blocksHuman()).isFalse();
    }


    @Test
    @DisplayName("저장한 로그인으로 다시 로그인하는 동안 잡는 로그인 잠금은 주인을 바꾸지 않아 사람 차지가 아니다")
    void reloginLockDoesNotChangeOwner() throws Exception {
        BrowserLoginHold loginHold = BrowserHolds.login();
        turns.request(USER, "turn:1", 3L, false);

        try (var ignored = loginHold.guard(BrowserKeys.browser(USER), "LOGIN1")) {
            assertThat(loginHold.guarded(BrowserKeys.browser(USER))).contains("LOGIN1");
            assertThat(ownership.refreshed(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.AGENT);
            assertThat(ownership.human(BrowserKeys.browser(USER))).isFalse();
        }
    }


    @Test
    @DisplayName("사람이 원격 화면에 마지막으로 입력한 시각은 카드가 닫혀 사람 차지가 끝나도 남고, 입력한 적이 없으면 비어 있다")
    void lastHumanInputSurvivesClosedCard() {
        assertThat(ownership.lastHumanInput(BrowserKeys.browser(USER))).isEmpty();
        cardOpen.set(true);
        ownership.refreshed(new BrowserSeat(USER, 1));
        ownership.humanInput(new BrowserSeat(USER, 1));
        Optional<Instant> input = ownership.lastHumanInput(BrowserKeys.browser(USER));
        cardOpen.set(false);

        assertThat(ownership.refreshed(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.NONE);
        assertThat(ownership.lastHumanInput(BrowserKeys.browser(USER))).isPresent().isEqualTo(input);
    }


    @Test
    @DisplayName("승인한 실행이 돌면 주인이 승인한 실행이다")
    void approvedRunOwns() {
        approvedRun.set(true);
        turns.request(USER, "turn:1", 3L, false);

        assertThat(ownership.refreshed(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.APPROVED);
    }


    @Test
    @DisplayName("owner 보기는 비서면 쥔 열쇠의 일 이름, 부탁받은 차례면 HANDED 와 가장 최근 카드와 남은 수, 아무도 없으면 NONE 이다")
    void ownerViewCarriesWorkAndHumanKind() {
        assertThat(ownership.view(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwnerView.NOBODY);

        turns.request(USER, "turn:1", 3L, false);
        assertThat(ownership.view(new BrowserSeat(USER, 1))).isEqualTo(new BrowserOwnerView(BrowserOwner.AGENT, null, AGENT_WORK, 0));

        cardOpen.set(true);
        ownership.refreshed(new BrowserSeat(USER, 1));
        assertThat(ownership.view(new BrowserSeat(USER, 1))).isEqualTo(new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.HANDED, CARD_WORK, 1));
    }


    @Test
    @DisplayName("막은 일은 쥔 일의 이름과 하는 중인지 사용자를 기다리는지이고, 자기 열쇠나 다른 사용자에게는 비어 있다")
    void busyTellsWhoBlocks() {
        assertThat(ownership.busy(USER, "turn:2")).isEmpty();

        turns.request(USER, "turn:1", 3L, false);
        assertThat(ownership.busy(USER, "turn:2")).contains(new BrowserBusyWork("turn:1", AGENT_WORK, false, 0));
        assertThat(ownership.busy(USER, "turn:1")).as("자기가 쥔 자리는 막은 일이 아니다").isEmpty();
        assertThat(ownership.busy(8L, "turn:2")).as("다른 사용자의 일은 나오지 않는다").isEmpty();

        holderState.set(HolderState.HANDED);
        assertThat(ownership.busy(USER, "turn:2")).contains(new BrowserBusyWork("turn:1", AGENT_WORK, true, 0));
    }


    @Test
    @DisplayName("자리가 둘이면 막은 일은 그 일이 선 자리를 쥔 일이고, 다른 자리의 일은 막은 일로 알리지 않는다")
    void busyLooksAtOwnSeat() {
        when(seats.multipleAllowed()).thenReturn(true);
        when(seats.next(eq(USER), any())).thenReturn(Optional.empty(), Optional.of(2), Optional.empty());
        turns.request(USER, "turn:1", 3L, false);
        turns.request(USER, "turn:2", 4L, false);
        turns.request(USER, "turn:2", 4L, false);
        assertThat(turns.usable(USER, "turn:1")).isTrue();
        assertThat(turns.usable(USER, "turn:2")).as("둘째 자리를 받았다").isTrue();

        assertThat(ownership.busy(USER, "turn:2")).as("첫 자리의 일은 둘째 자리를 막지 않는다").isEmpty();
        assertThat(turns.blocking(USER, "turn:1")).contains("turn:1");
        assertThat(turns.blocking(USER, "turn:2")).contains("turn:2");
    }


    @Test
    @DisplayName("사람이 카드로 쓰는 중이면 막은 일은 그 카드이고, 이름을 읽지 못하면 이름 없이 상태만 준다")
    void busyTellsHumanCard() {
        turns.request(USER, "turn:1", 3L, false);
        labelsFail.set(true);
        assertThat(ownership.busy(USER, "turn:2")).contains(new BrowserBusyWork("turn:1", null, false, 0));

        labelsFail.set(false);
        cardOpen.set(true);
        ownership.refreshed(new BrowserSeat(USER, 1));
        assertThat(ownership.busy(USER, "turn:2")).contains(new BrowserBusyWork(null, CARD_WORK, true, 1));
    }


    @Test
    @DisplayName("일 이름을 읽지 못하면 이름 없이 주인만 보낸다")
    void ownerViewWithoutLabelWhenLabelsFail() {
        labelsFail.set(true);
        turns.request(USER, "turn:1", 3L, false);

        assertThat(ownership.view(new BrowserSeat(USER, 1))).isEqualTo(new BrowserOwnerView(BrowserOwner.AGENT, null, null, 0));
    }


    @Test
    @DisplayName("열린 넘기기 카드도 사람 차지를 만들고, 사람 차지가 새로 생길 때만 열린 중계 연결을 닫는다")
    void openCardMakesHumanChargeAndClosesRelaysOnce() {
        cardOpen.set(true);

        assertThat(ownership.refreshed(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.HUMAN);
        assertThat(ownership.refreshed(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.HUMAN);
        verify(stops, times(1)).stopAll(BROWSER_ID);

        cardOpen.set(false);
        assertThat(ownership.refreshed(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.NONE);
    }


    @Test
    @DisplayName("비서가 차례를 쥔 동안 넘기기 카드가 열려도 사건을 받기 전에는 마지막 판정을 쓰고, 사건을 받으면 주인이 사람이다")
    void openCardWinsOverAgentAfterEvent() {
        turns.request(USER, "turn:1", 3L, false);
        assertThat(ownership.owner(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.AGENT);

        cardOpen.set(true);
        assertThat(ownership.owner(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.AGENT);

        ownership.onOwnerChanged(new BrowserOwnerChanged(USER));

        assertThat(ownership.owner(new BrowserSeat(USER, 1))).isEqualTo(BrowserOwner.HUMAN);
        assertThat(ownership.human(BrowserKeys.browser(USER))).isTrue();
    }


    @Test
    @DisplayName("브라우저가 꺼져 있으면 사람 차지가 아니고 카드를 묻지 않는다")
    void stoppedBrowserHasNoCharge() {
        BrowserHumanCards asked = mock(BrowserHumanCards.class);
        UserBrowser stopped = UserBrowser.create(USER, "p7", clock.instant());
        when(browsers.findByUserIdOrderBySeatNoAsc(USER)).thenReturn(List.of(stopped));
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, asked, userId -> true, stops, clock, noOtherSeats());

        assertThat(charge.read(USER).human()).isFalse();
        verify(asked, never()).holding(anyLong(), any(), any());
    }


    @Test
    @DisplayName("사람 차지 동안의 원격 입력 시각을 카드 판정에 넘기고, 사람 차지가 끝나면 잊는다")
    void passesHumanInputToCards() {
        BrowserHumanCards asked = mock(BrowserHumanCards.class);
        when(asked.holding(any(), any(), any())).thenReturn(Set.of(new HumanCard("turn:1", 99L)));
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, asked, userId -> false, stops, clock, noOtherSeats());
        charge.refresh(USER);
        charge.humanInput(new BrowserSeat(USER, 1));

        charge.refresh(USER);
        verify(asked).holding(eq(USER), eq(browser.startedAt()), notNull());

        when(asked.holding(any(), any(), any())).thenReturn(Set.of());
        charge.refresh(USER);
        charge.refresh(USER);
        verify(asked, times(2)).holding(USER, browser.startedAt(), null);
    }


    @Test
    @DisplayName("승인한 구매가 도는 동안 오래된 카드의 화면을 열면 보기만 하고 그 실행을 끊지 않으며, 끝난 뒤 다시 열면 사람이 쓴다")
    void openingScreenDuringApprovedRunOnlyWatches() {
        AtomicBoolean approved = new AtomicBoolean(true);
        BrowserHumanCards old = (userId, since, activeAt) -> activeAt != null ? Set.of(new HumanCard("turn:1", 99L)) : Set.of();
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, old, userId -> approved.get(), stops, clock, noOtherSeats());
        BrowserOwnership owners = new BrowserOwnership(new ReloginGate(), charge, turns, mock());

        owners.screenOpened(BrowserKeys.browser(USER));
        assertThat(owners.screenOpens(BrowserKeys.browser(USER))).as("승인한 실행이 도는 동안은 보기 전용이라 다시 로그인을 멈추지 않는다").isZero();

        assertThat(charge.cached(USER).human()).isFalse();
        assertThat(charge.cached(USER).approved()).isTrue();
        verify(stops, never()).stopAll(any());

        approved.set(false);
        owners.screenOpened(BrowserKeys.browser(USER));
        assertThat(owners.screenOpens(BrowserKeys.browser(USER))).isEqualTo(1);
        assertThat(charge.cached(USER).human()).isTrue();
    }


    /** 브라우저가 하나인 사용자는 카드의 자리를 묻지 않는다. */
    @SuppressWarnings("unchecked")
    private static ObjectProvider<BrowserTurns> noOtherSeats() {
        ObjectProvider<BrowserTurns> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(mock(BrowserTurns.class));
        return provider;
    }
}
