package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.LogCapture;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 승인 카드의 단추 누르기와 다시 요청이 사람이 고른 같은 문서의 단추만 누르고, 다시 요청은 다시 보내는 단추나 처음 로그인 화면으로 가며 10초에 한 번만
 * 하는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR6 카드 단추와 누르기」, 「PR6 다시 요청」, 스펙 REQ18, REQ19). 운전기, 화면
 * 읽기, 저장값 넣기는 대역이다.
 */
@DisplayName("승인 카드의 단추와 다시 요청")
class LoginApprovalsTest {

    private static final Long OWNER = 7L;
    private static final String STUCK = "STUCK";
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    private static final ApprovalScreen.Button OTHER = new ApprovalScreen.Button(2, "다른 방법으로 인증", false);
    private static final ApprovalScreen.Button RESEND = new ApprovalScreen.Button(3, "다시 보내기", true);

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final BrowserLoginScreen screen = mock(BrowserLoginScreen.class);
    private final SavedLoginFill fill = mock(SavedLoginFill.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final AtomicInteger released = new AtomicInteger();
    private Instant now = Instant.parse("2026-12-03T00:00:00Z");
    private BrowserLogins logins;
    private LoginApprovals approvals;
    private LoginTab tab;


    private static LoginForm form(String url, double origin, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            fields.add(new LoginForm.Field(i, kinds[i], true, false));
        }
        return new LoginForm(url, origin, false, fields);
    }


    private static LoginForm.Progress submitted() {
        return new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
    }


    private static ApprovalScreen approvalScreen(double origin, ApprovalScreen.Button... buttons) {
        return new ApprovalScreen(origin, List.of("카카오톡 메시지를 확인해 주세요"), 299, false, List.of(buttons), 3, false, false);
    }


    @BeforeEach
    void setUp() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        logins = new BrowserLogins(driver, screen, mock(LoginSubmitWatch.class), saved, BrowserLoginsTest.cards(driver, screen, saved),
            BrowserLoginsTest.passthroughSteps(), clock);
        approvals = new LoginApprovals(logins, screen, driver, fill, BrowserLoginsTest.passthroughSteps(), BrowserLoginsTest.cards(driver, screen, saved), clock);
        tab = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN);
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN, 1, "username", "password")));
        when(driver.open(OWNER, STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(OWNER), eq("nid.naver.com"), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(anyLong(), anyString(), anySet())).thenReturn(true);
        when(saved.save(eq(OWNER), anyString(), anyString(), any())).thenReturn(SaveOutcome.SAVED);
    }


    /** 아이디와 비밀번호를 넣어 휴대폰 승인을 기다리고, 승인 화면을 한 번 읽은 기록을 만든다. 카드 상태를 돌려준다. */
    private LoginCardState settled(UUID key, ApprovalScreen read) {
        when(driver.fill(eq(OWNER), eq(tab), any(), any()))
            .thenReturn(new Judged(LoginStep.SETTLED, form("https://nid.naver.com/approve", 5), submitted(), true));
        logins.submit(OWNER, key, STUCK, new LoginValues(Map.of("username", "fos-test-user".getBytes(StandardCharsets.UTF_8), "password",
            "fos-test-secret-Lp2".getBytes(StandardCharsets.UTF_8))));
        when(driver.judge(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.SETTLED, form("https://nid.naver.com/approve", 5), submitted()));
        when(screen.read(OWNER, "LOGIN1")).thenReturn(Optional.of(read));
        return logins.view(OWNER, key, STUCK);
    }


    @Test
    @DisplayName("카드에 보인 번호의 단추를 같은 문서에서 누르고, 인증번호 칸이 생기면 CODE 로 칸을 보인다")
    void pressesShownButton() {
        UUID key = UUID.randomUUID();
        String id = settled(key, approvalScreen(5, OTHER)).approval().actions().getFirst().id();
        when(screen.press(OWNER, tab, 5, OTHER, true)).thenReturn(true);
        when(driver.settle(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.CODE, form("https://nid.naver.com/approve", 5, "code"), submitted()));

        LoginCardState state;
        try (LogCapture logs = LogCapture.of(LoginApprovals.class, Level.DEBUG)) {
            state = approvals.action(OWNER, key, STUCK, id);
            assertThat(String.join("\n", logs.messages(Level.DEBUG))).as("안내 글은 로그에 남지 않는다").doesNotContain("카카오톡");
        }

        assertThat(state.step()).isEqualTo(LoginStep.CODE);
        assertThat(state.fields()).containsExactly("code");
        assertThat(state.approval()).isNull();
        verify(screen).press(OWNER, tab, 5, OTHER, true);
    }


    @Test
    @DisplayName("단추를 눌러 아이디와 비밀번호 화면으로 바뀌면 시간 지남이 아니라 그 화면의 칸을 보인다")
    void pressToLoginFormShowsFields() {
        UUID key = UUID.randomUUID();
        String id = settled(key, approvalScreen(5, OTHER)).approval().actions().getFirst().id();
        when(screen.press(OWNER, tab, 5, OTHER, true)).thenReturn(true);
        when(driver.settle(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 6, "username", "password"), submitted()));

        LoginCardState state = approvals.action(OWNER, key, STUCK, id);

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.approval()).isNull();
    }


    @Test
    @DisplayName("승인 화면을 본 적 없는 SETTLED 기록(로그인을 마치고 같은 주소에 머무는 화면)은 다시 요청을 받지 않는다")
    void retryNeedsApprovalScreen() {
        UUID key = UUID.randomUUID();
        settled(key, new ApprovalScreen(5, List.of(), null, false, List.of(), 60, true, true));

        assertThat(approvals.retry(OWNER, key, STUCK).step()).isEqualTo(LoginStep.SETTLED);

        verify(driver, never()).reopen(anyLong(), any());
        verify(fill, never()).card(anyLong(), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("모르는 번호, 휴대폰 승인을 기다리지 않는 기록, 기록이 없는 넘기기에는 누르지 않고 지금 상태를 돌려준다")
    void refusesUnknownActions() {
        UUID key = UUID.randomUUID();
        settled(key, approvalScreen(5, OTHER));

        assertThat(approvals.action(OWNER, key, STUCK, "0123456789abcdef").step()).isEqualTo(LoginStep.SETTLED);
        assertThat(approvals.action(OWNER, UUID.randomUUID(), STUCK, "0123456789abcdef").tab()).as("기록이 없으면 멈춘 탭을 판정한다").isEqualTo(STUCK);
        assertThat(approvals.action(8L, key, STUCK, "0123456789abcdef").tab()).as("남의 기록은 보지 않는다").isEqualTo(STUCK);

        UUID code = UUID.randomUUID();
        when(driver.fill(eq(OWNER), eq(tab), any(), any()))
            .thenReturn(new Judged(LoginStep.CODE, form("https://nid.naver.com/2fa", 6, "code"), submitted(), true));
        logins.submit(OWNER, code, STUCK, new LoginValues(Map.of("username", new byte[] {1}, "password", new byte[] {2})));
        assertThat(approvals.action(OWNER, code, STUCK, "0123456789abcdef").step()).isEqualTo(LoginStep.CODE);

        verify(screen, never()).press(anyLong(), any(), anyDouble(), any(), anyBoolean());
    }


    @Test
    @DisplayName("누르기 직전 확인이 어긋나면 누르지 않고 다시 읽은 승인 화면을 돌려준다")
    void returnsFreshStateWhenPressRefused() {
        UUID key = UUID.randomUUID();
        String id = settled(key, approvalScreen(5, OTHER)).approval().actions().getFirst().id();
        when(screen.press(OWNER, tab, 5, OTHER, true)).thenReturn(false);
        when(screen.read(OWNER, "LOGIN1")).thenReturn(Optional.of(approvalScreen(9, RESEND)));

        LoginCardState state = approvals.action(OWNER, key, STUCK, id);

        assertThat(state.step()).isEqualTo(LoginStep.SETTLED);
        assertThat(state.approval().actions()).extracting(LoginApproval.Action::label).containsExactly("다시 보내기");
        verify(driver, never()).settle(anyLong(), any(), any());
    }


    @Test
    @DisplayName("다시 요청은 다시 보내는 단추가 있으면 그것만 누르고, 10초 안의 두 번째 요청은 아무것도 하지 않는다")
    void retryPressesResend() {
        UUID key = UUID.randomUUID();
        settled(key, approvalScreen(5, OTHER, RESEND));
        when(screen.press(OWNER, tab, 5, RESEND, true)).thenReturn(true);
        when(driver.settle(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.SETTLED, form("https://nid.naver.com/approve", 5), submitted()));

        assertThat(approvals.retry(OWNER, key, STUCK).step()).isEqualTo(LoginStep.SETTLED);
        now = now.plusSeconds(9);
        approvals.retry(OWNER, key, STUCK);

        verify(screen, times(1)).press(anyLong(), any(), anyDouble(), any(), anyBoolean());
        verify(driver, never()).reopen(anyLong(), any());
        verify(fill, never()).card(anyLong(), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("다시 보내는 단추가 없으면 처음 주소로 다시 열어 처음 상태에서 저장값을 넣고, 저장값이 없으면 칸을 보인다")
    void retryRestartsLogin() {
        UUID key = UUID.randomUUID();
        settled(key, approvalScreen(5, OTHER));
        LoginForm login = form(LOGIN, 10, "username", "password");
        when(driver.judge(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.SETTLED, form("https://nid.naver.com/approve", 5), LoginForm.Progress.FRESH))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, login, LoginForm.Progress.FRESH));
        when(driver.reopen(OWNER, tab)).thenReturn(true);
        when(fill.card(OWNER, tab, "naver.com", login, LoginStep.CREDENTIALS)).thenReturn(Optional.empty());

        LoginCardState state = approvals.retry(OWNER, key, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.approval()).isNull();
        verify(driver).reopen(OWNER, tab);
        verify(fill).card(OWNER, tab, "naver.com", login, LoginStep.CREDENTIALS);
        verify(saved, never()).markAttempt(anyLong(), anyString());
    }


    @Test
    @DisplayName("시간이 지나 로그인 칸이 이미 보이면 다시 열지 않고 저장값으로 넣어 새 승인 기다림이 되며, 다시 요청 뒤 정말 틀린 비밀번호는 시간 지남이 아니라 WRONG 이다")
    void retryUsesVisibleLoginForm() {
        UUID key = UUID.randomUUID();
        settled(key, approvalScreen(5, OTHER));
        LoginForm login = form(LOGIN, 10, "username", "password");
        when(driver.judge(eq(OWNER), eq(tab), any())).thenReturn(new Judged(LoginStep.WRONG, login, submitted()));
        assertThat(logins.view(OWNER, key, STUCK).approval()).isEqualTo(LoginApproval.expiredOnly());
        when(driver.judge(eq(OWNER), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, login, LoginForm.Progress.FRESH));
        when(fill.card(OWNER, tab, "naver.com", login, LoginStep.CREDENTIALS))
            .thenReturn(Optional.of(new Judged(LoginStep.SETTLED, form("https://nid.naver.com/approve", 11), submitted(), true)));
        when(screen.read(OWNER, "LOGIN1")).thenReturn(Optional.of(approvalScreen(11)));

        LoginCardState again = approvals.retry(OWNER, key, STUCK);

        assertThat(again.step()).isEqualTo(LoginStep.SETTLED);
        assertThat(again.approval().expired()).isFalse();
        verify(driver, never()).reopen(anyLong(), any());
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        assertThat(entry.username).as("저장값으로 넣었으니 카드에 앞서 넣은 값은 저장 후보가 아니다").isNull();
        assertThat(entry.password).isNull();
        logins.end(key, true);
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any());

        UUID wrong = UUID.randomUUID();
        settled(wrong, approvalScreen(5, OTHER));
        when(driver.judge(eq(OWNER), eq(tab), any())).thenReturn(new Judged(LoginStep.WRONG, login, submitted()));
        logins.view(OWNER, wrong, STUCK);
        when(driver.judge(eq(OWNER), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, login, LoginForm.Progress.FRESH));
        when(fill.card(OWNER, tab, "naver.com", login, LoginStep.CREDENTIALS))
            .thenReturn(Optional.of(new Judged(LoginStep.WRONG, login, submitted(), true)));

        LoginCardState state = approvals.retry(OWNER, wrong, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.WRONG);
        assertThat(state.approval()).isNull();
    }


    @Test
    @DisplayName("로그인 탭을 다시 열지 못하면 진행을 되돌리지 않고 지금 상태를 돌려준다")
    void retryKeepsStateWhenReopenFails() {
        UUID key = UUID.randomUUID();
        settled(key, approvalScreen(5, OTHER));
        when(driver.reopen(OWNER, tab)).thenReturn(false);

        LoginCardState state = approvals.retry(OWNER, key, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.SETTLED);
        verify(fill, never()).card(anyLong(), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("다른 요청이 진행 기록을 쥐고 있으면 3초 기다린 뒤 BROWSER_LOGIN_BUSY 이고, 카드가 닫힌 뒤에는 누르지 않는다")
    void waitsForLockThenBusy() throws Exception {
        UUID key = UUID.randomUUID();
        String id = settled(key, approvalScreen(5, OTHER)).approval().actions().getFirst().id();
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> {
                entry.lock.lock();
                held.countDown();
                done.await(10, TimeUnit.SECONDS);
                entry.lock.unlock();
                return null;
            });
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
            long started = System.nanoTime();
            assertThatThrownBy(() -> approvals.action(OWNER, key, STUCK, id))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
            assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(TimeUnit.SECONDS.toNanos(3) - TimeUnit.MILLISECONDS.toNanos(50));
        } finally {
            done.countDown();
            pool.shutdown();
        }
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        logins.end(key, false);
        assertThat(approvals.action(OWNER, key, STUCK, id).tab()).as("닫힌 카드의 기록은 없어 멈춘 탭을 판정한다").isEqualTo(STUCK);
    }


    @Test
    @DisplayName("다시 요청은 로그인 탭의 수명을 다시 시작해, 처음부터 10분이 지나도 마지막 요청부터 10분 전에는 닫지 않는다")
    void retryExtendsTabLifetime() {
        UUID key = UUID.randomUUID();
        settled(key, approvalScreen(5, OTHER, RESEND));
        when(screen.press(OWNER, tab, 5, RESEND, true)).thenReturn(true);
        when(driver.settle(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.SETTLED, form("https://nid.naver.com/approve", 5), submitted()));

        now = now.plusSeconds(5 * 60);
        approvals.retry(OWNER, key, STUCK);
        now = now.plusSeconds(5 * 60 + 1);
        logins.expire();
        assertThat(released).hasValue(0);

        now = now.plusSeconds(5 * 60);
        logins.expire();
        assertThat(released).hasValue(1);
    }
}
