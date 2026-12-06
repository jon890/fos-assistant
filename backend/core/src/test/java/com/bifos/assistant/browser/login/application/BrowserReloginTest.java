package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 저장한 로그인으로 다시 로그인할 때 꺼내기 전 확인의 순서와 결과 표대로 줄 상태와 기록, 남는 로그인 탭이 맞는지 본다(docs/features/browser/in-chat-login/design.md
 * 의 「PR3 꺼내기 전 확인」, 스펙 REQ5, REQ12, REQ14, REQ15). 운전기와 저장은 대역이다.
 */
@DisplayName("저장한 로그인으로 다시 로그인")
class BrowserReloginTest {

    private static final Long OWNER = 7L;
    private static final String STUCK = "STUCK";
    private static final String LOGIN_URL = "https://nid.naver.com/nidlogin.login";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Zx9";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final BrowserHumanHold humans = mock(BrowserHumanHold.class);
    private final BrowserLoginHold loginHold = mock(BrowserLoginHold.class);
    private final BrowserSiteBlocks sites = mock(BrowserSiteBlocks.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final ReloginGate gate = spy(new ReloginGate());
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final AtomicInteger released = new AtomicInteger();
    private final List<String> filled = new ArrayList<>();
    private BrowserRelogin relogin;
    private LoginTab tab;


    private static LoginForm form(String url, double origin, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            fields.add(new LoginForm.Field(i, kinds[i], false, false));
        }
        return new LoginForm(url, origin, false, fields);
    }


    private static LoginForm.Progress progress(Optional<LoginStep> submitted, double origin) {
        return new LoginForm.Progress("nid.naver.com", submitted, origin, Set.of("username", "password"), false);
    }


    @BeforeEach
    void setUp() {
        relogin = new BrowserRelogin(saved, driver, humans, loginHold, sites, gate, logins, new SavedLoginFill(saved, driver, sites, workLogs),
            mock(ProviderRelogin.class), Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC));
        tab = new LoginTab("LOGIN", "nid.naver.com", released::incrementAndGet, LOGIN_URL, STUCK);
        when(saved.available()).thenReturn(true);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0, null)));
        when(saved.open(eq(OWNER), eq("naver.com"), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            USER.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))));
        Predicate<String> none = url -> false;
        when(sites.loginForUser(OWNER)).thenReturn(none);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN_URL, 1, "username", "password")));
        when(driver.open(OWNER, STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(OWNER), anyString(), any(), anyDouble(), anySet())).thenReturn(progress(Optional.empty(), 0));
        when(driver.judge(eq(OWNER), eq(tab), any())).thenAnswer(call -> new Judged(LoginStep.CREDENTIALS,
            form(LOGIN_URL, 1, "username", "password"), call.getArgument(2)));
        when(driver.close(anyLong(), anyString(), anySet())).thenReturn(true);
        when(driver.resumeWork(anyLong(), any())).thenReturn(true);
    }


    /** 운전기가 넣은 칸과 값을 적고 그 뒤의 판정을 돌려준다. */
    private void fillReturns(Judged... results) {
        AtomicInteger call = new AtomicInteger();
        when(driver.fill(eq(OWNER), eq(tab), any(), any())).thenAnswer(invocation -> {
            LoginValues values = invocation.getArgument(3);
            for (String field : values.fields()) {
                filled.add(field + "=" + new String(values.get(field).orElseThrow(), StandardCharsets.UTF_8));
            }
            return results[Math.min(call.getAndIncrement(), results.length - 1)];
        });
    }


    @Test
    @DisplayName("끝 단계에 닿으면 사용을 기록하고 로그인 탭을 닫으며 남은 탭이 없다")
    void doneRecordsUse() {
        fillReturns(new Judged(LoginStep.DONE, form("https://www.naver.com/", 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.DONE);
        assertThat(result.tab()).isNull();
        assertThat(filled).containsExactlyInAnyOrder("username=" + USER, "password=" + SECRET);
        verify(saved).markAttempt(OWNER, "naver.com");
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.USED, null);
        verify(logins).dispose(OWNER, tab);
    }


    @Test
    @DisplayName("로그인 탭이 호스트를 나가도 작업 탭에 로그인 화면이 남으면 성공을 기록하지 않고 같은 로그인 탭을 넘긴다")
    void keepsLoginTabWhenWorkIsStillSignedOut() {
        when(driver.resumeWork(OWNER, tab)).thenReturn(false);
        fillReturns(new Judged(LoginStep.DONE, form("https://www.naver.com/", 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.done()).isFalse();
        assertThat(result.tab()).isSameAs(tab);
        verify(saved, never()).record(OWNER, "naver.com", SavedLoginEvent.USED, null);
        verify(logins, never()).dispose(OWNER, tab);
    }


    @Test
    @DisplayName("문서가 새로 열린 틀림은 확실한 틀림이라 다시 확인 필요로, 칸이 비기만 한 틀림은 상태를 두고 기록만 남기며 카드가 탭을 이어받는다")
    void wrongPasswordSureAndUnsure() {
        fillReturns(new Judged(LoginStep.WRONG, form(LOGIN_URL, 2, "username", "password"), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));
        Relogin sure = relogin.attempt(OWNER, STUCK, 11L);
        assertThat(sure.reason()).isEqualTo(SavedLoginReason.WRONG_PASSWORD);
        assertThat(sure.tab()).isSameAs(tab);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);

        fillReturns(new Judged(LoginStep.WRONG, form(LOGIN_URL, 1, "username", "password"), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));
        Relogin unsure = relogin.attempt(OWNER, STUCK, 12L);
        assertThat(unsure.reason()).isEqualTo(SavedLoginReason.WRONG_UNSURE);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_UNSURE);
        verify(logins, never()).dispose(any(), any());
    }


    @Test
    @DisplayName("휴대폰 승인을 기다리는 화면은 성공으로 보지 않고 로그인 탭을 남겨 카드가 이어받는다")
    void settledNeedsHuman() {
        fillReturns(new Judged(LoginStep.SETTLED, form(LOGIN_URL, 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.step()).isEqualTo(LoginStep.SETTLED);
        assertThat(result.tab()).isSameAs(tab);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        verify(saved, never()).record(OWNER, "naver.com", SavedLoginEvent.USED, null);
        verify(logins, never()).dispose(any(), any());
    }


    @Test
    @DisplayName("같은 주소로 새로 연 로그인 탭에 제출 전부터 로그인 칸이 없으면 값을 풀지 않고 실패로 기록하지 않으며 로그인 탭을 결과에 남긴다")
    void freshTabWithoutLoginFields() {
        when(driver.judge(eq(OWNER), eq(tab), any())).thenAnswer(call -> new Judged(LoginStep.UNKNOWN,
            form("https://nid.naver.com/user2/help/myInfo", 1, "text"), call.getArgument(2)));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.NO_LOGIN_SCREEN);
        assertThat(result.done()).isFalse();
        assertThat(result.reason()).isNull();
        assertThat(result.tab()).isSameAs(tab);
        assertThat(filled).isEmpty();
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(saved, never()).record(eq(OWNER), eq("naver.com"), eq(SavedLoginEvent.FAILED), any());
        verify(workLogs, never()).opening(any(), any(), anyString());
        verify(logins, never()).dispose(any(), any());
    }


    @Test
    @DisplayName("새로 연 로그인 탭에 인증번호 칸만 있어도 로그인 칸이 있는 화면이라 지금처럼 카드로 넘긴다")
    void freshTabWithCodeFieldIsNotNoLoginScreen() {
        when(driver.judge(eq(OWNER), eq(tab), any())).thenAnswer(call -> new Judged(LoginStep.CODE, form(LOGIN_URL, 1, "code"),
            call.getArgument(2)));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
    }


    @Test
    @DisplayName("아이디를 먼저 받는 화면은 아이디를 넣은 뒤 비밀번호만의 화면에 넣고, 처음부터 비밀번호만 받는 화면에는 넣지 않는다")
    void passwordOnlyScreenNeedsUsernameStep() {
        when(driver.judge(eq(OWNER), eq(tab), any())).thenAnswer(call -> new Judged(LoginStep.USERNAME, form(LOGIN_URL, 1, "username"),
            call.getArgument(2)));
        fillReturns(
            new Judged(LoginStep.CREDENTIALS, form(LOGIN_URL, 2, "password"), progress(Optional.of(LoginStep.USERNAME), 1), true),
            new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), progress(Optional.of(LoginStep.CREDENTIALS), 2), true));

        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);
        assertThat(filled).containsExactly("username=" + USER, "password=" + SECRET);

        filled.clear();
        when(driver.judge(eq(OWNER), eq(tab), any())).thenAnswer(call -> new Judged(LoginStep.CREDENTIALS, form(LOGIN_URL, 1, "password"),
            call.getArgument(2)));
        Relogin passwordOnly = relogin.attempt(OWNER, STUCK, 12L);
        assertThat(passwordOnly.reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        assertThat(filled).isEmpty();
    }


    @Test
    @DisplayName("아이디와 비밀번호가 다른 화면이어도 다시 로그인 한 번에 작업 기록은 한 줄이고, 부른 실행을 맥락으로 남기며 끝에 결과를 채운다")
    void oneWorkLogPerRelogin() {
        when(driver.judge(eq(OWNER), eq(tab), any())).thenAnswer(call -> new Judged(LoginStep.USERNAME, form(LOGIN_URL, 1, "username"),
            call.getArgument(2)));
        fillReturns(
            new Judged(LoginStep.CREDENTIALS, form(LOGIN_URL, 2, "password"), progress(Optional.of(LoginStep.USERNAME), 1), true),
            new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), progress(Optional.of(LoginStep.CREDENTIALS), 2), true));

        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);

        verify(workLogs, times(1)).opening(OWNER, 11L, "naver.com");
        verify(workLogs).finished(1L, WorkLogResult.DONE);
        verify(saved).open(OWNER, "naver.com", Set.of("username"));
        verify(saved).open(OWNER, "naver.com", Set.of("password"));
    }


    @Test
    @DisplayName("작업 기록을 남기지 못하면 저장한 값을 풀지 않고 넣지도 않는다")
    void noWorkLogNoOpen() {
        when(workLogs.opening(any(), any(), anyString())).thenThrow(new IllegalStateException("data key"));
        fillReturns(new Judged(LoginStep.DONE, form("https://www.naver.com/", 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(filled).isEmpty();
        verify(saved, never()).open(any(), any(), anySet());
        verify(workLogs, never()).finished(any(), any());
    }


    @Test
    @DisplayName("설정이 꺼졌거나 줄이 없거나 사람이 쥐었거나 로그인 카드가 로그인 탭을 쥐면 시도하지 않고 기록도 없다")
    void skipsWithoutRecord() {
        when(saved.available()).thenReturn(false);
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(saved.available()).thenReturn(true);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);

        when(humans.held(OWNER)).thenReturn(true);
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(humans.held(OWNER)).thenReturn(false);

        when(loginHold.held(OWNER)).thenReturn(true);
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(loginHold.held(OWNER)).thenReturn(false);

        assertThat(gate.enterCard(OWNER)).isTrue();
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        gate.leaveCard(OWNER);

        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.empty());
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(driver, never()).open(anyLong(), anyString());
        verify(saved, never()).record(any(), any(), any(), any());
        verify(saved, never()).markAttempt(any(), any());
    }


    @Test
    @DisplayName("최근 1시간 시도가 3번이거나 같은 실행에서 이미 시도했으면 시도하지 않고 상한 걸림을 기록하며 시도 수에 넣지 않는다")
    void rateLimited() {
        fillReturns(new Judged(LoginStep.DONE, form("https://www.naver.com/", 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));
        assertThat(relogin.attempt(OWNER, STUCK, 11L).done()).isTrue();

        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 3, null)));
        assertThat(relogin.attempt(OWNER, STUCK, 12L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(saved, times(2)).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
        verify(saved, times(1)).markAttempt(OWNER, "naver.com");
        verify(driver, times(1)).open(OWNER, STUCK);

        // 1시간이 지나 시도 수가 줄면 다른 실행에서 다시 된다
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 2, null)));
        assertThat(relogin.attempt(OWNER, STUCK, 13L).done()).isTrue();
    }


    @Test
    @DisplayName("로그인 화면이 아니거나 저장한 로그인 호스트가 아니면 막고 알리고, 로그인을 막는 사이트는 막되 알리지 않는다")
    void blocksAndAlerts() {
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form("https://www.naver.com/", 1)));
        Relogin notLogin = relogin.attempt(OWNER, STUCK, 11L);
        assertThat(notLogin.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(notLogin.alert()).isTrue();
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);

        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form("https://pay.naver.com/login", 1, "username", "password")));
        assertThat(relogin.attempt(OWNER, STUCK, 12L).reason()).isEqualTo(SavedLoginReason.NOT_LOGIN_PAGE);

        Predicate<String> blocked = url -> true;
        when(sites.loginForUser(OWNER)).thenReturn(blocked);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN_URL, 1, "username", "password")));
        Relogin site = relogin.attempt(OWNER, STUCK, 13L);
        assertThat(site.reason()).isEqualTo(SavedLoginReason.SITE_BLOCKED);
        assertThat(site.alert()).isFalse();

        // 보안문자처럼 사람이 풀어야 하는 로그인 화면은 막지 않고 카드로 간다
        when(sites.loginForUser(OWNER)).thenReturn(url -> false);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN_URL, 1, "username", "password", "text")));
        assertThat(relogin.attempt(OWNER, STUCK, 14L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        verify(driver, never()).open(anyLong(), anyString());
    }


    @Test
    @DisplayName("같은 사용자와 사이트의 동시 두 요청에 운전기는 한 번 돌고, 뒤의 요청은 탭 없이 같은 결과를 받으며 그동안 카드 요청은 들어오지 못한다")
    void concurrentAttemptsShareOneRun() throws Exception {
        CountDownLatch inFill = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch joining = new CountDownLatch(1);
        // 뒤의 요청이 앞 요청의 자리를 찾은 뒤에야 앞 요청을 끝내, 앞 요청이 먼저 끝나 뒤의 요청이 새로 도는 순서를 막는다
        doAnswer(invocation -> {
            Object seat = invocation.callRealMethod();
            if (((Optional<?>)seat).filter(found -> found != invocation.getArgument(2)).isPresent()) {
                joining.countDown();
            }
            return seat;
        }).when(gate).seat(any(), any(), any(), any());
        when(driver.fill(eq(OWNER), eq(tab), any(), any())).thenAnswer(invocation -> {
            inFill.countDown();
            finish.await(5, TimeUnit.SECONDS);
            return new Judged(LoginStep.DONE, form("https://www.naver.com/", 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true);
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Relogin> first = pool.submit(() -> relogin.attempt(OWNER, STUCK, 11L));
            assertThat(inFill.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(gate.relogging(OWNER)).isTrue();
            assertThat(gate.enterCard(OWNER)).isFalse();
            Future<Relogin> second = pool.submit(() -> relogin.attempt(OWNER, STUCK, 12L));
            assertThat(joining.await(5, TimeUnit.SECONDS)).isTrue();
            finish.countDown();

            assertThat(first.get(5, TimeUnit.SECONDS).done()).isTrue();
            Relogin joined = second.get(5, TimeUnit.SECONDS);
            assertThat(joined.done()).isTrue();
            assertThat(joined.tab()).isNull();
            verify(driver, times(1)).open(OWNER, STUCK);
            assertThat(gate.relogging(OWNER)).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("새 로그인 탭이 저장한 로그인 호스트 밖으로 옮겨 가면 값을 풀지 않고 탭을 닫은 뒤 막고 알린다")
    void openedTabOnOtherHostIsBlocked() {
        LoginTab moved = new LoginTab("LOGIN", "evil.naver.com", released::incrementAndGet);
        when(driver.open(OWNER, STUCK)).thenReturn(Optional.of(moved));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(result.alert()).isTrue();
        verify(saved, never()).open(any(), any(), anySet());
        verify(driver, never()).fill(any(), any(), any(), any());
        verify(logins).dispose(OWNER, moved);
    }


    @Test
    @DisplayName("결과를 기록하지 못해도 카드가 이어받을 로그인 탭은 결과에 남는다")
    void recordFailureKeepsTab() {
        fillReturns(new Judged(LoginStep.SETTLED, form(LOGIN_URL, 2), progress(Optional.of(LoginStep.CREDENTIALS), 1), true));
        doThrow(new IllegalStateException("db")).when(saved)
            .record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.tab()).isSameAs(tab);
    }


    @Test
    @DisplayName("자리를 잡기 전에 읽은 시도 수가 그사이 상한에 닿았으면 자리를 잡은 뒤 다시 읽어 시도하지 않는다")
    void rereadsTargetAfterSeat() {
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 2, null)),
            Optional.of(new SavedLoginTarget("nid.naver.com", 3, null)));

        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
        verify(driver, never()).open(anyLong(), anyString());
    }
}
