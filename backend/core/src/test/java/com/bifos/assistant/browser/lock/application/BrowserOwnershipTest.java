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

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 브라우저의 주인 판정을 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「주인 판정」 이다. */
class BrowserOwnershipTest {

    private static final Long USER = 7L;
    private static final Long BROWSER_ID = 11L;

    private final TestClock clock = new TestClock();
    private final UserBrowserRepository browsers = mock(UserBrowserRepository.class);
    private final BrowserHumanHold holds = mock(BrowserHumanHold.class);
    private final AtomicBoolean cardOpen = new AtomicBoolean();
    private final AtomicBoolean approvedRun = new AtomicBoolean();
    private final BrowserHumanCards cards = (userId, since, activeAt) -> cardOpen.get();
    private UserBrowser browser;
    private BrowserTurns turns;
    private BrowserOwnership ownership;


    @BeforeEach
    void setUp() {
        browser = UserBrowser.create(USER, "p7", clock.instant());
        browser.beginStart(clock.instant());
        browser.markRunning("c1", clock.instant());
        ReflectionTestUtils.setField(browser, "id", BROWSER_ID);
        when(browsers.findByUserId(USER)).thenReturn(Optional.of(browser));
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, cards, userId -> approvedRun.get(), holds, clock);
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15));
        turns = new BrowserTurns(charge, (userId, key, human) -> HolderState.ACTIVE, event -> {
        }, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock);
        ownership = new BrowserOwnership(charge, turns);
    }


    @Test
    @DisplayName("아무도 쓰지 않으면 주인이 없고, 비서 일이 차례를 쥐면 주인이 비서이며 차례를 쥔 동안은 도구 호출 사이에도 그대로다")
    void agentOwnsWhileHoldingTurn() {
        assertThat(ownership.owner(USER)).isEqualTo(BrowserOwner.NONE);

        turns.request(USER, "turn:1", 3L, false);

        assertThat(ownership.owner(USER)).isEqualTo(BrowserOwner.AGENT);
        assertThat(BrowserOwner.AGENT.blocksHuman()).isTrue();
        assertThat(BrowserOwner.NONE.blocksHuman()).isFalse();
    }


    @Test
    @DisplayName("저장한 로그인으로 다시 로그인하는 동안 잡는 로그인 잠금은 주인을 바꾸지 않아 사람 차지가 아니다")
    void reloginLockDoesNotChangeOwner() throws Exception {
        BrowserLoginHold loginHold = new BrowserLoginHold();
        turns.request(USER, "turn:1", 3L, false);

        try (var ignored = loginHold.guard(USER, "LOGIN1")) {
            assertThat(loginHold.guarded(USER)).contains("LOGIN1");
            assertThat(ownership.refreshed(USER)).isEqualTo(BrowserOwner.AGENT);
            assertThat(ownership.human(USER)).isFalse();
        }
    }


    @Test
    @DisplayName("가져오기를 막는 승인한 실행이 돌면 주인이 승인한 실행이고, hold 사건의 approved 가 참이다")
    void approvedRunOwns() {
        approvedRun.set(true);
        turns.request(USER, "turn:1", 3L, false);

        assertThat(ownership.refreshed(USER)).isEqualTo(BrowserOwner.APPROVED);
        assertThat(BrowserOwnership.view(BrowserOwner.APPROVED)).isEqualTo(Map.of("human", false, "approved", true));
    }


    @Test
    @DisplayName("사람이 가져오면 비서가 차례를 쥐었어도 주인이 사람이고, 사건을 받기 전에는 마지막 판정을 쓴다")
    void humanTakeOverWinsOverAgent() {
        turns.request(USER, "turn:1", 3L, false);
        assertThat(ownership.owner(USER)).isEqualTo(BrowserOwner.AGENT);

        ReflectionTestUtils.setField(browser, "humanHeldAt", clock.instant());
        assertThat(ownership.owner(USER)).isEqualTo(BrowserOwner.AGENT);

        ownership.onOwnerChanged(new BrowserOwnerChanged(USER));

        assertThat(ownership.owner(USER)).isEqualTo(BrowserOwner.HUMAN);
        assertThat(ownership.human(USER)).isTrue();
        assertThat(BrowserOwnership.view(BrowserOwner.HUMAN)).isEqualTo(Map.of("human", true, "approved", false));
    }


    @Test
    @DisplayName("열린 넘기기 카드도 사람 차지를 만들고, 사람 차지가 새로 생길 때만 열린 중계 연결을 닫는다")
    void openCardMakesHumanChargeAndClosesRelaysOnce() {
        cardOpen.set(true);

        assertThat(ownership.refreshed(USER)).isEqualTo(BrowserOwner.HUMAN);
        assertThat(ownership.refreshed(USER)).isEqualTo(BrowserOwner.HUMAN);
        verify(holds, times(1)).closeRelays(BROWSER_ID);

        cardOpen.set(false);
        assertThat(ownership.refreshed(USER)).isEqualTo(BrowserOwner.NONE);
    }


    @Test
    @DisplayName("브라우저가 꺼져 있으면 사람 차지가 아니고 카드를 묻지 않는다")
    void stoppedBrowserHasNoCharge() {
        BrowserHumanCards asked = mock(BrowserHumanCards.class);
        UserBrowser stopped = UserBrowser.create(USER, "p7", clock.instant());
        when(browsers.findByUserId(USER)).thenReturn(Optional.of(stopped));
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, asked, userId -> true, holds, clock);

        assertThat(charge.human(USER)).isFalse();
        verify(asked, never()).holding(anyLong(), any(), any());
    }


    @Test
    @DisplayName("사람 차지 동안의 원격 입력 시각을 카드 판정에 넘기고, 사람 차지가 끝나면 잊는다")
    void passesHumanInputToCards() {
        BrowserHumanCards asked = mock(BrowserHumanCards.class);
        when(asked.holding(any(), any(), any())).thenReturn(true);
        BrowserHumanCharge charge = new BrowserHumanCharge(browsers, asked, userId -> false, holds, clock);
        charge.refresh(USER);
        charge.humanInput(USER);

        charge.refresh(USER);
        verify(asked).holding(eq(USER), eq(browser.startedAt()), notNull());

        when(asked.holding(any(), any(), any())).thenReturn(false);
        charge.refresh(USER);
        charge.refresh(USER);
        verify(asked, times(2)).holding(USER, browser.startedAt(), null);
    }
}
