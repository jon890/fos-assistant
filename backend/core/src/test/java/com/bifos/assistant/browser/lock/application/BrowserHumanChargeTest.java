package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.application.port.BrowserApprovedRuns;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 겹친 읽기가 사람 차지의 마지막 판정을 바꾸는 순서를 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「차례 줄의 바뀜」 이다. */
class BrowserHumanChargeTest {

    private static final Long USER = 7L;

    private final TestClock clock = new TestClock();
    private final UserBrowserRepository browsers = mock(UserBrowserRepository.class);
    private final BrowserHumanCards cards = mock(BrowserHumanCards.class);
    private BrowserHumanCharge charge;
    private BrowserTurns turns;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-05T00:00:00Z"));
        charge = new BrowserHumanCharge(browsers, cards, userId -> false, mock(BrowserHumanStops.class), clock, noOtherSeats());
        when(browsers.findByUserIdOrderBySeatNoAsc(USER)).thenReturn(List.of(browser()));
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        turns = new BrowserTurns(charge, (userId, key, human) -> HolderState.ACTIVE, event -> {
        }, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, mock(BrowserScreenLifecycle.class), mock(BrowserSeats.class));
    }


    @Test
    @DisplayName("카드가 열리기 전에 시작한 읽기가 열린 뒤에 끝나도 사람 차지를 덮지 않아 다른 일이 차례를 받지 못하고, 카드가 끝난 뒤 다시 읽으면 받는다")
    void staleReadDoesNotHideOpenedCard() {
        store(false);
        charge.refresh(USER);
        when(cards.holding(any(), any(), any())).thenAnswer(call -> {
            // 탭 확인이 카드가 열리기 전의 상태를 읽고 멈춘 사이 카드가 커밋되고, 그 사건이 사람 차지를 읽는다. 사람은 바로 화면에 입력한다
            store(true);
            charge.refresh(USER);
            charge.humanInput(new BrowserSeat(USER, 1));
            return Set.of();
        });

        charge.refresh(USER);

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(true);
        assertThat(turns.request(USER, "turn:1", null, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(turns.holder(USER)).isEmpty();
        assertThat(charge.read(USER).activeAt()).as("버린 읽기가 사람의 입력 시각도 지우지 않는다").isEqualTo(clock.instant());

        store(false);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).contains("turn:1");
    }


    @Test
    @DisplayName("마지막 판정이 없을 때 읽는 사이 카드가 열리면 버린 옛 값이 아니라 사람 차지를 답한다")
    void firstReadAnswersCardOpenedMeanwhile() {
        when(cards.holding(any(), any(), any())).thenAnswer(call -> {
            store(true);
            charge.refresh(USER);
            return Set.of();
        });

        assertThat(charge.known(USER)).map(HumanCharge::human).contains(true);
    }


    @Test
    @DisplayName("카드가 끝나기 전에 시작한 읽기가 끝난 뒤의 읽기 도중에 끝나 사람 차지를 적어도, 다시 읽어 카드가 끝난 것을 바로 알고 차례를 준다")
    void staleCardDoesNotHideItsEnd() {
        store(true);
        charge.refresh(USER);
        when(cards.holding(any(), any(), any())).thenAnswer(call -> {
            // 카드가 끝난 뒤의 읽기가 도는 사이, 끝나기 전의 상태를 읽고 멈췄던 탭 확인이 끝난다
            store(true);
            charge.refresh(USER);
            store(false);
            return Set.of();
        });

        charge.refresh(USER);

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(false);
        assertThat(turns.request(USER, "turn:1", null, false).granted()).isTrue();
    }


    @Test
    @DisplayName("사람 차지가 끝나기 전에 시작한 읽기가 끝난 뒤의 읽기보다 늦게 끝나도 옛 사람 차지로 덮지 않아, 넘겨받은 차례가 남는다")
    void lateHumanReadDoesNotHideRelease() {
        store(true);
        turns.request(USER, "subtask:1", null, true);
        when(cards.holding(any(), any(), any())).thenAnswer(call -> {
            // 앞 실행을 정리하는 훑기가 옛 카드를 읽고 멈춘 사이, 사람 차지가 끝나고 그 뒤의 훑기가 차례를 준다
            store(false);
            turns.refresh(USER);
            return Set.of(new HumanCard("turn:9", 99L));
        });

        turns.refresh(USER);

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(false);
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("트랜잭션이 묶인 읽기가 사람 차지로 읽었으면 도중에 사람 없음이 적혔어도 다시 읽지 않고 사람 차지를 남긴다")
    void boundHumanReadStaysHuman() {
        when(cards.holding(any(), any(), any())).thenAnswer(call -> {
            store(false);
            charge.refresh(USER);
            store(true);
            return Set.of(new HumanCard("turn:9", 99L));
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(charge.read(USER).human()).isTrue();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(true);
    }


    @Test
    @DisplayName("트랜잭션이 묶인 읽기는 다시 읽어도 같은 옛 상태를 받으므로, 도중에 카드가 열리면 다시 읽지 않고 사람 차지를 남긴다")
    void boundReadKeepsCardInsteadOfRereading() {
        store(false);
        charge.refresh(USER);
        when(cards.holding(any(), any(), any())).thenAnswer(call -> {
            store(true);
            charge.refresh(USER);
            // 같은 영속성 컨텍스트는 다시 읽어도 처음 올린 상태을 돌려준다
            store(false);
            return Set.of();
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(charge.read(USER).human()).isTrue();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(true);
        assertThat(turns.request(USER, "turn:1", null, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
    }


    /** 사람이 쥔 열린 넘기기 카드가 있는지를 정한다. */
    private void store(boolean held) {
        // 이미 답을 정한 자리를 다시 정할 때 앞의 답이 돌지 않게 doReturn 을 쓴다
        doReturn(held ? Set.of(new HumanCard("turn:9", 99L)) : Set.of()).when(cards).holding(any(), any(), any());
    }


    @Test
    @DisplayName("카드는 그 카드를 띄운 일의 자리만 사람 차지로 만들고, 그 자리의 중계만 닫는다")
    void cardHoldsOnlyTheSeatOfItsWork() {
        BrowserHumanStops stops = mock(BrowserHumanStops.class);
        BrowserTurns lines = mock(BrowserTurns.class);
        when(lines.usesSeat(USER, "turn:9", 2)).thenReturn(true);
        ObjectProvider<BrowserTurns> provider = noOtherSeats();
        when(provider.getObject()).thenReturn(lines);
        BrowserHumanCharge two = new BrowserHumanCharge(browsers, cards, userId -> false, stops, clock, provider);
        when(browsers.findByUserIdOrderBySeatNoAsc(USER)).thenReturn(List.of(browser(1, 11L), browser(2, 12L)));
        store(true);

        HumanCharge read = two.read(USER);

        assertThat(read.human()).as("합친 값").isTrue();
        assertThat(read.seat(1).human()).isFalse();
        assertThat(read.seat(2).human()).isTrue();
        verify(stops).stopAll(12L);
        verify(stops, never()).stopAll(11L);
    }


    @Test
    @DisplayName("한 브라우저의 결제가 도는 동안 그 화면만 보기 전용이고, 다른 브라우저에 입력한 때는 그 브라우저의 카드만 이어 센다")
    void approvalAndInputStayOnTheirSeat() {
        BrowserTurns lines = mock(BrowserTurns.class);
        when(lines.usesSeat(USER, "turn:9", 2)).thenReturn(true);
        when(lines.usesSeat(USER, "turn:5", 1)).thenReturn(true);
        ObjectProvider<BrowserTurns> provider = noOtherSeats();
        when(provider.getObject()).thenReturn(lines);
        BrowserApprovedRuns paying = new BrowserApprovedRuns() {
            @Override
            public boolean running(long userId) {
                return true;
            }


            @Override
            public Set<String> works(long userId) {
                return Set.of("turn:5");
            }
        };
        BrowserHumanCharge two = new BrowserHumanCharge(browsers, cards, paying, mock(BrowserHumanStops.class), clock, provider);
        when(browsers.findByUserIdOrderBySeatNoAsc(USER)).thenReturn(List.of(browser(1, 11L), browser(2, 12L)));
        store(false);

        assertThat(two.read(USER).seat(1).approved()).as("결제가 도는 자리").isTrue();
        assertThat(two.read(USER).seat(2).approved()).as("다른 자리").isFalse();

        store(true);
        two.screenOpened(new BrowserSeat(USER, 1));
        assertThat(two.screenOpens(new BrowserSeat(USER, 1))).as("결제 중인 화면은 보기 전용으로 열린다").isZero();
        two.screenOpened(new BrowserSeat(USER, 2));
        assertThat(two.screenOpens(new BrowserSeat(USER, 2))).isEqualTo(1);
        assertThat(two.read(USER).seat(1).activeAt()).isNull();
        assertThat(two.read(USER).seat(2).activeAt()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("방금 연 둘째 자리는 아직 켜지 않아 브라우저의 줄이 없어도, 첫 자리를 쥔 사람 때문에 막히지 않는다")
    void newlyOpenedSeatIsNotHeld() {
        BrowserTurns lines = mock(BrowserTurns.class);
        when(lines.usesSeat(USER, "turn:9", 1)).thenReturn(true);
        when(lines.seatCount(USER)).thenReturn(2);
        ObjectProvider<BrowserTurns> provider = noOtherSeats();
        when(provider.getObject()).thenReturn(lines);
        when(provider.getIfAvailable()).thenReturn(lines);
        BrowserHumanCharge two = new BrowserHumanCharge(browsers, cards, userId -> false, mock(BrowserHumanStops.class), clock, provider);
        store(true);

        HumanCharge read = two.read(USER);

        assertThat(read.seat(1).human()).isTrue();
        assertThat(read.seat(2).human()).isFalse();
    }


    private UserBrowser browser(int seatNo, Long id) {
        UserBrowser browser = UserBrowser.seat(USER, seatNo, "p" + id, clock.instant());
        browser.beginStart(clock.instant());
        browser.markRunning(new BrowserRef("c" + id), clock.instant());
        ReflectionTestUtils.setField(browser, "id", id);
        return browser;
    }


    private UserBrowser browser() {
        UserBrowser browser = UserBrowser.create(USER, "p7", clock.instant());
        browser.beginStart(clock.instant());
        browser.markRunning(new BrowserRef("c1"), clock.instant());
        ReflectionTestUtils.setField(browser, "id", 11L);
        return browser;
    }


    /** 브라우저가 하나인 사용자는 카드의 자리를 묻지 않는다. */
    @SuppressWarnings("unchecked")
    private static ObjectProvider<BrowserTurns> noOtherSeats() {
        return mock(ObjectProvider.class);
    }
}
