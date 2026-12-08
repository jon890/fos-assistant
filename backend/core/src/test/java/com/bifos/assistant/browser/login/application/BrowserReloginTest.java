package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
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
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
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
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * 저장한 로그인으로 다시 로그인할 때 꺼내기 전 확인의 순서와 판단, 결과 표대로 줄 상태와 기록, 남는 로그인 탭이 맞는지 본다(docs/features/browser/in-chat-login/
 * design.md 의 「PR3 꺼내기 전 확인」, 「PR8 다시 로그인과 기억한 방식」, 스펙 REQ4, REQ5, REQ12, REQ14, REQ15). 운전기, 판단, 저장값 넣기는 대역이다.
 */
@DisplayName("저장한 로그인으로 다시 로그인")
class BrowserReloginTest {

    private static final Long OWNER = 7L;
    private static final String STUCK = "STUCK";
    private static final String LOGIN_URL = "https://nid.naver.com/nidlogin.login";
    private static final LoginForm.Progress SUBMITTED = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1,
        Set.of("username", "password"), false);

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final BrowserHumanHold humans = mock(BrowserHumanHold.class);
    private final BrowserLoginHold loginHold = mock(BrowserLoginHold.class);
    private final BrowserSiteBlocks sites = mock(BrowserSiteBlocks.class);
    private final ReloginGate gate = spy(new ReloginGate());
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginFill fill = mock(SavedLoginFill.class);
    private final ProviderRelogin providers = mock(ProviderRelogin.class);
    /** 판단을 부른 진행 기록이다. */
    private final List<LoginEntry> judgedEntries = new ArrayList<>();
    private BrowserRelogin relogin;
    private LoginTab tab;


    private static LoginForm form(String url, double origin, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            fields.add(new LoginForm.Field(i, kinds[i], false, false));
        }
        return new LoginForm(url, origin, false, fields);
    }


    private static JudgeSlot.Result screen(boolean login, JudgeStage stage, Integer username, Integer password) {
        LoginJudgment judgment = mock(LoginJudgment.class);
        when(judgment.login()).thenReturn(login);
        when(judgment.stage()).thenReturn(stage);
        when(judgment.username()).thenReturn(username);
        when(judgment.password()).thenReturn(password);
        return new JudgeSlot.Result(judgment, mock(LoginScreenDigest.class), Instant.parse("2026-12-02T00:00:00Z"));
    }


    /** 멈춘 탭의 판단이 돌려줄 화면이다. null 이면 판단 실패다. */
    private void stuckJudged(JudgeSlot.Result result) {
        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            judgedEntries.add(call.getArgument(0));
            return Optional.ofNullable(result);
        });
    }


    @BeforeEach
    void setUp() {
        relogin = new BrowserRelogin(saved, driver, humans, loginHold, sites, gate, logins, fill, providers,
            Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC));
        tab = new LoginTab("LOGIN", "nid.naver.com", () -> {
        });
        when(saved.available()).thenReturn(true);
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0, null)));
        Predicate<String> none = url -> false;
        when(sites.loginForUser(OWNER)).thenReturn(none);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN_URL, 1, "username", "password")));
        when(driver.open(OWNER, STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(OWNER), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        stuckJudged(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        when(fill.result(eq(OWNER), eq("naver.com"), any())).thenAnswer(call -> {
            Judged last = call.getArgument(2);
            return last.step() == LoginStep.DONE ? null : last.step() == LoginStep.WRONG ? SavedLoginReason.WRONG_PASSWORD : SavedLoginReason.NEEDS_HUMAN;
        });
    }


    private void fillReturns(LoginStep step) {
        doAnswer(call -> {
            LoginEntry entry = call.getArgument(0);
            entry.submits++;
            return new Judged(step, null, SUBMITTED, true);
        }).when(fill).fillAll(any(), any());
    }


    @Test
    @DisplayName("판단이 끝을 보면 사용을 기록하고 진행 기록을 닫으며 남은 탭이 없고, 판단은 실행 안의 자식으로 돈다")
    void doneRecordsUse() {
        fillReturns(LoginStep.DONE);

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.DONE);
        assertThat(result.tab()).isNull();
        verify(saved).markAttempt(OWNER, "naver.com");
        verify(fill).result(eq(OWNER), eq("naver.com"), any());
        verify(logins).discard(any());
        verify(logins, never()).park(any());
        assertThat(judgedEntries).singleElement().satisfies(entry -> {
            assertThat(entry.child).isTrue();
            assertThat(entry.judgeOrigin).isEqualTo(11L);
        });
    }


    @Test
    @DisplayName("승인 뒤 주문서 채우기처럼 실행 밖에서 부르면 판단을 실행의 자식으로 세지 않는다")
    void outsideRunIsNotChild() {
        fillReturns(LoginStep.DONE);

        relogin.attempt(OWNER, STUCK, 11L, false);

        assertThat(judgedEntries).singleElement().satisfies(entry -> assertThat(entry.child).isFalse());
    }


    @Test
    @DisplayName("판단이 틀렸다고 보면 틀린 비밀번호로, 승인 기다림이나 인증번호는 사람이 필요한 것으로 기록하고 진행 기록을 맡겨 카드가 탭을 이어받는다")
    void failuresParkEntryForCard() {
        fillReturns(LoginStep.WRONG);
        Relogin wrong = relogin.attempt(OWNER, STUCK, 11L);
        assertThat(wrong.reason()).isEqualTo(SavedLoginReason.WRONG_PASSWORD);
        assertThat(wrong.tab()).isSameAs(tab);

        fillReturns(LoginStep.SETTLED);
        Relogin settled = relogin.attempt(OWNER, STUCK, 12L);
        assertThat(settled.reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        assertThat(settled.step()).isEqualTo(LoginStep.SETTLED);

        fillReturns(LoginStep.CODE);
        assertThat(relogin.attempt(OWNER, STUCK, 13L).step()).isEqualTo(LoginStep.CODE);
        verify(logins, times(3)).park(any());
        verify(logins, never()).discard(any());
    }


    @Test
    @DisplayName("경계는 맞는데 판단이 로그인 화면이 아니라고 보면 값을 풀지 않고 judged_not_login 을 기록하며 알리지 않는다")
    void judgedNotLoginIsRecordedWithoutAlert() {
        stuckJudged(screen(false, null, null, null));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.reason()).isEqualTo(SavedLoginReason.JUDGED_NOT_LOGIN);
        assertThat(result.alert()).isFalse();
        assertThat(result.tab()).isNull();
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN);
        verify(saved, never()).markAttempt(any(), any());
        verify(driver, never()).open(anyLong(), anyString());
        verify(fill, never()).fillAll(any(), any());
    }


    @Test
    @DisplayName("멈춘 탭의 판단이 실패하거나 인증번호, 승인, 보안문자 화면이거나 아이디 칸과 함께 보안문자가 있으면 값을 풀지 않고 기록 없이 카드로 간다")
    void judgeFailureOrHumanStepsSkip() {
        stuckJudged(null);
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        for (JudgeStage stage : List.of(JudgeStage.CODE, JudgeStage.APPROVAL, JudgeStage.CAPTCHA, JudgeStage.HUMAN)) {
            stuckJudged(screen(true, stage, null, null));
            assertThat(relogin.attempt(OWNER, STUCK, null).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        }
        // 아이디, 비밀번호 칸과 함께 보안문자가 있어도 사람이 풀 화면이다
        JudgeSlot.Result withCaptcha = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        when(withCaptcha.judgment().captcha()).thenReturn(new LoginJudgment.Captcha(5, 6, null));
        stuckJudged(withCaptcha);
        assertThat(relogin.attempt(OWNER, STUCK, null).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(driver, never()).open(anyLong(), anyString());
        verify(saved, never()).record(any(), any(), any(), any());
        verify(saved, never()).markAttempt(any(), any());
    }


    @Test
    @DisplayName("같은 주소로 새로 연 로그인 탭이 제출 전부터 로그인 화면이 아니면 실패로 기록하지 않고 로그인 탭을 결과에 남긴다")
    void freshTabWithoutLoginScreen() {
        when(fill.fillAll(any(), any())).thenReturn(new Judged(LoginStep.NOT_LOGIN, null, LoginForm.Progress.FRESH, false));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.NO_LOGIN_SCREEN);
        assertThat(result.reason()).isNull();
        assertThat(result.tab()).isSameAs(tab);
        verify(fill, never()).result(any(), any(), any());
        verify(logins).park(any());
    }


    @Test
    @DisplayName("기억한 간편 로그인 방식이 있으면 판단을 넘겨 같은 제공자의 단추를 누르게 하고, 제공자 등록 도메인 없는 옛 방식은 그 글을 판단 맥락에 준다")
    void rememberedMethodGoesToProviders() {
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0,
            LoginMethod.provider("카카오로 로그인", "카카오", List.of()))));
        when(providers.attempt(any(), eq(STUCK), any(), any(), any())).thenReturn(Relogin.skipped("naver.com"));

        relogin.attempt(OWNER, STUCK, 11L);

        verify(providers).attempt(any(), eq(STUCK), any(), any(), any());
        assertThat(judgedEntries).singleElement().satisfies(entry -> assertThat(entry.remembered).isEqualTo("카카오로 로그인"));
        verify(driver, never()).open(anyLong(), anyString());
    }


    @Test
    @DisplayName("설정이 꺼졌거나 줄이 없거나 사람이 쥐었거나 로그인 카드가 로그인 탭을 쥐면 시도하지 않고 기록도 없다")
    void skipsWithoutRecord() {
        when(saved.available()).thenReturn(false);
        assertThat(relogin.attempt(OWNER, STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(saved.available()).thenReturn(true);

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
        fillReturns(LoginStep.DONE);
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
    @DisplayName("https 가 아니면 판단과 상관없이 막고 알리고, 로그인을 막는 사이트는 막되 알리지 않으며, 같은 등록 도메인의 다른 호스트는 막지 않는다")
    void blocksAndAlerts() {
        fillReturns(LoginStep.DONE);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form("https://m.naver.com/login", 1, "username", "password")));
        assertThat(relogin.attempt(OWNER, STUCK, 10L).done()).isTrue();
        verify(saved, never()).record(anyLong(), anyString(), eq(SavedLoginEvent.BLOCKED), any());
        judgedEntries.clear();
        Mockito.clearInvocations(driver);

        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form("http://nid.naver.com/nidlogin.login", 1, "username", "password")));
        Relogin other = relogin.attempt(OWNER, STUCK, 12L);
        assertThat(other.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(other.alert()).isTrue();
        assertThat(other.reason()).isEqualTo(SavedLoginReason.NOT_LOGIN_PAGE);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);

        Predicate<String> blocked = url -> true;
        when(sites.loginForUser(OWNER)).thenReturn(blocked);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN_URL, 1, "username", "password")));
        Relogin site = relogin.attempt(OWNER, STUCK, 13L);
        assertThat(site.reason()).isEqualTo(SavedLoginReason.SITE_BLOCKED);
        assertThat(site.alert()).isFalse();
        verify(driver, never()).open(anyLong(), anyString());
        assertThat(judgedEntries).isEmpty();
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
        when(fill.fillAll(any(), any())).thenAnswer(invocation -> {
            inFill.countDown();
            finish.await(5, TimeUnit.SECONDS);
            return new Judged(LoginStep.DONE, null, SUBMITTED, true);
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
    @DisplayName("새 로그인 탭이 그 사이트의 등록 도메인 밖으로 옮겨 가면 값을 풀지 않고 진행 기록을 닫은 뒤 막고 알린다")
    void openedTabOnOtherHostIsBlocked() {
        LoginTab moved = new LoginTab("LOGIN", "login.naver.example.com", () -> {
        });
        when(driver.open(OWNER, STUCK)).thenReturn(Optional.of(moved));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(result.alert()).isTrue();
        verify(fill, never()).fillAll(any(), any());
        verify(logins).discard(any());
    }


    @Test
    @DisplayName("넣는 도중 예외가 나면 진행 기록을 닫고 시간 초과로 기록한다")
    void fillFailureDiscards() {
        when(fill.fillAll(any(), any())).thenThrow(new IllegalStateException("cdp"));

        Relogin result = relogin.attempt(OWNER, STUCK, 11L);

        assertThat(result.reason()).isEqualTo(SavedLoginReason.TIMEOUT);
        assertThat(result.tab()).isNull();
        verify(logins).discard(any());
        verify(fill).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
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
