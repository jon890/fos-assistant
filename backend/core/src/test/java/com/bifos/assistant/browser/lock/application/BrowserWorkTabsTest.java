package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.dto.BrowserWorkEnded;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서 일마다 탭 하나를 쓰고 일이 끝나면 그 일의 탭을 닫는 것을 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「비서 일의 탭」, 「탭을 닫는 때」 다. */
class BrowserWorkTabsTest {

    private static final Long USER = 7L;
    private static final Instant STARTED = Instant.parse("2026-12-08T00:00:00Z");
    private static final URI CDP = URI.create("http://browser.test/");
    private final AtomicReference<String> holder = new AtomicReference<>();
    private final List<CdpTarget> pages = new ArrayList<>();
    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final CdpTargets targets = mock(CdpTargets.class);
    private final CdpConnector connector = mock(CdpConnector.class);
    private final BrowserKeptTabs keptTabs = mock(BrowserKeptTabs.class);
    private final BrowserLoginHold loginHold = mock(BrowserLoginHold.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final BrowserTabControl tabControl = mock(BrowserTabControl.class);
    private final BrowserQueuedApprovals approvals = mock(BrowserQueuedApprovals.class);
    private final TestClock clock = new TestClock();
    private BrowserWorkTabs workTabs;
    private BrowserWorkTabDriver driver;


    @BeforeEach
    void setUp() {
        when(turns.holder(anyLong())).thenAnswer(call -> Optional.ofNullable(holder.get()));
        UserBrowser browser = mock(UserBrowser.class);
        when(browser.startedAt()).thenReturn(STARTED);
        when(tabControl.running(USER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        when(targets.list(CDP)).thenAnswer(call -> List.copyOf(pages));
        when(loginHold.guarded(anyLong())).thenReturn(Set.of());
        workTabs = new BrowserWorkTabs(turns, approvals);
        BackgroundTasks now = mock(BackgroundTasks.class);
        when(now.start(anyString(), any())).thenAnswer(call -> {
            ((Runnable)call.getArgument(1)).run();
            return null;
        });
        clock.set(STARTED);
        driver = new BrowserWorkTabDriver(workTabs, tabControl, targets, connector, keptTabs, loginHold, owners, now, mock(UserBrowserService.class), new BrowserUsage(),
            LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5),
                Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15))),
            clock);
    }


    @Test
    @DisplayName("그 일이 연 탭은 그 일의 지금 탭이라 다음 열기가 다시 쓰고, 사람 탭이나 남긴 탭은 다시 쓰지 않는다")
    void reusesOwnTabOnly() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");
        assertThat(workTabs.reusable(USER, STARTED)).contains("A");

        workTabs.used(USER, Optional.of("turn:1"), "H");
        assertThat(workTabs.reusable(USER, STARTED)).isEmpty();
        workTabs.used(USER, Optional.of("turn:1"), "A");
        assertThat(workTabs.keep(USER, null, "A")).isTrue();
        assertThat(workTabs.reusable(USER, STARTED)).isEmpty();
        assertThat(workTabs.keep(USER, null, "H")).as("사람 탭은 남기지 않는다").isFalse();
    }


    @Test
    @DisplayName("다른 일의 탭과 닫을 탭은 목록에서 빠지고, 차례를 쥔 일이 쓰면 그 탭을 넘겨받는다")
    void hidesOtherWorkTabsAndHandsOver() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");
        holder.set("subtask:2");

        assertThat(workTabs.hidden(USER, STARTED)).containsExactly("A");
        workTabs.used(USER, Optional.of("subtask:2"), "A");
        assertThat(workTabs.hidden(USER, STARTED)).isEmpty();
        assertThat(workTabs.ended(USER, "turn:1")).isEmpty();
        assertThat(workTabs.ended(USER, "subtask:2")).containsExactly("A");
    }


    @Test
    @DisplayName("차례를 쥔 쪽이 승인한 실행이면 카드를 띄운 일의 탭도 목록에서 빼지 않는다")
    void approvedRunSeesWorkTabs() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");
        holder.set("action:9");
        when(approvals.active(USER, "action:9")).thenReturn(true);

        assertThat(workTabs.hidden(USER, STARTED)).isEmpty();
    }


    @Test
    @DisplayName("일이 끝나기 직전에 연 새 창도 탭 목록을 먼저 읽어 그 일의 탭으로 붙인 뒤 함께 닫는다")
    void endedClosesLastPopup() {
        holder.set("turn:1");
        pages.add(new CdpTarget("A", "a", "https://a.example/"));
        workTabs.opened(USER, STARTED, "A");
        workTabs.learn(USER, STARTED, Set.of("A"), Map.of(), false);
        pages.add(new CdpTarget("P", "p", "https://p.example/"));
        when(connector.openers(CDP)).thenReturn(Map.of("P", "A"));
        holder.set(null);

        driver.onEnded(new BrowserWorkEnded(USER, "turn:1"));

        verify(targets).close(CDP, "A");
        verify(targets).close(CDP, "P");
    }


    @Test
    @DisplayName("일이 끝났을 때 탭 목록을 읽지 못해도 그 일의 탭 소유는 지워 닫을 탭으로 옮긴다")
    void endedClearsOwnerWhenListFails() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");
        holder.set(null);
        when(targets.list(CDP)).thenThrow(new IllegalStateException("tabs"));

        driver.onEnded(new BrowserWorkEnded(USER, "turn:1"));

        assertThat(workTabs.ended(USER, "turn:1")).isEmpty();
        assertThat(workTabs.closing(USER)).containsExactly("A");
    }


    @Test
    @DisplayName("차례를 쥐지 않은 일이 쓰겠다고 해도 지금 탭과 주인을 바꾸지 않는다")
    void notHolderDoesNotTakeTab() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");

        workTabs.used(USER, Optional.of("turn:9"), "A");

        assertThat(workTabs.ended(USER, "turn:1")).containsExactly("A");
    }


    @Test
    @DisplayName("그 일의 탭에서 연 새 창은 그 일의 지금 탭이 되고, 새 창이 닫히면 연 탭으로 돌아온다")
    void popupBecomesCurrentAndReturns() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");
        workTabs.learn(USER, STARTED, Set.of("A"), Map.of(), false);

        workTabs.learn(USER, STARTED, Set.of("A", "P"), Map.of("P", "A"), false);
        assertThat(workTabs.reusable(USER, STARTED)).contains("P");

        workTabs.learn(USER, STARTED, Set.of("A"), Map.of(), false);
        assertThat(workTabs.reusable(USER, STARTED)).contains("A");
    }


    @Test
    @DisplayName("사람 차지 동안 비서 탭에서 열린 새 창은 사람 탭이라 일이 끝나도 닫지 않는다")
    void popupDuringHumanIsHumanTab() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");
        workTabs.learn(USER, STARTED, Set.of("A"), Map.of(), true);

        workTabs.learn(USER, STARTED, Set.of("A", "P"), Map.of("P", "A"), false);

        assertThat(workTabs.ended(USER, "turn:1")).containsExactly("A");
    }


    @Test
    @DisplayName("맡아 둔 자리를 받은 열쇠는 앞 일의 탭을 함께 받는다")
    void handedOverMovesTabs() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");

        workTabs.handedOver(USER, "turn:1", "turn:5");

        assertThat(workTabs.ended(USER, "turn:1")).isEmpty();
        assertThat(workTabs.ended(USER, "turn:5")).containsExactly("A");
    }


    @Test
    @DisplayName("브라우저가 다시 켜지면 옛 기록을 지워 옛 탭 번호를 다시 쓰지 않는다")
    void restartForgets() {
        holder.set("turn:1");
        workTabs.opened(USER, STARTED, "A");

        assertThat(workTabs.reusable(USER, STARTED.plusSeconds(60))).isEmpty();
    }


    @Test
    @DisplayName("일이 끝나면 그 일의 탭을 닫고, 지킬 탭과 로그인 탭과 남긴 탭은 닫지 않으며, 사람 차지 동안은 아무것도 닫지 않고, 지킴이 풀린 탭은 resume-hold 뒤에 닫는다")
    void endedClosesOnlyFreeWorkTabs() {
        holder.set("turn:1");
        pages.addAll(List.of(new CdpTarget("A", "a", "https://a.example/"), new CdpTarget("B", "b", "https://b.example/"),
            new CdpTarget("C", "c", "https://c.example/"), new CdpTarget("K", "k", "https://k.example/")));
        for (String tab : List.of("A", "B", "C", "K")) {
            workTabs.opened(USER, STARTED, tab);
        }
        workTabs.used(USER, Optional.of("turn:1"), "K");
        workTabs.keep(USER, null, "K");
        when(keptTabs.kept(USER, "B", STARTED)).thenReturn(true);
        when(loginHold.guarded(USER)).thenReturn(Set.of("C"));
        when(owners.human(USER)).thenReturn(true);

        driver.onEnded(new BrowserWorkEnded(USER, "turn:1"));
        verify(targets, never()).close(any(), anyString());

        when(owners.human(USER)).thenReturn(false);
        driver.sweep();

        verify(targets).close(CDP, "A");
        verify(targets, never()).close(CDP, "B");
        verify(targets, never()).close(CDP, "C");
        verify(targets, never()).close(CDP, "K");
        assertThat(workTabs.closing(USER)).containsExactlyInAnyOrder("B", "C");

        // 지킴이 풀려도 이어 가는 일이 넘겨받을 수 있게 resume-hold 동안은 남긴다
        when(keptTabs.kept(USER, "B", STARTED)).thenReturn(false);
        driver.sweep();
        verify(targets, never()).close(CDP, "B");
        clock.advance(Duration.ofMinutes(3));
        driver.sweep();
        verify(targets).close(CDP, "B");
    }
}
