package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.FakeBrowserScreens;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.EndCheckVerdict;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.application.BrowserCurrentScreen;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 같은 호스트에 머무는 로그인의 끝 확인이 처음 주소를 지킬 탭에서 다시 열어 판단하고, 탭을 늘 닫으며 같은 화면은 한 번만 확인하는지 본다(docs/features/
 * browser/in-chat-login/design.md 의 「PR8 로그인 끝」, 설계 DECISION40). 브라우저와 판단은 대역이다.
 */
@DisplayName("로그인 끝 확인")
class LoginEndCheckTest {

    private static final Long OWNER = 7L;
    private static final String START = "https://www.linkedin.example/login";

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final CdpTargets targets = mock(CdpTargets.class);
    private final BrowserLoginHold loginHold = mock(BrowserLoginHold.class);
    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final LoginElements elements = mock(LoginElements.class);
    private final LoginJudge judge = mock(LoginJudge.class);
    private final AtomicInteger released = new AtomicInteger();
    private final LoginEndCheck check = new LoginEndCheck(tabs, screens(), loginHold, new BrowserUsage(), driver, elements, judge, JudgeDoubles.NOW,
        Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
    private final LoginScreenDigest startPage = digest("https://www.linkedin.example/feed", 9);
    private LoginEntry entry;


    /** 임시 탭을 서비스가 연다. 서비스 대역은 탭 창구 대역으로 탭을 만든다. */
    private BrowserCurrentScreen screens() {
        FakeBrowserScreens service = new FakeBrowserScreens(List::of, tab -> null, Map::of, url -> targets.create(null, url));
        return new BrowserCurrentScreen(targets, mock(CdpConnector.class), service, mock(UserBrowserRepository.class));
    }


    private static LoginScreenDigest digest(String url, double origin) {
        return new LoginScreenDigest(url, "", origin, List.of(new LoginScreenDigest.Text(0, "화면")), List.of(), List.of());
    }


    private static JudgeSlot.Result done(String url) {
        return new JudgeSlot.Result(mock(LoginJudgment.class), digest(url, 3), Instant.parse("2026-12-06T00:00:00Z"));
    }


    private static LoginJudgment stage(boolean login, JudgeStage stage) {
        LoginJudgment judgment = mock(LoginJudgment.class);
        when(judgment.login()).thenReturn(login);
        when(judgment.stage()).thenReturn(stage);
        return judgment;
    }


    @BeforeEach
    void setUp() {
        UserBrowser browser = mock(UserBrowser.class);
        when(browser.id()).thenReturn(3L);
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, URI.create("http://cdp.invalid"))));
        when(targets.create(any(), eq("about:blank"))).thenReturn(new CdpTarget("CHECK", "", "about:blank"));
        when(loginHold.guard(OWNER, "CHECK")).thenReturn(released::incrementAndGet);
        when(driver.reopen(eq(OWNER), any())).thenReturn(true);
        when(driver.close(OWNER, "CHECK", Set.of())).thenReturn(true);
        when(elements.digest(OWNER, "CHECK")).thenReturn(Optional.of(startPage));
        entry = new LoginEntry(OWNER, Instant.parse("2026-12-06T00:00:00Z"));
        entry.tab = new LoginTab("LOGIN", "www.linkedin.example", () -> {
        }, START);
        entry.site = "linkedin.example";
        entry.judgeOrigin = 11L;
        entry.child = true;
    }


    @Test
    @DisplayName("처음 주소가 로그인 칸 없는 화면이면 끝이고, 확인 탭은 처음 주소로 열린 뒤 닫히며 지킴을 놓고, 같은 화면은 다시 확인하지 않는다")
    void confirmsAndClosesCheckTab() {
        LoginJudgment serviceScreen = stage(false, null);
        when(judge.judgeEnd(any(), any(), eq(startPage))).thenReturn(Optional.of(serviceScreen));
        JudgeSlot.Result login = done("https://www.linkedin.example/login");

        assertThat(check.confirm(entry, login)).isTrue();
        assertThat(check.confirm(entry, login)).isTrue();

        verify(driver).reopen(eq(OWNER), argThat(tab -> tab.tab().equals("CHECK") && START.equals(tab.startUrl())));
        verify(judge, times(1)).judgeEnd(any(), eq(login.digest()), eq(startPage));
        verify(driver).close(OWNER, "CHECK", Set.of());
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("끝 확인 물음은 진행 기록의 실행과 가릴 값으로 끝 확인 종류로 묻는다")
    void asksEndCheckQuestion() {
        entry.savedUsername = "fos-test-user".getBytes(StandardCharsets.UTF_8);
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.empty());

        check.confirm(entry, done("https://www.linkedin.example/login"));

        verify(judge).judgeEnd(argThat(ask -> ask.question() == JudgeQuestion.END_CHECK && ask.child()
            && ask.originExecutionId() == 11L && ask.held().contains("fos-test-user")), any(), any());
    }


    @Test
    @DisplayName("카드의 끝 확인은 가릴 값을 시작할 때 복사해, 뒤에서 도는 사이 카드가 닫혀 값이 지워져도 판단 요약에서 가린다")
    void cardCopiesHeldValuesBeforeBackground() {
        List<Runnable> later = new ArrayList<>();
        BackgroundTasks deferred = new BackgroundTasks() {
            @Override
            public Thread start(String name, Runnable task) {
                later.add(task);
                return Thread.currentThread();
            }


            @Override
            public Thread unstarted(String name, Runnable task) {
                return Thread.ofVirtual().unstarted(task);
            }
        };
        LoginEndCheck background = new LoginEndCheck(tabs, screens(), loginHold, new BrowserUsage(), driver, elements, judge, deferred,
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        entry.savedUsername = "fos-test-user".getBytes(StandardCharsets.UTF_8);
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.empty());

        assertThat(background.card(entry, done("https://www.linkedin.example/login"))).isEqualTo(EndCheckVerdict.PENDING);
        entry.forgetSaved();
        later.forEach(Runnable::run);

        verify(judge).judgeEnd(argThat(ask -> ask.held().contains("fos-test-user")), any(), any());
    }


    @Test
    @DisplayName("처음 주소 화면이 로그인 뒤 유지 질문이면 로그인은 끝난 것으로 본다")
    void keepAskStartPageIsDone() {
        LoginJudgment keepAsk = stage(true, JudgeStage.KEEP_ASK);
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.of(keepAsk));

        assertThat(check.confirm(entry, done("https://www.linkedin.example/keep"))).isTrue();
    }


    @Test
    @DisplayName("처음 주소에 로그인 칸이 다시 보이거나 판단이 실패하면 끝이 아니고, 확인 탭은 그래도 닫힌다")
    void loginAgainOrFailureIsNotDone() {
        LoginJudgment again = stage(true, JudgeStage.CREDENTIALS);
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.of(again));
        assertThat(check.confirm(entry, done("https://www.linkedin.example/a"))).isFalse();

        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.empty());
        assertThat(check.confirm(entry, done("https://www.linkedin.example/b"))).isFalse();

        doThrow(new IllegalStateException("cdp")).when(driver).reopen(eq(OWNER), any());
        assertThat(check.confirm(entry, done("https://www.linkedin.example/c"))).isFalse();

        verify(driver, times(3)).close(OWNER, "CHECK", Set.of());
        assertThat(released).hasValue(3);
    }


    @Test
    @DisplayName("확인 탭이 닫힌 것을 확인하지 못하면 지킴을 쥔 채 두고, 다음 점검에서 닫히면 그때 지킴을 놓는다")
    void unclosedCheckTabKeepsGuardUntilRetry() {
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.empty());
        when(driver.close(OWNER, "CHECK", Set.of())).thenReturn(false);

        check.confirm(entry, done("https://www.linkedin.example/login"));
        assertThat(released).hasValue(0);

        check.retryClose();
        assertThat(released).hasValue(0);

        when(driver.close(OWNER, "CHECK", Set.of())).thenReturn(true);
        check.retryClose();
        check.retryClose();
        assertThat(released).hasValue(1);
        verify(driver, times(3)).close(OWNER, "CHECK", Set.of());
    }


    @Test
    @DisplayName("로그인 탭이 처음 로그인 호스트를 떠났으면 확인 탭 없이 끝이고, 처음 주소를 모르면 확인 탭 없이 끝이 아니다")
    void leftHostOrNoStartUrl() {
        assertThat(check.confirm(entry, done("https://feed.linkedin.example/home"))).isTrue();

        entry.tab = new LoginTab("LOGIN", "www.linkedin.example", () -> {
        });
        assertThat(check.confirm(entry, done("https://www.linkedin.example/x"))).isFalse();

        verify(targets, never()).create(any(), anyString());
        verify(judge, never()).judgeEnd(any(), any(), any());
    }


    @Test
    @DisplayName("값을 넣고 제출한 호스트가 처음 로그인 호스트와 다르면 그 호스트에 머문 화면은 떠난 것으로 보지 않고 끝을 확인하며, 그 호스트를 떠나면 끝이다")
    void submittedHostIsTheLoginHost() {
        LoginJudgment waiting = stage(true, JudgeStage.APPROVAL);
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.of(waiting));
        entry.progress = new LoginForm.Progress("login.linkedin.example", Optional.empty(), 0, Set.of(), false);

        assertThat(check.confirm(entry, done("https://login.linkedin.example/approve"))).isFalse();
        verify(judge).judgeEnd(any(), any(), any());

        assertThat(check.confirm(entry, done("https://www.linkedin.example/feed"))).isTrue();
    }


    @Test
    @DisplayName("카드의 끝 확인은 결과가 없으면 뒤에서 시작해 기다림이고, 결과가 생기면 끝이며, 호출 상한이면 끝이 아니다")
    void cardRunsInBackground() {
        LoginJudgment ended = stage(true, JudgeStage.DONE);
        when(judge.judgeEnd(any(), any(), any())).thenReturn(Optional.of(ended));
        JudgeSlot.Result login = done("https://www.linkedin.example/login");

        assertThat(check.card(entry, login)).isEqualTo(EndCheckVerdict.PENDING);
        assertThat(check.card(entry, login)).isEqualTo(EndCheckVerdict.DONE);
        verify(judge, times(1)).judgeEnd(any(), any(), any());

        for (int i = 0; i < JudgeSlot.MAX_CALLS; i++) {
            entry.judges.begin("other" + i, Instant.parse("2026-12-06T00:00:00Z"), false);
            entry.judges.end("other" + i, new JudgeSlot.Result(null, login.digest(), Instant.parse("2026-12-06T00:00:00Z")));
        }
        assertThat(check.card(entry, done("https://www.linkedin.example/other"))).isEqualTo(EndCheckVerdict.NOT_DONE);
        verify(elements, never()).digest(anyLong(), eq("LOGIN"));
    }
}
