package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.LogCapture;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 넘기기마다 하나인 카드 로그인 진행 기록이 단계를 잇고, 끝나면 묻지 않고 저장하며, 값을 언제 지우는지 본다(docs/features/browser/in-chat-login/design.md
 * 의 「PR1 카드 API」, 「PR2 저장」, 스펙 REQ2, REQ3, REQ7). 운전기와 저장은 대역이다.
 */
@DisplayName("카드 로그인 진행 기록")
class BrowserLoginsTest {

    private static final Long OWNER = 7L;
    private static final String STUCK = "STUCK";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Zx9";
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    private final LoginKeepRecords keepRecords = mock(LoginKeepRecords.class);
    private final LoginScreens elements = JudgeDoubles.screens();
    private final JudgeDoubles judge = new JudgeDoubles();
    private final AtomicInteger released = new AtomicInteger();
    private final List<String> savedValues = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-02T00:00:00Z");
    private BrowserLogins logins;
    private LoginTab tab;


    private static LoginForm form(String url, double origin, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            fields.add(new LoginForm.Field(i, kinds[i], true, false));
        }
        return new LoginForm(url, origin, false, fields);
    }


    private static LoginValues values(String... pairs) {
        Map<String, byte[]> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new LoginValues(map);
    }


    /** 받은 값을 칸에 넣고 제출한 판정이다. */
    private static Judged submittedJudged(LoginStep step, LoginForm form, LoginForm.Progress progress) {
        return new Judged(step, form, progress, true);
    }


    private static LoginForm.Progress submitted(LoginStep step) {
        return new LoginForm.Progress("nid.naver.com", Optional.of(step), 1, Set.of("username", "password"), false);
    }


    /** 간편 로그인 단계가 받은 판정을 그대로 돌려주는 대역이다. */
    static ProviderSteps passthroughSteps() {
        ProviderSteps steps = mock(ProviderSteps.class);
        when(steps.settle(any(), any())).thenAnswer(call -> call.getArgument(1));
        when(steps.afterFill(any(), any())).thenAnswer(call -> call.getArgument(1));
        when(steps.afterAccount(any(), any())).thenAnswer(call -> call.getArgument(1));
        return steps;
    }


    /** 받은 대역으로 만든 카드 상태다. */
    static LoginCards cards(BrowserLoginDriver driver, SavedLogins saved) {
        return cards(driver, saved, Clock.systemUTC());
    }


    /** 받은 기다리는 탭 기록으로 만든 카드 상태다. */
    static LoginCards cards(BrowserLoginDriver driver, SavedLogins saved, Clock clock) {
        return new LoginCards(driver, JudgeDoubles.lateSaves(saved), clock, mock(LoginCardBlocks.class));
    }


    private final LoginCardBlocks blocks = mock(LoginCardBlocks.class);


    @BeforeEach
    void setUp() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = new LoginCards(driver, JudgeDoubles.lateSaves(saved), clock, blocks);
        LoginJudging judging = judge.judging(elements, cards, clock);
        logins = new BrowserLogins(driver, judging, judge.fill(driver, judging), watcher, keepRecords, cards, passthroughSteps(), clock);
        tab = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet);
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(LOGIN, 1, "username", "password")));
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(browser(OWNER)), eq("nid.naver.com"), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
        when(driver.resumeWork(any(), any())).thenReturn(true);
        // 로그인 탭의 화면 요약과 판단의 기본 답이다. 끝은 판단만 정하므로 「다 했어요」 와 마침은 이 답으로 끝을 본다
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(new LoginScreenDigest("https://www.naver.com/", "네이버", 9, List.of(),
            List.of(new LoginScreenDigest.Element(1, "a", "", "", "내 정보")), List.of())));
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(saved.savesFor(any(), any())).thenAnswer(call -> saved.available());
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            LoginCredentials credentials = call.getArgument(3);
            savedValues.add(new String(credentials.username(), StandardCharsets.UTF_8) + "/" + new String(credentials.password(), StandardCharsets.UTF_8));
            credentials.wipe();
            return SaveOutcome.SAVED;
        });
    }


    @Test
    @DisplayName("카드는 공개 표시를 750밀리초까지만 기다리고 시간이 지나도 공개 확인은 계속한다")
    void limitsWaitForPublicDisplay() throws Exception {
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        @SuppressWarnings("unchecked")
        CompletableFuture<Void> unfinished = mock(CompletableFuture.class);
        when(unfinished.get(750, TimeUnit.MILLISECONDS)).thenThrow(new TimeoutException());
        logins.entry(browser(OWNER), key).orElseThrow().siteDisplayReads.put("nid.naver.com", unfinished);

        logins.awaitSiteDisplay(OWNER, key, "nid.naver.com");

        verify(unfinished).get(750, TimeUnit.MILLISECONDS);
        verify(unfinished, never()).cancel(true);
        verify(unfinished, never()).cancel(false);
    }


    @Test
    @DisplayName("진행 기록이 없으면 멈춘 탭을 판정해 사이트, 이름, 단계, 칸을 돌려주고 값과 화면 글은 없다")
    void viewsStuckTab() {
        LoginCardState state = logins.view(browser(OWNER), UUID.randomUUID(), STUCK);

        assertThat(state).isEqualTo(new LoginCardState("naver.com", "네이버", LoginStep.CREDENTIALS, List.of("username", "password"), null, STUCK));
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("아이디·비밀번호 뒤 인증번호를 넣어 끝나면 묻지 않고 저장하고, 로그인 탭을 닫고 잠금을 놓으며 값을 지운다")
    void credentialsThenCodeThenSaves() {
        UUID key = UUID.randomUUID();
        LoginForm code = form("https://nid.naver.com/2fa", 2, "code");
        LoginValues first = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any())).thenReturn(submittedJudged(LoginStep.CODE, code, submitted(LoginStep.CREDENTIALS)));

        LoginCardState afterCredentials;
        try (LogCapture logs = LogCapture.of(BrowserLogins.class, Level.DEBUG)) {
            afterCredentials = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, first));
            assertThat(String.join("\n", logs.messages(Level.INFO))).doesNotContain(SECRET).doesNotContain(USER);
        }

        assertThat(afterCredentials.step()).isEqualTo(LoginStep.CODE);
        assertThat(afterCredentials.fields()).containsExactly("code");
        assertThat(afterCredentials.tab()).isEqualTo("LOGIN1");
        assertThat(afterCredentials.toString()).doesNotContain(SECRET);
        assertThat(first.get("password")).as("받은 값은 지운다").get().satisfies(bytes -> assertThat(bytes).containsOnly((byte)0));

        LoginValues second = values("code", "123456");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(second), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CODE)));
        LoginCardState done = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, second));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        verify(saved).save(eq(OWNER), eq("naver.com"), eq("nid.naver.com"), any(), eq(SavedLoginStatus.READY));
        verify(driver).close(browser(OWNER), "LOGIN1", Set.of());
        assertThat(released).hasValue(1);
        assertThat(ReflectionTestUtils.getField(logins, "entries").toString()).doesNotContain(SECRET);
    }


    @Test
    @DisplayName("보안 질문의 답과 그림 글자는 제출한 요청 안에서만 쓰고 저장 후보와 진행 기록에 남기지 않는다")
    void answerAndCaptchaAreNotKept() {
        UUID key = UUID.randomUUID();
        LoginValues first = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any()))
            .thenReturn(submittedJudged(LoginStep.QUESTION, form("https://nid.naver.com/question", 2, "answer"), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, first));
        LoginValues answer = values("answer", "seoul-elementary-7");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(answer), any()))
            .thenReturn(submittedJudged(LoginStep.CAPTCHA, form("https://nid.naver.com/captcha", 3, "captcha"), submitted(LoginStep.QUESTION)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, answer));
        assertThat(ReflectionTestUtils.getField(logins, "entries").toString()).doesNotContain("seoul-elementary-7");

        LoginValues captcha = values("captcha", "XK3P9");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(captcha), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 4), submitted(LoginStep.CAPTCHA)));
        LoginCardState done = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, captcha));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(answer.get("answer")).get().satisfies(bytes -> assertThat(bytes).containsOnly((byte)0));
        assertThat(captcha.get("captcha")).get().satisfies(bytes -> assertThat(bytes).containsOnly((byte)0));
    }


    @Test
    @DisplayName("인증번호만 넣은 제출은 아이디와 비밀번호 제출 횟수에 넣지 않아, 인증번호를 틀려도 서버가 요청 단추를 다시 누를 조건이 되지 않는다")
    void codeSubmitIsNotCounted() {
        UUID key = UUID.randomUUID();
        LoginValues first = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any()))
            .thenReturn(submittedJudged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, first));
        logins.entry(browser(OWNER), key).orElseThrow().requestedAt = 1;
        LoginValues code = values("code", "123456");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(code), any()))
            .thenReturn(submittedJudged(LoginStep.CODE, form("https://nid.naver.com/2fa", 3, "code"), submitted(LoginStep.CODE)));

        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, code));

        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        assertThat(entry.submits).isEqualTo(1);
        assertThat(entry.requestedAt).isEqualTo(entry.submits);
    }


    @Test
    @DisplayName("카드 로그인이 끝나면 로그인 탭을 닫고 멈춘 탭을 기억한 작업 주소로 돌린다")
    void finishReloadsStuckTab() {
        UUID key = UUID.randomUUID();
        LoginTab fromStuck = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(fromStuck));
        LoginValues filled = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(fromStuck), any(), eq(filled), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 2), submitted(LoginStep.CREDENTIALS)));

        assertThat(CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, filled)).step()).isEqualTo(LoginStep.DONE);

        var order = inOrder(driver);
        order.verify(driver).close(browser(OWNER), "LOGIN1", Set.of());
        order.verify(driver).resumeWork(browser(OWNER), fromStuck);
    }


    @Test
    @DisplayName("상태 읽기가 끝낸 로그인 탭은 카드를 닫을 때 다시 닫지 않는다")
    void closesFinishedTabOnce() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form(LOGIN, 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));

        assertThat(logins.view(browser(OWNER), key, STUCK).step()).isEqualTo(LoginStep.DONE);
        logins.end(key, true);

        verify(driver).close(browser(OWNER), "LOGIN1", Set.of());
        verify(driver, never()).close(eq(browser(OWNER)), eq("LOGIN1"), eq(Set.of("username", "password", "code")));
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("멈춘 탭이 로그인 탭을 열 때의 주소를 떠났으면 사람이 간 화면의 입력을 지우지 않게 새로 고치지 않는다")
    void movedStuckTabIsNotReloaded() {
        UUID key = UUID.randomUUID();
        LoginTab fromStuck = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(fromStuck));
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form("https://order.naver.com/checkout", 1, "text")));
        LoginValues filled = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(fromStuck), any(), eq(filled), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 2), submitted(LoginStep.CREDENTIALS)));

        assertThat(CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, filled)).step()).isEqualTo(LoginStep.DONE);

        verify(driver, never()).reload(any(), anyString());
    }


    @Test
    @DisplayName("작업 주소로 돌아가지 못해도 끝을 뒤집지 않고 저장한 뒤 로그인 탭을 닫는다")
    void workFailureStillFinishes() {
        UUID key = UUID.randomUUID();
        LoginTab fromStuck = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(fromStuck));
        when(driver.resumeWork(browser(OWNER), fromStuck)).thenReturn(false);
        LoginValues filled = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(fromStuck), any(), eq(filled), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 2), submitted(LoginStep.CREDENTIALS)));

        LoginCardState done = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, filled));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("로그인 없이 카드를 닫으면 멈춘 탭을 새로 고치지 않는다")
    void closingWithoutLoginKeepsStuckTab() {
        UUID key = UUID.randomUUID();
        LoginTab fromStuck = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(fromStuck));
        when(driver.fill(eq(browser(OWNER)), eq(fromStuck), any(), any(), any())).thenReturn(submittedJudged(LoginStep.WRONG, form(LOGIN, 2, "username", "password"),
            submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));

        logins.end(key, false);

        verify(driver, never()).reload(any(), anyString());
    }


    @Test
    @DisplayName("틀린 비밀번호는 wrong 이고 저장하지 않으며, 저장할 수 없으면 save_unavailable 이다")
    void wrongAndUnavailable() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any())).thenReturn(submittedJudged(LoginStep.WRONG, form(LOGIN, 2, "username", "password"),
            submitted(LoginStep.CREDENTIALS)));

        LoginCardState wrong = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", "nope")));

        assertThat(wrong.step()).isEqualTo(LoginStep.WRONG);
        assertThat(wrong.notice()).isEqualTo("wrong");
        assertThat(wrong.fields()).containsExactly("username", "password");
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());

        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenReturn(SaveOutcome.UNAVAILABLE);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any())).thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3),
            submitted(LoginStep.CREDENTIALS)));
        assertThat(CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET))).notice()).isEqualTo("save_unavailable");
    }


    @Test
    @DisplayName("새 비밀번호 화면을 거친 흐름과 아이디를 모르는 흐름은 저장하지 않고 save_skipped 다")
    void skipsNewPasswordAndUnknownUsername() {
        UUID changed = UUID.randomUUID();
        LoginForm newPassword = new LoginForm(LOGIN, 2, true, List.of(new LoginForm.Field(0, "password", true, false)));
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.UNKNOWN, newPassword, submitted(LoginStep.CREDENTIALS)))
            .thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));

        CardFollows.unfold(logins, OWNER, changed, logins.submit(browser(OWNER), changed, STUCK, values("username", USER, "password", SECRET)));
        LoginCardState done = CardFollows.unfold(logins, OWNER, changed, logins.submit(browser(OWNER), changed, STUCK, values("username", USER, "password", SECRET)));

        assertThat(done.notice()).isEqualTo("save_skipped");

        UUID passwordOnly = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));
        assertThat(CardFollows.unfold(logins, OWNER, passwordOnly, logins.submit(browser(OWNER), passwordOnly, STUCK, values("password", SECRET))).notice()).isEqualTo("save_skipped");
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("로그인 마침 확인은 그 주인의 진행 기록이 끝을 보았을 때만 참이고, 기록이 없거나 승인을 기다리거나 다른 사용자면 거짓이다")
    void loggedInOnlyWhenOwnRecordFinished() {
        UUID done = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, done, logins.submit(browser(OWNER), done, STUCK, values("username", USER, "password", SECRET)));

        assertThat(new CardLoginFinish(logins, mock(LoginJudging.class)).loggedIn(browser(OWNER), done)).isTrue();
        assertThat(new CardLoginFinish(logins, mock(LoginJudging.class)).loggedIn(browser(OWNER + 1), done)).as("다른 사용자").isFalse();
        assertThat(new CardLoginFinish(logins, mock(LoginJudging.class)).loggedIn(browser(OWNER), UUID.randomUUID())).as("진행 기록 없음").isFalse();

        UUID settled = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, settled, logins.submit(browser(OWNER), settled, STUCK, values("username", USER, "password", SECRET)));
        assertThat(new CardLoginFinish(logins, mock(LoginJudging.class)).loggedIn(browser(OWNER), settled)).as("휴대폰 승인 기다림").isFalse();
    }


    @Test
    @DisplayName("사람 할 일을 기다리다 「다 했어요」 로 닫으면 판단이 끝을 볼 때 저장하고, 그만두면 칸을 비우고 탭을 닫기만 한다")
    void settledEndsWithSaveOnlyWhenDone() {
        UUID settled = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, settled, logins.submit(browser(OWNER), settled, STUCK, values("username", USER, "password", SECRET)));
        logins.entry(browser(OWNER), settled).orElseThrow().judgeOrigin = ORIGIN;

        logins.end(settled, true);

        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(released).hasValue(1);

        UUID stopped = UUID.randomUUID();
        CardFollows.unfold(logins, OWNER, stopped, logins.submit(browser(OWNER), stopped, STUCK, values("username", USER, "password", SECRET)));
        logins.end(stopped, false);

        assertThat(savedValues).hasSize(1);
        verify(driver).close(browser(OWNER), "LOGIN1", Set.of("username", "password", "code"));
        assertThat(released).hasValue(2);
    }


    @Test
    @DisplayName("승인 확인 중 브라우저 연결이 끊겨도 로그인 탭을 닫고 잠금을 놓는다")
    void approvalConfirmFailureStillClosesTab() {
        UUID key = UUID.randomUUID();
        LoginTab waiting = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(waiting));
        when(driver.fill(eq(browser(OWNER)), eq(waiting), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        when(driver.resumeWork(browser(OWNER), waiting)).thenThrow(new IllegalStateException("cdp"));

        logins.end(key, true);

        verify(driver).close(browser(OWNER), "LOGIN1", Set.of("username", "password", "code"));
        assertThat(released).hasValue(1);
        assertThat(savedValues).isEmpty();
        assertThat(logins.entry(browser(OWNER), key)).isEmpty();
    }


    @Test
    @DisplayName("휴대폰 승인을 기다리는 동안 다시 읽어 로그인 호스트 밖이면 저장하고 끝을 돌려준다")
    void settledViewFinishes() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3),
            submitted(LoginStep.CREDENTIALS)));

        LoginCardState state = logins.view(browser(OWNER), key, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(state.notice()).isEqualTo("saved");
        assertThat(savedValues).hasSize(1);
    }


    @Test
    @DisplayName("같은 넘기기에 요청이 겹치면 뒤의 제출은 BROWSER_LOGIN_BUSY, 카드 읽기는 판단 중이고 운전기는 한 번 돈다")
    void concurrentRequestIsBusy() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch filling = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any())).thenAnswer(call -> {
            filling.countDown();
            release.await(5, TimeUnit.SECONDS);
            return new Judged(LoginStep.WRONG, form(LOGIN, 2, "username", "password"), submitted(LoginStep.CREDENTIALS));
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<LoginCardState> first = pool.submit(() -> CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET))));
            assertThat(filling.await(5, TimeUnit.SECONDS)).isTrue();

            LoginValues late = values("username", USER, "password", SECRET);
            assertThatThrownBy(() -> CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, late)))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
            assertThat(logins.view(browser(OWNER), key, STUCK).step()).as("값을 넣는 중의 카드 읽기는 바쁨 대신 판단 중이다").isEqualTo(LoginStep.JUDGING);
            assertThat(late.get("password")).as("거절한 값도 지운다").get().satisfies(bytes -> assertThat(bytes).containsOnly((byte)0));
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).step()).isEqualTo(LoginStep.WRONG);
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("요청이 잠금을 쥔 동안의 상태 읽기는 오류 대신 마지막으로 알던 단계를 돌려준다")
    void viewWhileBusyReturnsLastKnownStep() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch filling = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger fills = new AtomicInteger();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any())).thenAnswer(call -> {
            if (fills.incrementAndGet() == 2) {
                filling.countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            return submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS));
        });
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<LoginCardState> second = pool.submit(() -> CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET))));
            assertThat(filling.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(logins.view(browser(OWNER), key, STUCK).step()).as("잠금을 못 잡아도 마지막 단계를 돌려준다").isEqualTo(LoginStep.HUMAN);
            release.countDown();
            assertThat(second.get(5, TimeUnit.SECONDS).step()).isEqualTo(LoginStep.HUMAN);
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("만든 지 10분이 지난 기록은 칸을 비우고 로그인 탭을 닫으며 잠금을 놓는다")
    void expiresAfterTenMinutes() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));

        now = now.plus(BrowserLogins.LIFETIME).minusSeconds(1);
        logins.expire();
        assertThat(released).hasValue(0);

        now = now.plusSeconds(2);
        logins.expire();

        assertThat(released).hasValue(1);
        verify(driver).close(browser(OWNER), "LOGIN1", Set.of("username", "password", "code"));
        assertThat(logins.view(browser(OWNER), key, STUCK).tab()).as("기록이 없어 멈춘 탭을 다시 판정한다").isEqualTo(STUCK);
    }


    @Test
    @DisplayName("저장이 예외로 끝나도 로그인 탭을 닫고 잠금을 놓으며 save_unavailable 이다")
    void saveFailureStillReleases() {
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenThrow(new IllegalArgumentException("db down"));
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));

        LoginCardState state = logins.submit(browser(OWNER), UUID.randomUUID(), STUCK, values("username", USER, "password", SECRET));

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(state.notice()).isEqualTo("save_unavailable");
        assertThat(released).hasValue(1);
        verify(driver).close(browser(OWNER), "LOGIN1", Set.of());
    }


    @Test
    @DisplayName("카드가 닫힌 기록을 늦게 잡은 요청은 새 로그인 탭을 열지 않고 닫힌 카드로 거절한다")
    @SuppressWarnings("unchecked")
    void endedEntryRefusesLateSubmit() {
        UUID key = UUID.randomUUID();
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.empty());
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        Map<UUID, Object> entries = (Map<UUID, Object>)ReflectionTestUtils.getField(logins, "entries");
        Object entry = entries.get(key);

        logins.end(key, false);
        // 끝내기가 맵에서 빼기 전에 기록을 받아 둔 요청이 끝내기 뒤에 잠금을 잡은 순서를 흉내 낸다
        entries.put(key, entry);
        LoginValues late = values("username", USER, "password", SECRET);

        assertThatThrownBy(() -> CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, late)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        verify(driver).open(browser(OWNER), STUCK);
        assertThat(late.get("password").orElseThrow()).containsOnly((byte)0);
    }


    @Test
    @DisplayName("카드가 닫힌 뒤에 처음 온 요청은 기록을 다시 만들지 않고 로그인 탭도 열지 않는다")
    void submitAfterEndIsRefused() {
        UUID key = UUID.randomUUID();
        logins.end(key, false);

        assertThatThrownBy(() -> CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        verify(driver, never()).open(any(), anyString());
        assertThat((Map<?, ?>)ReflectionTestUtils.getField(logins, "entries")).isEmpty();
    }


    @Test
    @DisplayName("칸에 넣지 않은 요청의 값은 저장 후보가 되지 않아, 인증번호 단계에 온 늦은 아이디·비밀번호가 저장값을 바꾸지 않는다")
    void onlySubmittedValuesAreSaved() {
        UUID key = UUID.randomUUID();
        LoginForm code = form("https://nid.naver.com/2fa", 2, "code");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.CODE, code, submitted(LoginStep.CREDENTIALS)))
            .thenReturn(new Judged(LoginStep.CODE, code, submitted(LoginStep.CREDENTIALS)))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CODE)));

        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", "stale-user", "password", "stale-secret")));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("code", "123456")));

        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @Test
    @DisplayName("승인을 기다리다 다시 읽은 화면이 새 비밀번호 화면이었으면 끝나도 저장하지 않는다")
    void newPasswordSeenWhileWaitingSkipsSave() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        LoginForm change = new LoginForm(LOGIN, 3, true, List.of(new LoginForm.Field(0, "password", true, false)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, change, submitted(LoginStep.CREDENTIALS)))
            .thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 4), submitted(LoginStep.CREDENTIALS)));

        logins.view(browser(OWNER), key, STUCK);
        LoginCardState done = logins.view(browser(OWNER), key, STUCK);

        assertThat(done.notice()).isEqualTo("save_skipped");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("로그인 탭이 닫힌 것을 확인하지 못하면 잠금을 쥔 채 다음 점검에서 다시 닫고 그때 놓는다")
    void unconfirmedCloseKeepsLockUntilRetry() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        when(driver.close(any(), anyString(), anySet())).thenReturn(false).thenReturn(true);

        logins.end(key, false);
        assertThat(released).hasValue(0);

        logins.expire();
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("로그인 탭을 열 수 없는 화면이면 원격 화면으로 멈춘 탭을 열게 UNKNOWN 이다")
    void unknownWhenTabCannotOpen() {
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.empty());

        LoginCardState state = logins.submit(browser(OWNER), UUID.randomUUID(), STUCK, values("username", USER, "password", SECRET));

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.tab()).isEqualTo(STUCK);
        verify(driver, never()).fill(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("원격 화면을 열지 않은 카드 로그인은 보기와 값 넣기에서 제출 감지를 걸지 않는다")
    void cardLoginWithoutScreenNeverWatches() {
        UUID key = UUID.randomUUID();
        LoginValues first = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));

        logins.view(browser(OWNER), key, STUCK);
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, first));

        verify(watcher, never()).watch(any(), any(), any());
    }


    @Test
    @DisplayName("사람이 원격 화면을 열면 그때부터 로그인 진행 기록을 보존하고, 뒤따른 조회는 사람 활동을 갱신하지 않는다")
    void openingScreenRetainsLoginWithoutCountingPolls() {
        UUID key = UUID.randomUUID();
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 1, "username", "password"), LoginForm.Progress.FRESH));
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.empty());
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(6 * 60);
        Instant opened = now;

        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(5 * 60);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).tab()).isEqualTo(tab.tab());
        logins.expire();

        assertThat(logins.humanActivityAt(browser(OWNER), key)).contains(opened);
        assertThat(released).hasValue(0);
    }


    @Test
    @DisplayName("원격 화면을 열면 새 로그인 탭에 제출 감지를 걸고, 「다 했어요」 뒤 판단이 끝을 보면 받은 값을 저장한 뒤 감지를 멈춘다")
    void screenCapturesSubmitAndSaves() {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        AtomicInteger stopped = new AtomicInteger();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)stopped::incrementAndGet;
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));

        LoginCardState screen = logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        onSubmit.get().accept(onLoginPage(key, values("username", "first-user", "password", "first-pass").fromPasswordField("login-field")));
        onSubmit.get().accept(onLoginPage(key, values("username", USER, "password", SECRET).fromPasswordField("login-field")));
        // 판단하지 못하면 끝으로 보지 않고, 받은 값을 둔 채 다시 누르게 한다
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, null, LoginForm.Progress.FRESH))
            .thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"))
            .thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        // 앞선 답 지우기, 유지 질문 확인, 끝 판단이 차례로 요약을 읽는다. 처음 「다 했어요」 의 세 번은 읽지 못한다
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(new LoginScreenDigest("https://www.naver.com/", "네이버", 10,
            List.of(), List.of(), List.of())));
        assertThatThrownBy(() -> logins.done(browser(OWNER), key))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        // 사람이 브라우저를 쥐어 판정이 예외로 끝나도 받은 값은 남는다
        assertThatThrownBy(() -> logins.done(browser(OWNER), key))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThat(savedValues).isEmpty();
        LoginCardState done = logins.done(browser(OWNER), key);

        assertThat(screen.tab()).isEqualTo("LOGIN1");
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(stopped).hasValue(1);
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("원격 화면에서 서버가 켜 둔 유지 선택을 켠 채 제출하고 마치면 카드를 낸 실행에 켠 사이트를 한 번 적고, 꺼서 제출했거나 켜 둔 선택이 없었거나 실행을 몰라 끝을 판단하지 못하면 적지 않는다")
    void screenKeepCountsOnlyWhenSubmittedOn() {
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));

        LoginEntry on = screenSubmitAndDone(values("username", USER, "password", SECRET).withKeep(true), 42L);
        screenSubmitAndDone(values("username", USER, "password", SECRET).withKeep(false), 43L);
        screenSubmitAndDone(values("username", USER, "password", SECRET), 44L);
        screenSubmitAndDone(values("username", USER, "password", SECRET).withKeep(true), null);

        verify(keepRecords).kept(OWNER, 42L, List.of("naver.com"));
        verify(keepRecords, times(1)).kept(anyLong(), any(), any());
        assertThat(on.keptSites).as("적은 뒤 비워 다른 끝 자리가 다시 적지 않는다").isEmpty();
    }


    @Test
    @DisplayName("카드 제출에서 유지를 켰지만 거절돼 원격 화면으로 넘어간 뒤 사람이 유지를 끄거나 켜짐을 모르게 제출해 마치면 켠 사이트로 적지 않는다")
    void screenSubmitOffDropsEarlierKeep() {
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));

        screenSubmitAndDone(values("username", USER, "password", SECRET).withKeep(false), 45L, "naver.com");
        screenSubmitAndDone(values("username", USER, "password", SECRET), 46L, "naver.com");
        screenSubmitAndDone(values("username", USER, "password", SECRET).withKeep(true), 47L, "naver.com");

        verify(keepRecords).kept(OWNER, 47L, List.of("naver.com"));
        verify(keepRecords, times(1)).kept(anyLong(), any(), any());
    }


    /** 새 카드에서 원격 화면을 열고 제출 감지에 그 값을 넘긴 뒤 「다 했어요」 를 누른 진행 기록이다. */
    private LoginEntry screenSubmitAndDone(LoginValues submitted, Long origin) {
        return screenSubmitAndDone(submitted, origin, null);
    }


    /** {@code keptBefore} 가 있으면 원격 화면을 열기 전 카드 제출에서 그 사이트의 유지를 켠 것으로 둔다. */
    private LoginEntry screenSubmitAndDone(LoginValues submitted, Long origin, String keptBefore) {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        logins.screen(browser(OWNER), key, STUCK);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judgeOrigin = origin;
        if (keptBefore != null) {
            entry.keptSites.add(keptBefore);
        }
        onSubmit.get().accept(onLoginPage(key, submitted));
        if (origin == null) {
            // 판단을 부를 실행을 모르면 끝을 정하지 못해 저장하지도 켠 사이트를 적지도 않는다
            assertThatThrownBy(() -> logins.done(browser(OWNER), key)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));
            return entry;
        }
        assertThat(logins.done(browser(OWNER), key).step()).isEqualTo(LoginStep.DONE);
        return entry;
    }


    @Test
    @DisplayName("카드가 넣을 칸을 찾지 못한 화면(보안 키패드)에서 원격 화면으로 마치면 값을 받지 못해도 다시 넣어 달라고 하지 않고 저장 없이 끝낸다")
    void screenWithoutFieldsNeverAsksAgain() {
        UUID key = UUID.randomUUID();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        when(saved.available()).thenReturn(true);
        // 글자를 직접 받는 칸이 없는 로그인 화면이라 카드는 넣을 칸 없이 원격 화면만 권한다
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(LOGIN, 1)));
        assertThat(logins.view(browser(OWNER), key, STUCK).step()).isEqualTo(LoginStep.UNKNOWN);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);

        LoginCardState done = logins.done(browser(OWNER), key);

        assertThat(done.notice()).isNotEqualTo("reenter");
        assertThat(done.fields()).isEmpty();
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("값을 받지 못한 채 끝나면 reenter 로 아이디·비밀번호 칸을 돌려주고, 다시 받은 값은 사이트에 넣지 않고 바로 저장한다")
    void reenterSavesWithoutFilling() {
        UUID key = UUID.randomUUID();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        when(saved.available()).thenReturn(true);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);

        LoginCardState asked = logins.done(browser(OWNER), key);
        // 카드를 새로 그려 다시 읽어도 같은 칸이 남는다
        LoginCardState again = logins.view(browser(OWNER), key, STUCK);
        LoginCardState stored = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));

        assertThat(asked).isEqualTo(new LoginCardState("naver.com", "네이버", LoginStep.DONE, List.of("username", "password"), "reenter", null));
        assertThat(again).isEqualTo(asked);
        assertThat(stored.notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        verify(driver, never()).fill(any(), any(), any(), any(), any());
        verify(driver).judge(eq(browser(OWNER)), eq(tab), any());
    }


    @Test
    @DisplayName("값을 다시 받는 동안 다른 창에서 화면을 다시 열고 「다 했어요」 를 눌러도, 그사이 바뀐 화면으로 끝내지 않고 다시 낸 값을 저장한다")
    void doneAgainWhileReenteringKeepsReenterCard() {
        UUID key = UUID.randomUUID();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        when(saved.available()).thenReturn(true);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        LoginCardState asked = logins.done(browser(OWNER), key);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, new LoginForm("https://nid.naver.com/change", 4, true, List.of()), LoginForm.Progress.FRESH));

        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(logins.done(browser(OWNER), key)).isEqualTo(asked);

        assertThat(logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @Test
    @DisplayName("값을 다시 받는 동안 다른 창에 남은 앞 카드의 인증번호나 아이디만 내면, 로그인을 마치지 않고 같은 칸을 다시 보이며 다시 낸 값을 저장한다")
    void partialValuesWhileReenteringKeepReenterCard() {
        UUID key = UUID.randomUUID();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        when(saved.available()).thenReturn(true);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        LoginCardState asked = logins.done(browser(OWNER), key);

        assertThat(logins.submit(browser(OWNER), key, STUCK, values("code", "123456"))).isEqualTo(asked);
        assertThat(logins.submit(browser(OWNER), key, STUCK, values("username", USER))).isEqualTo(asked);
        assertThat(savedValues).isEmpty();

        assertThat(logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @Test
    @DisplayName("원격 화면으로 끝낸 로그인의 값을 다시 받을 때도 다른 사이트를 보이던 카드의 값은 저장하지 않고 같은 칸을 다시 보인다")
    void reenterRefusesValuesShownOnOtherSite() {
        UUID key = UUID.randomUUID();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        when(saved.available()).thenReturn(true);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        LoginCardState asked = logins.done(browser(OWNER), key);

        LoginCardState refused = logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET).shownOn("example.com"));

        assertThat(refused).as("같은 칸에 까닭만 더한다").isEqualTo(asked.withRefusedReason(LoginCardState.RefusedReason.SITE_CHANGED, "naver.com"));
        assertThat(savedValues).isEmpty();
        assertThat(logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET).shownOn("naver.com")).notice()).isEqualTo("saved");
    }


    @Test
    @DisplayName("판단이 로그인 칸이 남았다고 보면 「다 했어요」 뒤 값 받기 카드로 돌아가 받은 값을 저장하지 않고, 새 비밀번호 화면으로 끝나면 저장도 다시 묻기도 하지 않는다")
    void doneWithoutSaving() {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 3, "username", "password"), LoginForm.Progress.FRESH));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        onSubmit.get().accept(onLoginPage(key, values("username", USER, "password", "wrong")));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2}");
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "로그인", 3, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호")),
            List.of())));

        LoginCardState stillLogin = logins.done(browser(OWNER), key);

        assertThat(stillLogin.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(stillLogin.notice()).isNull();
        assertThat(savedValues).isEmpty();
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest("https://nid.naver.com/change", "바꾸기", 4, List.of(),
            List.of(), List.of())));
        // 새 비밀번호 화면으로 끝나면 받은 값이 있어도 저장하지 않고 다시 묻지도 않는다
        UUID changed = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, new LoginForm("https://nid.naver.com/change", 4, true, List.of()), LoginForm.Progress.FRESH));
        logins.screen(browser(OWNER), changed, STUCK, ORIGIN);
        onSubmit.get().accept(onLoginPage(changed, values("username", USER, "password", "new-secret")));
        LoginCardState newPassword = logins.done(browser(OWNER), changed);
        assertThat(newPassword.fields()).isEmpty();
        assertThat(newPassword.notice()).isNull();
        assertThat(savedValues).isEmpty();
        // 감지를 걸지 않은 카드는 서버에 남길 것이 없다
        assertThat(logins.done(browser(OWNER), UUID.randomUUID()).step()).isEqualTo(LoginStep.DONE);
    }


    @Test
    @DisplayName("카드로 아이디를 넣은 뒤 비밀번호 단계만 원격 화면으로 마치면 감지한 빈 아이디 대신 앞서 넣은 아이디로 저장한다")
    void keepsCardUsernameWhenScreenSendsNone() {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        LoginValues username = values("username", USER);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(username), any()))
            .thenReturn(submittedJudged(LoginStep.UNKNOWN, form("https://accounts.google.com/pw", 2), submitted(LoginStep.USERNAME)));
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://mail.google.com/", 3), LoginForm.Progress.FRESH));

        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, username));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        onSubmit.get().accept(onLoginPage(key, values("username", "", "password", SECRET)));
        LoginCardState done = logins.done(browser(OWNER), key);

        assertThat(done.notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @Test
    @DisplayName("원격 화면에서 로그인하고, 판단이 2차 비밀번호 화면이라고 답한 뒤 다른 칸에서 PIN 을 내면 앞서 낸 아이디와 비밀번호, 켠 유지를 그대로 저장한다")
    void otherPasswordFieldKeepsEarlierValues() {
        UUID key = UUID.randomUUID();
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);

        screen.accept(submittedEvent(USER, SECRET, "login-field", true));
        logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(secondPassword(), PIN_PAGE, now);
        screen.accept(submittedEvent("", "482913", "pin-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("다른 칸의 값이 앞서 낸 값을 바꿨다");
        verify(keepRecords).kept(OWNER, ORIGIN, List.of("naver.com"));
    }


    @Test
    @DisplayName("원격 화면에서 틀린 값을 낸 뒤 비밀번호 칸만 있는 재입력 화면에서 다시 내면 앞서 낸 아이디와 새 비밀번호를 저장한다")
    void samePasswordFieldKeepsUsername() {
        UUID key = UUID.randomUUID();
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);

        screen.accept(submittedEvent(USER, "wrong", "login-field", null));
        screen.accept(submittedEvent("", "wrong-again", "login-field", null));
        screen.accept(submittedEvent("", SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("재입력한 비밀번호나 앞서 낸 아이디를 잃었다");
    }


    @Test
    @DisplayName("카드로 아이디를 넣고 원격 화면에서 비밀번호와 PIN 을 판단이 돌기 전에 이어 내면 어느 것도 저장하지 않고 다시 묻는다")
    void pinNeverReplacesPasswordOfCardUsername() {
        UUID key = UUID.randomUUID();
        LoginValues username = values("username", USER);
        when(saved.available()).thenReturn(true);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(username), any()))
            .thenReturn(submittedJudged(LoginStep.UNKNOWN, form("https://nid.naver.com/pw", 2), submitted(LoginStep.USERNAME)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, username));
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);

        screen.accept(submittedEvent("", SECRET, "login-field", null));
        screen.accept(submittedEvent("", "482913", "pin-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    /** 원격 화면을 열고, 브라우저 서비스가 보낸 제출 사건을 그 감지에 넘기는 것을 돌려준다. 「다 했어요」 의 판단은 끝이다. */
    private Consumer<JsonNode> screenWatch(UUID key) {
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        return event -> LoginSubmitWatch.submitted(event, tab.loginHost(), onSubmit.get());
    }


    /** 판단이 로그인 비밀번호를 묻는다고 답할 화면이다. 비밀번호 칸의 이름은 {@code login-field} 다. */
    private static final LoginScreenDigest LOGIN_PAGE = passwordPage("비밀번호", "login-field");

    /** 2차 비밀번호를 묻는 화면이다. 비밀번호 칸의 이름은 {@code pin-field} 다. */
    private static final LoginScreenDigest PIN_PAGE = passwordPage("계좌 비밀번호", "pin-field");


    private static LoginScreenDigest passwordPage(String label, String name) {
        return new LoginScreenDigest("https://nid.naver.com/login", "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", label, "", name, "", -1, "", false)), List.of());
    }


    /** 브라우저 서비스가 알린, 비밀번호를 낸 화면이다. 칸 이름이 {@code login-field} 이거나 모르면 {@link #LOGIN_PAGE} 이고, 그 밖에는 판단한 적 없는 화면이다. */
    private static String screenOf(String field) {
        LoginScreenDigest page = "pin-field".equals(field) ? PIN_PAGE : LOGIN_PAGE;
        return field == null || field.equals(page.elements().getFirst().name()) ? page.passwordScreen(1).orElseThrow() : "unjudged-" + field;
    }


    /** 판단이 {@link #LOGIN_PAGE} 를 로그인 비밀번호 화면이라고 답했다. */
    private void loginPageJudged(UUID key) {
        logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(loginPassword(), LOGIN_PAGE, now);
    }


    private LoginValues onLoginPage(UUID key, LoginValues typed) {
        return JudgeDoubles.onLoginPage(logins.entry(browser(OWNER), key).orElseThrow(), typed, now);
    }


    /** 브라우저 서비스가 보내는 제출 사건이다. {@code field} 와 {@code keep} 은 모르면 null 이다. */
    private JsonNode submittedEvent(String username, String password, String field, Boolean keep) {
        Map<String, Object> event = new HashMap<>(Map.of("type", "submitted", "host", tab.loginHost(),
            "values", Map.of("username", username, "password", password)));
        if (field != null) {
            event.put("field", field);
        }
        event.put("screen", screenOf(field));
        if (keep != null) {
            event.put("keep", keep);
        }
        return JsonMapper.builder().build().valueToTree(event);
    }


    /** 저장한 값이 {@link #USER} 와 {@link #SECRET} 하나인지 본다. 실패 출력에 값을 남기지 않는다. */
    private void assertSaved(String failure) {
        assertThat(savedValues.equals(List.of(USER + "/" + SECRET))).as(failure).isTrue();
    }


    @Test
    @DisplayName("사람 할 일을 기다리던 카드 로그인을 원격 화면으로 마치고 판단이 끝을 보면 카드로 넣은 값을 저장하고, 다시 넣어 달라는 중의 「저장 안 함」 은 저장하지 않는다")
    void settledCardFinishedOnScreen() {
        UUID key = UUID.randomUUID();
        LoginValues first = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, first, ORIGIN));
        assertThat(judgedApproval(key, 5).approval()).as("승인을 기다리는 카드").isNotNull();
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(page(20, "검색")));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);

        // 감지도 카드 값도 없이 다시 넣어 달라는 중에 「저장 안 함」 으로 닫으면 저장하지 않는다
        UUID other = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        logins.screen(browser(OWNER), other, STUCK, ORIGIN);
        assertThat(logins.done(browser(OWNER), other).notice()).isEqualTo("reenter");
        logins.end(other, true);
        assertThat(savedValues).hasSize(1);
    }


    @Test
    @DisplayName("보안문자가 더해져 비밀번호 칸이 남은 화면이나 승인이 풀려 로그인 칸이 다시 보인 화면에서 마치면 받은 값도 카드 값도 저장하지 않는다")
    void ambiguousScreenDoesNotSave() {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, form(LOGIN, 3, "username", "password", "text"), LoginForm.Progress.FRESH));
        // 판단이 보안문자가 더해진 로그인 화면으로 본다
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"화면의 보안문자를 풀어 주세요\"}");
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        onSubmit.get().accept(onLoginPage(key, values("username", USER, "password", "wrong")));
        assertThat(logins.done(browser(OWNER), key).notice()).isNull();

        UUID settled = UUID.randomUUID();
        LoginValues first = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 4, "username", "password"), LoginForm.Progress.FRESH));
        CardFollows.unfold(logins, OWNER, settled, logins.submit(browser(OWNER), settled, STUCK, first));
        logins.screen(browser(OWNER), settled, STUCK, ORIGIN);
        assertThat(logins.done(browser(OWNER), settled).notice()).isNull();
        logins.end(settled, true);

        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("다시 로그인이 넘긴 로그인 탭은 칸을 비우고 닫힌 것을 확인했을 때만 잠금을 놓고, 확인하지 못하면 다음 점검에서 다시 닫는다")
    void disposeReleasesOnlyWhenClosed() {
        when(driver.close(any(), anyString(), anySet())).thenReturn(false, true);

        logins.dispose(browser(OWNER), tab);
        assertThat(released).hasValue(0);
        verify(driver).close(eq(browser(OWNER)), eq("LOGIN1"), eq(Set.of("username", "password", "code")));

        logins.expire();
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("이미 닫힌 카드에는 다시 로그인이 남긴 로그인 탭을 넘기지 않고 닫는다")
    void adoptAfterCloseClosesTab() {
        UUID key = UUID.randomUUID();
        logins.end(key, false);

        logins.adopt(key, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN,
            LoginForm.Progress.FRESH, tab));

        verify(driver).close(eq(browser(OWNER)), eq("LOGIN1"), eq(Set.of("username", "password", "code")));
        assertThat(released).hasValue(1);
    }


    @Test
    @DisplayName("저장한 로그인을 해 보다 사이트가 막았으면 넘길 탭이 있든 없든 이어받는 카드에 막힘과 그 사이트를 남긴다")
    void adoptMarksBlockedCard() {
        UUID withoutTab = UUID.randomUUID();
        logins.adopt(withoutTab, browser(OWNER), Relogin.skipped("naver.com").withSiteBlocked());
        verify(blocks).blocked(withoutTab, OWNER, "naver.com");

        UUID withTab = UUID.randomUUID();
        logins.adopt(withTab, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN,
            LoginForm.Progress.FRESH, tab).withSiteBlocked());
        verify(blocks).blocked(withTab, OWNER, "naver.com");
        assertThat(logins.entry(browser(OWNER), withTab).orElseThrow().siteBlocked).as("만료 점검이 다시 볼 표시가 이어받은 기록에 남는다").isTrue();
    }


    @Test
    @DisplayName("다시 로그인이 남긴 기록을 카드가 이어받으면, 그 전에 화면을 열었어도 카드에서 하는 로그인은 막지 않는다")
    void adoptedCardIgnoresOpenedScreen() {
        LoginEntry stopped = new LoginEntry(browser(OWNER), Instant.now());
        stopped.tab = tab;
        stopped.taken = () -> true;
        logins.park(stopped);
        UUID card = UUID.randomUUID();

        logins.adopt(card, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN,
            LoginForm.Progress.FRESH, tab));

        LoginEntry adopted = logins.entry(browser(OWNER), card).orElseThrow();
        assertThat(adopted).isSameAs(stopped);
        assertThat(adopted.taken.getAsBoolean()).isFalse();
    }


    @Test
    @DisplayName("막히지 않은 다시 로그인을 이어받은 카드에는 막힘을 남기지 않는다")
    void adoptLeavesOrdinaryCardOpen() {
        UUID card = UUID.randomUUID();
        logins.adopt(card, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN,
            LoginForm.Progress.FRESH, tab));

        verify(blocks, never()).blocked(any(), anyLong(), any());
        assertThat(logins.entry(browser(OWNER), card).orElseThrow().siteBlocked).isFalse();
    }


    @Test
    @DisplayName("카드 줄에 막힘을 적지 못해도 로그인은 계속하고 진행 기록의 표시는 남는다")
    void keepsBlockMarkWhenRecordFails() {
        doThrow(new IllegalStateException("db")).when(blocks).blocked(any(), anyLong(), any());
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-12T00:00:00Z"));
        entry.card = UUID.randomUUID();
        new LoginCards(driver, JudgeDoubles.lateSaves(saved), Clock.systemUTC(), blocks).siteBlocked(entry);
        assertThat(entry.siteBlocked).as("적지 못하면 만료 점검이 볼 표시가 남는다").isTrue();
    }


    @Test
    @DisplayName("다시 로그인이 저장 비밀번호를 넣고 인증번호나 휴대폰 승인에서 멈춰 카드가 이어받은 뒤 사람이 그 단계만 마치면, 새 값이 없어 저장하지 않고 넣은 저장값의 줄을 확인된 것으로 기록한다")
    void adoptedSavedValuesAreConfirmedOnFinish() {
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-12T00:00:00Z"));
        entry.tab = tab;
        entry.site = "naver.com";
        entry.savedValuesSite = "naver.com";

        SaveOutcome outcome = cards(driver, saved).save(entry);

        assertThat(outcome).isEqualTo(SaveOutcome.SKIPPED);
        verify(saved).recordValuesUsed(OWNER, "naver.com");
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("저장값을 넣은 흐름이라도 사람이 카드에 새 비밀번호를 넣어 끝났으면 그 새 값을 쓸 수 있음으로 저장하고, 넣었던 저장값을 확인된 것으로 기록하지 않는다")
    void cardValuesWinOverAdoptedSavedValues() {
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenReturn(SaveOutcome.REPLACED);
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-12T00:00:00Z"));
        entry.tab = tab;
        entry.site = "naver.com";
        entry.savedValuesSite = "naver.com";
        entry.submitted(JudgeDoubles.sent("naver.com", tab.loginHost(), USER, "fixed-pw", Instant.EPOCH));

        cards(driver, saved).save(entry);

        verify(saved).save(eq(OWNER), eq("naver.com"), anyString(), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).recordValuesUsed(anyLong(), anyString());
    }


    @Test
    @DisplayName("저장값을 넣은 흐름에서 사람이 카드로 새 비밀번호를 제출했는데 추가 인증이 길어져 값의 수명 10분이 지나 지워진 뒤 끝나도, 넣었던 저장값을 확인된 것으로 기록하지 않는다")
    void wipedCardValuesDoNotConfirmAdoptedSavedValues() {
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-12T00:00:00Z"));
        entry.tab = tab;
        entry.site = "naver.com";
        entry.savedValuesSite = "naver.com";
        entry.submitted(JudgeDoubles.sent("naver.com", tab.loginHost(), USER, "fixed-pw", Instant.EPOCH));
        entry.wipe();

        SaveOutcome outcome = cards(driver, saved).save(entry);

        assertThat(outcome).isEqualTo(SaveOutcome.SKIPPED);
        verify(saved, never()).recordValuesUsed(anyLong(), anyString());
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    private static final String GUIDE = "fos-test-guide 카카오톡 메시지를 확인해 주세요";
    private static final Long ORIGIN = 41L;


    /** 승인 화면의 요약이다. 글 0 은 안내, 글 1 은 넣은 아이디를 그린 글, 요소 2 와 3 은 단추다. */
    private static LoginScreenDigest approvalDigest(double origin) {
        return new LoginScreenDigest("https://nid.naver.com/approve", "승인", origin,
            List.of(new LoginScreenDigest.Text(0, GUIDE), new LoginScreenDigest.Text(1, USER + " 님의 휴대폰"), new LoginScreenDigest.Text(2, "남은 시간 4:59")),
            List.of(new LoginScreenDigest.Element(2, "button", "button", "", "다른 방법으로 인증"),
                new LoginScreenDigest.Element(3, "button", "button", "", "Send the verification request again to my phone")),
            List.of());
    }


    private static final String APPROVAL_ANSWER = """
        {"login": true, "stage": "approval", "guide": [0], "remainingSeconds": 299,
         "buttons": [{"n": 2, "use": "other_method"}, {"n": 3, "use": "resend"}]}""";


    /** 아이디와 비밀번호를 넣어 휴대폰 승인을 기다리는 기록을 만든다. */
    private UUID settledEntry() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS)));
        return key;
    }


    /** 판단이 승인 화면이라고 본 카드다. 처음 본 화면은 1초 그대로인 뒤에 판단하므로 두 번 읽는다. */
    private LoginCardState judgedApproval(UUID key, double origin) {
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(approvalDigest(origin)));
        judge.answer.set(APPROVAL_ANSWER);
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        return logins.view(browser(OWNER), key, STUCK, ORIGIN);
    }


    private static final String AUTO_ANSWER = "{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"service\": \"site\", \"auto\": 2}";


    /** "다음에 하기" 단추가 있는 로그인 탭의 화면을 정한 답으로 판단한 카드다. {@code origin} 이 다르면 새 문서다. */
    private LoginCardState judgedNext(UUID key, double origin, String answer) {
        nextScreen(origin, answer);
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        return logins.view(browser(OWNER), key, STUCK, ORIGIN);
    }


    private void nextScreen(double origin, String answer) {
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest("https://nid.naver.com/next", "안내", origin,
            List.of(new LoginScreenDigest.Text(0, "로그인 알림을 받으시겠어요")), List.of(new LoginScreenDigest.Element(2, "button", "button", "", "다음에 하기")),
            List.of())));
        judge.answer.set(answer);
    }


    /** 값을 제출한 뒤 사람이 원격 화면을 연 진행이다. */
    private UUID screenHeldEntry() {
        UUID key = settledEntry();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        return key;
    }


    @Test
    @DisplayName("사람이 원격 화면을 연 동안 카드를 다시 읽어도 판단이 고른 이어 가기 단추와 기기 기억 선택을 서버가 누르지 않는다")
    void viewPressesNothingWhileScreenHeld() {
        UUID key = screenHeldEntry();

        LoginCardState next = judgedNext(key, 5, AUTO_ANSWER);
        LoginCardState approval = judgedNext(key, 6, "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"keep\": 2}");

        verify(elements, never()).attempt(any(), any(), any(), any());
        verify(judge.keepDriver, never()).keep(any(), any(), anyBoolean());
        assertThat(next.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(approval.step()).isEqualTo(LoginStep.HUMAN);
    }


    @Test
    @DisplayName("누를 단추가 없는 화면에서 「다 했어요」 를 눌러 끝이 아니라고 나온 뒤에는, 다음 화면에서 판단이 고른 이어 가기 단추를 다시 스스로 누른다")
    void autoPressResumesAfterUnfinishedDone() {
        UUID key = screenHeldEntry();
        nextScreen(5, "{\"login\": true, \"stage\": \"human\"}");

        LoginCardState unfinished = logins.done(browser(OWNER), key);

        assertThat(unfinished.step()).isEqualTo(LoginStep.HUMAN);
        verify(elements, never()).attempt(any(), any(), any(), any());

        judgedNext(key, 6, AUTO_ANSWER);

        verify(elements).attempt(eq(browser(OWNER)), eq(tab), any(), eq(new LoginScreenDigest.Element(2, "button", "button", "", "다음에 하기")));
    }


    @Test
    @DisplayName("사람이 원격 화면에서 접힌 간편 로그인을 펼쳤는데 화면 지문이 그대로여도, 「다 했어요」 를 누를 때마다 앞 판단을 쓰지 않고 새로 판단한다")
    void doneJudgesAgainWithSamePrint() {
        UUID key = screenHeldEntry();
        nextScreen(5, "{\"login\": true, \"stage\": \"human\"}");
        logins.done(browser(OWNER), key);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        int before = judge.runs.size();
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}]}");

        LoginCardState opened = logins.done(browser(OWNER), key);

        assertThat(judge.runs).as("돌려받은 화면을 한 번만 새로 판단한다").hasSize(before + 1);
        assertThat(opened.choices()).singleElement().satisfies(choice -> assertThat(choice.label()).isEqualTo("다음에 하기"));
    }


    private static final String REQUEST_ANSWER = "{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [2], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"service\": \"site\", \"auto\": 2}";


    /** 인증번호 칸과 요청 단추가 있는 화면을 두 번씩 읽는다. 마지막으로 본 카드를 돌려준다. */
    private LoginCardState readCodeScreen(UUID key, double origin, int reads) {
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest("https://nid.naver.com/code", "인증", origin,
            List.of(new LoginScreenDigest.Text(0, "인증번호를 받아 주세요")), List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호"),
                new LoginScreenDigest.Element(2, "button", "button", "", "인증번호 받기")),
            List.of())));
        judge.answer.set(REQUEST_ANSWER);
        LoginCardState seen = null;
        for (int i = 0; i < reads; i++) {
            seen = logins.view(browser(OWNER), key, STUCK, ORIGIN);
            now = now.plusSeconds(1);
        }
        return seen;
    }


    @Test
    @DisplayName("누르기 직전에 인증번호 요청 단추가 다시 그려져 요청을 보내지 못하면, 새로 판단해 한 번 더 누른다")
    void codeRequestNotSentIsJudgedAndPressedAgain() {
        UUID key = settledEntry();
        doReturn(PressOutcome.NOT_SENT, PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());

        readCodeScreen(key, 5, 8);

        verify(elements, times(2)).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("다시 판단해도 요청을 보내지 못하면 더 누르지 않고 요청 단추를 카드에 보인다")
    void codeRequestNeverSentShowsButton() {
        UUID key = settledEntry();
        doReturn(PressOutcome.NOT_SENT).when(elements).attempt(any(), any(), any(), any());

        LoginCardState seen = readCodeScreen(key, 5, 10);

        verify(elements, times(2)).attempt(any(), any(), any(), any());
        assertThat(seen.step()).isEqualTo(LoginStep.CODE);
        assertThat(seen.codeRequests()).extracting(LoginCardState.CodeRequest::label).containsExactly("인증번호 받기");
    }


    @Test
    @DisplayName("인증번호 요청을 보냈는데 눌렸는지 모르면, 새 문서가 열려도 저절로 다시 누르지 않고 다시 보내기를 보인다")
    void codeRequestWithUnknownOutcomeIsNotRepeated() {
        UUID key = settledEntry();
        doReturn(PressOutcome.UNKNOWN).when(elements).attempt(any(), any(), any(), any());

        readCodeScreen(key, 5, 6);
        LoginCardState seen = readCodeScreen(key, 6, 6);

        verify(elements, times(1)).attempt(any(), any(), any(), any());
        assertThat(seen.codeRequests()).extracting(LoginCardState.CodeRequest::resend).containsExactly(true);
    }


    @Test
    @DisplayName("판단 전에는 JUDGING 이고, 판단이 승인 화면이면 안내, 남은 시간, 쓰임을 단 단추를 돌려주며 같은 문서는 다시 판단하지 않는다")
    void judgedApprovalShowsGuideTimerAndUses() {
        UUID key = settledEntry();
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(approvalDigest(5)));
        judge.answer.set(APPROVAL_ANSWER);

        LoginCardState waiting = logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        LoginApproval first;
        try (LogCapture logs = LogCapture.of(LoginJudge.class, Level.DEBUG)) {
            first = logins.view(browser(OWNER), key, STUCK, ORIGIN).approval();
            assertThat(String.join("\n", logs.messages(Level.DEBUG))).doesNotContain("fos-test-guide");
        }
        now = now.plusSeconds(2);
        LoginApproval second = logins.view(browser(OWNER), key, STUCK, ORIGIN).approval();

        assertThat(waiting.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(waiting.screen()).isEqualTo(LoginCardState.SECONDARY);
        assertThat(first.guide()).containsExactly(GUIDE);
        assertThat(first.remaining()).isEqualTo(299);
        assertThat(second.remaining()).as("같은 판단을 다시 써도 남은 시간은 준다").isEqualTo(297);
        assertThat(first.actions()).extracting(LoginApproval.Action::label)
            .containsExactly("다른 방법으로 인증", "Send the verification request again to my phone");
        assertThat(first.actions()).extracting(LoginApproval.Action::use).containsExactly("OTHER_METHOD", "RESEND");
        assertThat(first.actions()).extracting(LoginApproval.Action::resend).containsExactly(false, true);
        assertThat(second.actions().getFirst().id()).isEqualTo(first.actions().getFirst().id()).matches("[0-9a-f]{32}");
        assertThat(judge.runs).hasSize(1);
        assertThat(judge.runs.getFirst().originExecutionId()).isEqualTo(ORIGIN);
        assertThat(judge.runs.getFirst().input()).as("넣은 아이디와 비밀번호는 가려서 보낸다").doesNotContain(USER).doesNotContain(SECRET)
            .contains(LoginScreenDigest.MASK);
    }


    @Test
    @DisplayName("넘겨받은 멈춘 탭이 이미 승인 화면이면 로그인 탭이 없어 누를 수 없는 단추는 내지 않고 안내만 보인다")
    void stuckApprovalOffersNoButtons() {
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(approvalDigest(5)));
        judge.answer.set(APPROVAL_ANSWER);
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);

        LoginCardState state = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(state.approval().guide()).containsExactly(GUIDE);
        assertThat(state.approval().actions()).isEmpty();
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("판단이 로그인 화면이 아니라고 보면 NOT_LOGIN, 판단이 실패하면 UNKNOWN 이고 둘 다 화면 단추가 크다")
    void notLoginAndFailureAskForScreen() {
        LoginScreenDigest page = new LoginScreenDigest(LOGIN, "", 1, List.of(new LoginScreenDigest.Text(0, "주문 내역")), List.of(), List.of());
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(page));
        UUID notLogin = UUID.randomUUID();
        judge.answer.set("{\"login\": false, \"done\": true}");
        logins.view(browser(OWNER), notLogin, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        LoginCardState shown = logins.view(browser(OWNER), notLogin, STUCK, ORIGIN);

        UUID failed = UUID.randomUUID();
        judge.answer.set(null);
        logins.view(browser(OWNER), failed, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        LoginCardState unknown = logins.view(browser(OWNER), failed, STUCK, ORIGIN);

        assertThat(shown.step()).isEqualTo(LoginStep.NOT_LOGIN);
        assertThat(shown.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(unknown.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(unknown.screen()).isEqualTo(LoginCardState.PRIMARY);
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("판단이 칸과 간편 로그인 단추를 고르면 칸과 제공자 이름표의 선택지를 함께 보인다")
    void judgedCredentialsShowFieldsAndProviders() {
        LoginScreenDigest page = new LoginScreenDigest(LOGIN, "", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "button", "submit", "", "로그인"), new LoginScreenDigest.Element(4, "a", "", "", "kakao_login.png")),
            List.of());
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(page));
        judge.answer.set("""
            {"login": true, "stage": "credentials", "username": 1, "passwordField": 2, "submit": 3, "providers": [{"n": 4, "site": "kakao.com"}]}""");
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);

        LoginCardState state = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.providers()).extracting(LoginCardState.Choice::name, LoginCardState.Choice::label).containsExactly(tuple("카카오", "kakao_login.png"));
        assertThat(state.screen()).isEqualTo(LoginCardState.SECONDARY);
    }


    @Test
    @DisplayName("판정 식이 끝을 보지 않아도 판단이 끝이라고 보면 끝이고 받은 값을 저장한다")
    void judgedDoneWithoutFormDoneIsDone() {
        UUID key = settledEntry();
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(approvalDigest(5)));
        judge.answer.set("{\"login\": true, \"stage\": \"done\"}");
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);

        LoginCardState state = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        verify(saved).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("다른 요청이 잠금을 쥔 동안 보안문자처럼 사람이 넣을 단계의 카드를 읽으면 BUSY 대신, 돌려준 카드가 없거나 제출을 처리하는 중이면 판단 중을, 아니면 마지막 카드를 돌려준다")
    void lockedReadOfInputStepReturnsLastCard() throws Exception {
        UUID key = settledEntry();
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.step = LoginStep.CAPTCHA;
        entry.viewed = null;
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> request = pool.submit(() -> {
                entry.lock.lock();
                try {
                    held.countDown();
                    release.await(5, TimeUnit.SECONDS);
                } finally {
                    entry.lock.unlock();
                }
                return null;
            });
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).as("다시 로그인이 넘긴 기록의 카드를 만드는 사이의 첫 읽기다").isEqualTo(LoginStep.JUDGING);
            LoginCardState captcha = new LoginCardState(entry.site, "네이버", LoginStep.CAPTCHA, List.of("captcha"), null, null);
            entry.viewed = captcha;
            assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN)).as("칸 없이 다시 그리지 않고 마지막 카드를 그대로 돌려준다").isSameAs(captcha);
            entry.submitting = true;
            assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).as("제출을 처리하는 동안은 마지막 칸 카드보다 판단 중을 먼저 보여 같은 값을 다시 넣게 하지 않는다")
                .isEqualTo(LoginStep.JUDGING);
            entry.submitting = false;

            release.countDown();
            request.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("점검이 오래된 수명을 읽어도 요청이 잠금을 쥐고 수명을 다시 시작하면 그 기록을 닫지 않는다")
    void expireRechecksUnderLock() throws Exception {
        UUID key = settledEntry();
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        now = now.plus(BrowserLogins.LIFETIME).plusSeconds(1);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> request = pool.submit(() -> {
                entry.lock.lock();
                try {
                    held.countDown();
                    release.await(5, TimeUnit.SECONDS);
                    entry.retainedAt = now;
                } finally {
                    entry.lock.unlock();
                }
                return null;
            });
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
            logins.expire();
            release.countDown();
            request.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        logins.expire();

        assertThat(released).hasValue(0);
        assertThat(logins.entry(browser(OWNER), key)).isPresent();
    }


    @Test
    @DisplayName("카드로 받은 값은 받은 지 10분에 지우고, 로그인 탭은 사람의 마지막 요청부터 10분까지 닫지 않는다")
    void valuesAndTabHaveSeparateLifetimes() {
        UUID key = UUID.randomUUID();
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any()))
            .thenReturn(submittedJudged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS)))
            .thenReturn(submittedJudged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 3), submitted(LoginStep.CODE)));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET)));
        now = now.plusSeconds(6 * 60);
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("code", "123456")));

        now = now.plusSeconds(4 * 60 + 1);
        logins.expire();
        assertThat(released).as("마지막 요청부터 10분 전이라 탭을 닫지 않는다").hasValue(0);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 4), submitted(LoginStep.CODE)));
        LoginCardState done = logins.view(browser(OWNER), key, STUCK);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.notice()).as("받은 값이 지워져 저장하지 않는다").isEqualTo("save_skipped");
        assertThat(savedValues).isEmpty();

        UUID idle = settledEntry();
        now = now.plus(BrowserLogins.LIFETIME).plusSeconds(1);
        logins.expire();
        assertThat(logins.view(browser(OWNER), idle, STUCK).tab()).as("마지막 요청부터 10분이 지나 기록이 닫혔다").isEqualTo(STUCK);
    }


    @Test
    @DisplayName("카드로 낸 값이 틀려 원격 화면에서 직접 로그인한 뒤 「다 했어요」 의 판단이 두 번 실패하고 카드 읽기가 끝을 봐도, 틀린 카드 값이 아니라 원격 화면에서 받은 값을 저장한다")
    void viewSavesCapturedValuesAfterFailedDone() {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        LoginValues wrong = values("username", USER, "password", "wrong-pass");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(wrong), any()))
            .thenReturn(new Judged(LoginStep.HUMAN, form("https://nid.naver.com/approve", 2), submitted(LoginStep.CREDENTIALS), true, "login-field"));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"화면에서 확인해 주세요\"}");
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, wrong, 41L));
        logins.screen(browser(OWNER), key, STUCK, 41L);
        onSubmit.get().accept(onLoginPage(key, values("username", USER, "password", SECRET).fromPasswordField("login-field")));
        LoginScreenDigest home = new LoginScreenDigest("https://www.naver.com/", "네이버", 10, List.of(),
            List.of(new LoginScreenDigest.Element(1, "a", "", "", "메일")), List.of());
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(home));
        judge.answer.set("판단 실패");
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> logins.done(browser(OWNER), key)).isInstanceOf(ApiException.class);
        }
        assertThat(savedValues).as("끝을 보기 전에는 저장하지 않는다").isEmpty();

        judge.answer.set("{\"login\": false, \"done\": true}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(new LoginScreenDigest(home.url(), home.title(), 11, List.of(),
            List.of(new LoginScreenDigest.Element(1, "a", "", "", "내 정보")), List.of())));
        LoginCardState card = logins.view(browser(OWNER), key, STUCK, 41L);
        for (int i = 0; i < 5 && card.step() != LoginStep.DONE; i++) {
            // 카드 읽기는 화면이 1초 그대로일 때 판단한다
            now = now.plusSeconds(1);
            card = logins.view(browser(OWNER), key, STUCK, 41L);
        }

        assertThat(card.step()).as(card.toString()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    /** 카드로 값을 내 {@code step} 단계가 된 뒤, 제출을 감지하지 못하는 방법으로 로그인하려고 원격 화면을 연다. */
    private UUID screenWithoutCapture(LoginStep step, String answer, String... kinds) {
        return screenAfterCard(null, step, answer, kinds);
    }


    /** 브라우저 서비스가 카드의 비밀번호 칸을 {@code field} 로 알린 제출 뒤에 원격 화면을 연 카드다. */
    private UUID screenAfterCard(String field, LoginStep step, String answer, String... kinds) {
        UUID key = UUID.randomUUID();
        LoginValues first = values("username", USER, "password", "card-pass");
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(saved.available()).thenReturn(true);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(first), any()))
            .thenReturn(new Judged(step, form("https://nid.naver.com/after", 2, kinds), submitted(LoginStep.CREDENTIALS), true, field));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));
        judge.answer.set(answer);
        List<LoginScreenDigest.Element> fields = step == LoginStep.CREDENTIALS
            ? List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"))
            : List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호"));
        when(elements.digest(eq(browser(OWNER)), anyString()))
            .thenReturn(Optional.of(new LoginScreenDigest("https://nid.naver.com/after", "로그인", 5, List.of(), fields, List.of())));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, first, ORIGIN));
        // 처음 본 화면은 1초 그대로인 뒤에 판단하므로 두 번 읽는다
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).as("화면을 열기 전에 보던 카드")
            .isEqualTo(step == LoginStep.CREDENTIALS ? LoginStep.WRONG : step);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        return key;
    }


    /** 원격 화면에서 아이디 없이 비밀번호 칸 하나만 제출했다. */
    private void typedOnScreen(UUID key, String password, String field) {
        logins.entry(browser(OWNER), key).orElseThrow().capture(values("password", password).fromPasswordField(field).fromPasswordScreen(screenOf(field)), now, "naver.com", "nid.naver.com");
    }


    private static final String SECOND_PASSWORD = "{\"login\": true, \"stage\": \"%s\", \"passwordField\": 1, \"secondPasswordScreen\": true}";


    @ParameterizedTest
    @CsvSource({"human, pin-field", "credentials, pin-field", "wrong, pin-field", "human, "})
    @DisplayName("카드로 아이디와 비밀번호를 낸 뒤 2차 비밀번호를 원격 화면에서 내고 끝나면, 칸을 알든 모르든 카드로 낸 값을 그대로 저장한다")
    void secondPasswordOnScreenKeepsCardValues(String stage, String field) {
        UUID key = screenAfterCard("login-field", LoginStep.HUMAN, SECOND_PASSWORD.formatted(stage));

        typedOnScreen(key, "482913", field);

        assertThat(readUntilDone(key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/card-pass");
    }


    /** 카드로 아이디만 낸 뒤 다음 화면을 {@code answer} 로 판단한 카드에서 원격 화면을 연다. 그 사이트에는 전에 저장한 값이 있다. */
    private UUID screenAfterUsername(String answer) {
        savedValues.add(USER + "/" + SECRET);
        UUID key = UUID.randomUUID();
        LoginValues username = values("username", USER);
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenReturn(() -> {
        });
        when(saved.available()).thenReturn(true);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(username), any()))
            .thenReturn(submittedJudged(LoginStep.UNKNOWN, form("https://nid.naver.com/next", 2), submitted(LoginStep.USERNAME)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, form("https://nid.naver.com/next", 2), submitted(LoginStep.USERNAME)));
        judge.answer.set(answer);
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(new LoginScreenDigest("https://nid.naver.com/next", "확인", 5,
            List.of(), List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of())));
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, username, ORIGIN));
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        return key;
    }


    private static final String PASSWORD_ONLY = "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}";


    @ParameterizedTest
    @CsvSource({"pin-field, 1", "pin-field, 2", ", 1", ", 2"})
    @DisplayName("카드로 아이디만 낸 뒤 2차 비밀번호 화면에서 PIN 을 한 번이든 틀려서 두 번이든 내고 끝나면, 저장하지도 다시 묻지도 않고 전에 저장한 값을 그대로 둔다")
    void secondPasswordAfterUsernameIsNeverSaved(String field, int times) {
        UUID key = screenAfterUsername(SECOND_PASSWORD.formatted("human"));

        for (int i = 0; i < times; i++) {
            typedOnScreen(key, "482913", field);
        }

        LoginCardState card = readUntilDone(key);
        assertThat(card.step()).isEqualTo(LoginStep.DONE);
        assertThat(card.notice()).isNull();
        assertSaved("2차 비밀번호를 저장했다");
    }


    @Test
    @DisplayName("보안 키패드라 읽지 못한 로그인 비밀번호 칸을 지난 뒤 받은 2차 비밀번호는 판단이 그 화면을 보지 못했어도 저장하지 않는다")
    void secondPasswordAfterUnreadFieldIsNeverSaved() {
        UUID key = screenAfterUsername(PASSWORD_ONLY);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        JsonNode unread = JsonMapper.builder().build().valueToTree(Map.of("type", "unread", "host", tab.loginHost()));

        LoginSubmitWatch.submitted(unread, tab.loginHost(), values -> entry.capture(values, now, "naver.com", "nid.naver.com"));
        typedOnScreen(key, "482913", "pin-field");

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertSaved("2차 비밀번호를 저장했다");
    }


    @ParameterizedTest
    @CsvSource({"false, saved", "true, reenter"})
    @DisplayName("보안 키패드를 비워 둔 채 아이디 로그인으로 옮겨 가면 서비스가 아무 사건도 보내지 않아 다시 묻지 않고 저장하고, 키패드를 채워 낸 사건이 왔으면 다시 묻는다")
    void loginAfterEmptyKeypadIsSaved(boolean keypadFilled, String notice) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        if (keypadFilled) {
            screen.accept(JsonMapper.builder().build().valueToTree(Map.of("type", "unread", "host", tab.loginHost())));
        }
        loginPageJudged(key);

        screen.accept(submittedEvent(USER, SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo(notice);
        assertThat(savedValues.size()).as("저장한 값의 수가 다르다").isEqualTo(keypadFilled ? 0 : 1);
    }


    /** 원격 화면에서 글자 칸 하나와 비밀번호 칸 하나를 함께 제출했다. 글자 칸의 값은 아이디로 온다. */
    private void typedBothOnScreen(UUID key, String username, String password, String field) {
        logins.entry(browser(OWNER), key).orElseThrow()
            .capture(values("username", username, "password", password).fromPasswordField(field).fromPasswordScreen(screenOf(field)), now, "naver.com", "nid.naver.com");
    }


    @ParameterizedTest
    @CsvSource({"login-field, account-field", "login-field, ", ", account-field"})
    @DisplayName("카드로 아이디와 비밀번호를 낸 뒤 2차 비밀번호 화면에서 생년월일과 계좌 비밀번호를 함께 내도 카드로 낸 값을 저장한다")
    void birthDateWithSecondPasswordKeepsCardValues(String cardField, String field) {
        UUID key = screenAfterCard(cardField, LoginStep.HUMAN, SECOND_PASSWORD.formatted("human"));

        typedBothOnScreen(key, "900101", "4829", field);
        typedBothOnScreen(key, "900101", "4830", field);

        assertThat(readUntilDone(key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/card-pass");
    }


    @ParameterizedTest
    @CsvSource({"true", "false"})
    @DisplayName("카드로 아이디만 낸 뒤 2차 비밀번호 화면이나 보안 키패드 다음 화면에서 계좌번호와 계좌 비밀번호를 함께 내면 저장하지 않고, 판단하지 못한 키패드 다음 화면일 때만 다시 묻는다")
    void accountNumberWithSecondPasswordIsNeverSaved(boolean keypad) {
        UUID key = screenAfterUsername(keypad ? PASSWORD_ONLY : SECOND_PASSWORD.formatted("human"));
        if (keypad) {
            logins.entry(browser(OWNER), key).orElseThrow().capture(LoginValues.unread(), now, "naver.com", "nid.naver.com");
        }

        typedBothOnScreen(key, "sample-account", "4829", "account-field");

        assertThat(readUntilDone(key).notice()).isEqualTo(keypad ? "reenter" : null);
        assertSaved("계좌 비밀번호를 저장했다");
    }


    @ParameterizedTest
    @CsvSource({"login-field, account-field", "login-field, ", ", account-field", ", "})
    @DisplayName("원격 화면에서 로그인한 뒤 판단 없이 다른 칸이거나 모르는 칸에서 비밀번호를 또 내면, 어느 것이 로그인 값인지 몰라 모두 버리고 다시 묻는다")
    void unjudgedOtherPairAsksAgain(String loginField, String field) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);

        screen.accept(submittedEvent(USER, SECRET, loginField, null));
        screen.accept(submittedEvent("900101", "4829", field, null));
        screen.accept(submittedEvent("900101", "4830", field, null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"true", "false"})
    @DisplayName("칸에 이름이 없는 사이트가 누르기와 제출로 같은 값을 두 번 보내면 한 번 낸 것으로 보고 저장한다")
    void sameValuesTwiceAreOneSubmission(boolean named) {
        UUID key = named ? UUID.randomUUID() : screenAfterUsername(PASSWORD_ONLY);
        savedValues.clear();
        when(saved.available()).thenReturn(true);
        if (named) {
            screenWatch(key);
        }
        loginPageJudged(key);

        for (int i = 0; i < 2; i++) {
            if (named) {
                typedBothOnScreen(key, USER, SECRET, null);
            } else {
                typedOnScreen(key, SECRET, null);
            }
        }

        assertThat((named ? logins.done(browser(OWNER), key) : readUntilDone(key)).notice()).isEqualTo("saved");
        assertSaved("같은 제출을 두 번 낸 것으로 세었다");
    }


    @Test
    @DisplayName("원격 화면의 같은 칸에 아이디를 고쳐 다시 내면 새 아이디와 비밀번호를 저장한다")
    void otherUsernameInSameFieldReplacesBoth() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);

        screen.accept(submittedEvent("typo", "wrong", "login-field", null));
        screen.accept(submittedEvent(USER, SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("고친 아이디와 비밀번호를 저장하지 않았다");
    }


    @Test
    @DisplayName("QR 이나 앱으로 들어간 뒤 PIN 만 내면 아이디를 몰라 저장하지 않고 다시 묻는다")
    void pinWithoutUsernameIsNotSaved() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);

        screenWatch(key).accept(submittedEvent("", "482913", "pin-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("원격 화면에서 QR 로 들어온 뒤 판단하지 못한 화면에 생년월일과 계좌 비밀번호를 내면, 앞서 로그인 화면을 판단했더라도 저장하지 않고 다시 물으며 전에 저장한 값은 그대로다")
    void unjudgedPairAfterQrIsNotSaved(boolean loginJudged) {
        savedValues.add(USER + "/" + SECRET);
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        if (loginJudged) {
            loginPageJudged(key);
        }

        screen.accept(submittedEvent("900101", "4829", "account-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertSaved("판단하지 못한 화면의 비밀번호로 저장한 값을 덮었다");
    }


    @Test
    @DisplayName("카드로 아이디만 낸 뒤 판단하지 못한 화면에 PIN 만 내면 저장하지 않고 다시 묻는다")
    void unjudgedPinAfterUsernameIsNotSaved() {
        UUID key = screenAfterUsername("판단 실패");

        typedOnScreen(key, "482913", "pin-field");

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertSaved("판단하지 못한 화면의 PIN 을 저장했다");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("카드로 낸 것과 같은 비밀번호를 판단하지 못한 원격 화면에 다시 내면 저장한다")
    void cardPasswordAgainOnUnjudgedScreenIsSaved(boolean named) {
        UUID key = screenAfterCard("card-field", LoginStep.HUMAN, WAITING);

        if (named) {
            typedBothOnScreen(key, USER, "card-pass", "other-field");
        } else {
            typedOnScreen(key, "card-pass", "other-field");
        }

        assertThat(readUntilDone(key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/card-pass");
    }


    @Test
    @DisplayName("주소와 칸 이름이 로그인 화면과 같고 이름표만 계좌 비밀번호인 화면에 QR 로 들어와 낸 값은 저장하지 않고 다시 묻는다")
    void samePageWithOtherLabelIsNotSaved() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        screenWatch(key);
        loginPageJudged(key);

        logins.entry(browser(OWNER), key).orElseThrow().capture(values("username", "900101", "password", "4829").fromPasswordField("login-field")
            .fromPasswordScreen(passwordPage("계좌 비밀번호", "login-field").passwordScreen(1).orElseThrow()), now, "naver.com", "nid.naver.com");

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("한 번 2차 비밀번호 화면으로 판단한 화면은, 그 앞이나 뒤에 로그인 비밀번호 화면이라고 답했더라도 거기서 낸 값을 저장하지 않고 다시 묻는다")
    void screenOnceJudgedSecondIsNeverTrusted(boolean loginFirst) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        if (loginFirst) {
            loginPageJudged(key);
        }
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judgedPassword(secondPassword(), LOGIN_PAGE, now);
        entry.judgedPassword(loginPassword(), loginFirst ? PIN_PAGE : LOGIN_PAGE, now);

        screen.accept(submittedEvent("900101", "4829", "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("판단하지 않은 로그인 화면을 원격 화면으로 열면 뒤에서 한 번만 판단하고, 거기서 처음 로그인한 값을 다시 묻지 않고 저장한다")
    void openedLoginPageIsJudgedOnce() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        LoginScreenDigest landed = elements.digest(browser(OWNER), "LOGIN1").orElseThrow();
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(LOGIN_PAGE));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}");
        Consumer<JsonNode> screen = screenWatch(key);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(judge.runs).as("화면을 두 번 열어도 판단은 한 번이다").hasSize(1);

        screen.accept(submittedEvent(USER, SECRET, "login-field", null));
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(landed));
        judge.answer.set("{\"login\": false, \"done\": true}");

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("화면을 열 때의 판단을 쓰지 않았다");
    }


    @Test
    @DisplayName("원격 화면을 열 때 다른 판단이 돌고 있으면 화면 요약도 읽지 않고, 그 판단이 끝난 뒤 다시 열면 한 번 판단한다")
    void openedPageIsNotJudgedWhileJudging() {
        UUID key = UUID.randomUUID();
        screenWatch(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judges.begin("running", now, false);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(LOGIN_PAGE));
        clearInvocations(elements);

        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        verify(elements, never()).digest(any(), anyString());
        assertThat(judge.runs).isEmpty();

        entry.judges.end("running", new JudgeSlot.Result(null, LOGIN_PAGE, now));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(judge.runs).hasSize(1);
    }


    @Test
    @DisplayName("확인 창이 떠 있을 때 원격 화면을 처음 열면 화면 요약을 읽지 않고, 사람이 창을 닫은 것이 서버에 오지 않아도 다시 열면 한 번 판단한다")
    void openedPageIsJudgedAfterDialogClosedOnScreen() {
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        LoginSubmitWatch.dialog(JsonMapper.builder().build().valueToTree(Map.of("type", "choice", "message", "정말 나갈까요?")), entry, open -> {
        });
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(LOGIN_PAGE));
        clearInvocations(elements);

        screenWatch(key);
        verify(elements, never()).digest(any(), anyString());
        assertThat(judge.runs).isEmpty();

        // 화면을 열면서 확인 창 받기를 멈췄다. 사람이 창을 닫아도 dialog_closed 가 오지 않는다
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(judge.runs).hasSize(1);
    }


    @Test
    @DisplayName("로그인 비밀번호 화면이라는 판단이 값을 낸 뒤에 늦게 와도 기다렸다가 저장한다")
    void lateLoginJudgmentIsAwaited() throws InterruptedException {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judges.begin("late", now, false);
        screen.accept(submittedEvent(USER, SECRET, "login-field", null));
        Thread late = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            loginPageJudged(key);
            entry.judges.end("late", new JudgeSlot.Result(loginPassword(), LOGIN_PAGE, now));
        });

        entry.settleCaptured();
        assertThat(entry.judges.running()).as("도는 판단이 끝나기 전에 돌아왔다").isFalse();
        assertThat(entry.captured.get()).as("늦게 온 판단을 기다리지 않고 값을 버렸다").isNotNull();
        late.join();

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("늦게 온 판단으로 확인한 값을 저장하지 않았다");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("값을 낸 뒤에 늦게 온 판단이 다른 화면의 것이거나 2차 비밀번호 화면이라는 답이면 저장하지 않고 다시 묻는다")
    void lateJudgmentOfOtherOrSecondScreenIsNotSaved(boolean second) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();

        screen.accept(submittedEvent("900101", "4829", "pin-field", null));
        screen.accept(submittedEvent("900101", "4829", "pin-field", null));
        entry.judgedPassword(second ? secondPassword() : loginPassword(), second ? PIN_PAGE : LOGIN_PAGE, now.minusSeconds(1));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("판단하지 못한 화면에서 받은 값은 카드를 닫거나 다시 요청할 때도 확인 안 됨으로 저장하지 않는다")
    void unjudgedValueIsNotKeptForRetry() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        screenWatch(key).accept(submittedEvent("900101", "4829", "pin-field", null));

        logins.entry(browser(OWNER), key).orElseThrow().keepForRetry();
        logins.end(key, false);

        assertThat(savedValues).isEmpty();
    }


    private static final String WAITING = "{\"login\": true, \"stage\": \"approval\", \"message\": \"휴대폰에서 확인해 주세요\"}";


    @ParameterizedTest
    @CsvSource({"login-field, account-field", "login-field, ", ", account-field", ", "})
    @DisplayName("카드로 로그인하고 승인을 마친 뒤 판단 없이 생년월일과 계좌 비밀번호를 내면 카드로 낸 값까지 버리고 다시 묻는다")
    void unjudgedPairAfterApprovalAsksAgain(String cardField, String field) {
        UUID key = screenAfterCard(cardField, LoginStep.HUMAN, WAITING);

        typedBothOnScreen(key, "900101", "4829", field);
        typedBothOnScreen(key, "900101", "4830", field);

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"900101, account-field", "900101, ", ", pin-field"})
    @DisplayName("서버가 저장한 값을 넣고 사이트가 받아들여 승인을 물은 뒤 원격 화면을 열었으면, 거기서 낸 비밀번호로 저장한 값을 덮지도 다시 묻지도 않는다")
    void valuesAfterAcceptedSavedFillKeepStoredValues(String username, String field) {
        UUID key = savedFilled(JudgeStage.APPROVAL);

        screenWatch(key).accept(submittedEvent(username == null ? "" : username, "4829", field, null));

        LoginCardState done = logins.done(browser(OWNER), key);
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.notice()).isNotEqualTo("reenter").isNotEqualTo("saved");
        assertThat(savedValues).as("저장한 값을 덮었다").isEmpty();
        verify(saved).recordValuesUsed(OWNER, "naver.com");
    }


    @ParameterizedTest
    @CsvSource({", 900101, account-field", ", 900101, ", ", , pin-field", "HUMAN, 900101, account-field"})
    @DisplayName("서버가 저장한 값을 넣은 뒤 판단이 없거나 퍼즐 화면이라고만 답했으면, 원격 화면에서 다른 아이디와 함께 내거나 아이디 없이 낸 비밀번호를 저장하지 않고 다시 묻는다")
    void unjudgedPairAfterSavedFillKeepsStoredValues(JudgeStage stage, String username, String field) {
        UUID key = savedFilled(stage);

        screenWatch(key).accept(submittedEvent(username == null ? "" : username, "4829", field, null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).as("저장한 값을 덮었다").isEmpty();
        verify(saved, never()).recordValuesUsed(anyLong(), anyString());
    }


    @Test
    @DisplayName("저장한 값을 받아들였는지 모르는 채 원격 화면을 열었으면, 그 뒤 승인 화면이라는 판단이 와도 넣은 저장값을 확인된 값으로 바꾸지 않고 다시 묻는다")
    void stageAfterScreenDoesNotConfirmSavedFill() {
        UUID key = savedFilled(null);
        Consumer<JsonNode> screen = screenWatch(key);
        logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(judged(JudgeStage.APPROVAL), LOGIN_PAGE, now);

        screen.accept(submittedEvent("900101", "4829", "account-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
        verify(saved, never()).recordValuesUsed(anyLong(), anyString());
    }


    @Test
    @DisplayName("원격 화면을 한 번 연 뒤라도 서버가 저장한 값을 새로 넣고 사이트가 승인을 물었으면, 다시 묻지 않고 넣은 저장값을 확인된 값으로 기록한다")
    void savedFillAfterScreenIsConfirmed() {
        UUID key = savedFilled(null);
        screenWatch(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.savedFilledOn("naver.com");
        entry.judgedPassword(judged(JudgeStage.APPROVAL), LOGIN_PAGE, now);

        assertThat(logins.done(browser(OWNER), key).notice()).isNotEqualTo("reenter");
        assertThat(savedValues).isEmpty();
        verify(saved).recordValuesUsed(OWNER, "naver.com");
    }


    /** 서버가 저장한 값을 넣은 카드다. {@code stage} 는 원격 화면을 열기 전 판단이고, 없으면 판단하지 못했다. */
    private UUID savedFilled(JudgeStage stage) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.savedUsername = USER.getBytes(StandardCharsets.UTF_8);
        entry.savedFilledOn("naver.com");
        if (stage != null) {
            entry.judgedPassword(judged(stage), LOGIN_PAGE, now);
        }
        return key;
    }


    @ParameterizedTest
    @CsvSource({"APPROVAL, true", "ACCOUNT, false"})
    @DisplayName("서버가 저장한 값을 넣은 뒤 계정 고르기 화면만 보고 원격 화면으로 로그인을 마치면 저장한 값을 확인된 값으로 적지 않고, 승인 화면을 보았으면 적는다")
    void savedValuesAreConfirmedOnlyByAcceptedStage(JudgeStage stage, boolean confirmed) {
        LoginEntry entry = logins.entry(browser(OWNER), savedFilled(stage)).orElseThrow();
        entry.screenOpened();
        entry.dropDoubted();

        logins.finish(entry);

        verify(saved, times(confirmed ? 1 : 0)).recordValuesUsed(OWNER, "naver.com");
    }


    @ParameterizedTest
    @ValueSource(strings = {"screen", "card"})
    @DisplayName("원격 화면이나 카드로 로그인 비밀번호를 낸 뒤 PIN 칸에 같은 비밀번호를 잘못 넣고 이어서 맞는 PIN 을 내면, PIN 을 저장하지 않고 다시 묻는다")
    void pinAfterLoginPasswordInPinFieldAsksAgain(String way) {
        UUID key;
        if ("card".equals(way)) {
            key = screenAfterCard("login-field", LoginStep.HUMAN, "{\"login\": true, \"stage\": \"human\"}");
            typedOnScreen(key, "card-pass", "pin-field");
        } else {
            key = UUID.randomUUID();
            when(saved.available()).thenReturn(true);
            screenWatch(key);
            loginPageJudged(key);
            typedBothOnScreen(key, USER, SECRET, "login-field");
            typedOnScreen(key, SECRET, "pin-field");
        }

        typedOnScreen(key, "482913", "pin-field");

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).as("PIN 을 저장했다").isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"true, true", "false, false"})
    @DisplayName("저장값을 넣고 사이트가 받아들였는지 모를 때 원격 화면에서 낸 새 비밀번호는, 넣었던 저장값과 같은 아이디로 냈으면 저장하고 아이디 없이 냈으면 다시 묻는다. 저장값은 확인된 값으로 바꾸지 않는다")
    void valuesAfterUnknownSavedFill(boolean named, boolean taken) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.savedUsername = USER.getBytes(StandardCharsets.UTF_8);
        entry.savedFilledOn("naver.com");

        screen.accept(submittedEvent(named ? USER : "", SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo(taken ? "saved" : "reenter");
        assertThat(savedValues).isEqualTo(taken ? List.of(USER + "/" + SECRET) : List.of());
        verify(saved, never()).recordValuesUsed(anyLong(), anyString());
    }


    @ParameterizedTest
    @EnumSource(value = JudgeStage.class, names = {"WRONG", "REJECTED"})
    @DisplayName("서버가 넣은 저장값을 사이트가 거절했으면 그 뒤 원격 화면에서 낸 값을 새로 저장한다")
    void valuesAfterRejectedSavedFillAreSaved(JudgeStage stage) {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        loginPageJudged(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.savedValuesSite = "naver.com";
        entry.judgedPassword(judged(stage), LOGIN_PAGE, now);

        screen.accept(submittedEvent(USER, SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("거절된 저장값 뒤에 낸 값을 저장하지 않았다");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("아이디 화면과 비밀번호 화면이 나뉜 사이트는, 원격 화면에서 낸 비밀번호를 비밀번호 화면의 판단이 돌았으면 저장하고 아직 안 돌았으면 다시 묻는다")
    void passwordScreenAfterUsernameScreenIsSavedWhenJudged(boolean judged) {
        UUID key = screenAfterUsername("{\"login\": true, \"stage\": \"username\", \"username\": 1}");
        savedValues.clear();
        if (judged) {
            loginPageJudged(key);
        }

        typedOnScreen(key, SECRET, "login-field");

        assertThat(readUntilDone(key).notice()).isEqualTo(judged ? "saved" : "reenter");
        assertThat(savedValues).isEqualTo(judged ? List.of(USER + "/" + SECRET) : List.of());
    }


    private static LoginJudgment judged(JudgeStage stage) {
        LoginJudgment judgment = mock(LoginJudgment.class);
        when(judgment.login()).thenReturn(true);
        when(judgment.stage()).thenReturn(stage);
        return judgment;
    }


    private static LoginJudgment loginPassword() {
        LoginJudgment password = mock(LoginJudgment.class);
        when(password.login()).thenReturn(true);
        when(password.password()).thenReturn(1);
        when(password.stage()).thenReturn(JudgeStage.CREDENTIALS);
        return password;
    }


    @Test
    @DisplayName("카드가 화면을 인증서 암호 화면으로 판단한 뒤 원격 화면에서 아이디 로그인으로 바꿔 로그인하면 저장할 값을 다시 묻는다")
    void usernameLoginAfterCertificateScreenAsksAgain() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(secondPassword(), PIN_PAGE, now);

        screen.accept(submittedEvent(USER, SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("인증서 암호 화면으로 판단한 뒤 아이디 화면이라는 판단이 오면, 원격 화면에서 낸 아이디와 비밀번호를 저장한다")
    void usernameScreenEndsSecondPasswordScreen() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        Consumer<JsonNode> screen = screenWatch(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judgedPassword(secondPassword(), PIN_PAGE, now);
        LoginJudgment username = judged(JudgeStage.CREDENTIALS);
        when(username.username()).thenReturn(2);
        when(username.password()).thenReturn(1);
        entry.judgedPassword(username, LOGIN_PAGE, now);

        screen.accept(submittedEvent(USER, SECRET, "login-field", null));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("saved");
        assertSaved("아이디 화면으로 돌아온 뒤 낸 값을 저장하지 않았다");
    }


    @Test
    @DisplayName("카드로 아이디만 낸 뒤 판단보다 먼저 틀린 PIN 을 내고, 2차 비밀번호라고 답한 화면의 같은 칸에 다시 내면 앞의 PIN 도 버리고 저장하지도 다시 묻지도 않는다")
    void wrongPinBeforeJudgmentIsDropped() {
        UUID key = screenAfterUsername("{\"login\": true, \"stage\": \"username\", \"username\": 1}");
        typedOnScreen(key, "111111", "pin-field");
        now = now.plusSeconds(1);
        logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(secondPassword(), PIN_PAGE, now);

        typedOnScreen(key, "482913", "pin-field");

        assertThat(readUntilDone(key).notice()).isNull();
        assertSaved("판단보다 먼저 낸 PIN 을 저장했다");
    }


    @ParameterizedTest
    @CsvSource({"false, pin-field, true", "false, , false", "true, pin-field, true", "true, , false"})
    @DisplayName("원격 화면에서 로그인 비밀번호를 받은 뒤 2차 비밀번호 화면에서 PIN 이나 같은 로그인 비밀번호를 내면, 다른 칸이면 앞 비밀번호를 저장하고 칸을 모르면 버리고 다시 묻는다")
    void secondPasswordFieldAfterScreenPassword(boolean samePassword, String field, boolean kept) {
        UUID key = screenAfterUsername(PASSWORD_ONLY);
        loginPageJudged(key);
        savedValues.clear();
        typedOnScreen(key, SECRET, "login-field");
        logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(secondPassword(), PIN_PAGE, now);

        typedOnScreen(key, samePassword ? SECRET : "482913", field);

        assertThat(readUntilDone(key).notice()).isEqualTo(kept ? "saved" : "reenter");
        assertThat(savedValues).isEqualTo(kept ? List.of(USER + "/" + SECRET) : List.of());
    }


    private static LoginJudgment secondPassword() {
        LoginJudgment second = mock(LoginJudgment.class);
        LoginJudgment.Flow flow = mock(LoginJudgment.Flow.class);
        when(second.flow()).thenReturn(flow);
        // 실제 답 읽기도 2차 비밀번호면 비밀번호 칸을 비운다
        when(second.password()).thenReturn(null);
        when(flow.secondPassword()).thenReturn(true);
        return second;
    }


    @Test
    @DisplayName("카드가 작업 탭을 2차 비밀번호 화면으로 판단한 뒤 화면 열기가 새 탭을 열어도, 그 화면에서 낸 생년월일과 계좌 비밀번호를 저장하지 않는다")
    void secondPasswordJudgedBeforeNewTabIsKept() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"passwordField\": 1, \"secondPasswordScreen\": true}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(new LoginScreenDigest("https://nid.naver.com/second", "확인", 5,
            List.of(), List.of(new LoginScreenDigest.Element(1, "input", "password", "", "계좌 비밀번호")), List.of())));
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().tab).as("아직 새 로그인 탭이 없다").isNull();
        Consumer<JsonNode> screen = screenWatch(key);

        screen.accept(submittedEvent("900101", "4829", "account-field", null));

        assertThat(readUntilDone(key).notice()).isNotEqualTo("saved");
        assertThat(savedValues).as("계좌 비밀번호를 저장했다").isEmpty();
    }


    @Test
    @DisplayName("원격 화면에서 아이디와 비밀번호, 다른 칸의 PIN 을 차례로 낸 뒤 보안 키패드 칸을 지나도 저장할 값을 다시 묻는다")
    void keypadAfterUnknownPasswordStillAsksAgain() {
        UUID key = UUID.randomUUID();
        when(saved.available()).thenReturn(true);
        screenWatch(key);
        loginPageJudged(key);
        typedBothOnScreen(key, USER, SECRET, "login-field");
        typedOnScreen(key, "482913", "pin-field");

        logins.entry(browser(OWNER), key).orElseThrow().capture(LoginValues.unread(), now, "naver.com", "nid.naver.com");

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    @DisplayName("카드로 아이디를 내고 2차 비밀번호 화면으로 판단한 뒤나 판단하는 동안 원격 화면에서 같은 아이디와 비밀번호를 함께 내면, 이어서 PIN 을 내도 저장할 값을 다시 묻는다")
    void sameUsernameOnSecondPasswordScreenAsksAgain(boolean whileJudging, boolean pinNext) {
        UUID key = screenAfterUsername(whileJudging ? PASSWORD_ONLY : SECOND_PASSWORD.formatted("human"));
        savedValues.clear();
        if (whileJudging) {
            loginPageJudged(key);
        }
        Instant asked = now;
        now = now.plusSeconds(1);

        typedBothOnScreen(key, USER, SECRET, "login-field");
        if (whileJudging) {
            logins.entry(browser(OWNER), key).orElseThrow().judgedPassword(secondPassword(), PIN_PAGE, asked);
        }
        if (pinNext) {
            typedOnScreen(key, "482913", "pin-field");
        }

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("보안 키패드 칸을 지난 뒤 값을 읽은 비밀번호는 로그인 비밀번호인지 몰라 저장하지 않고 다시 묻는다")
    void typedAfterKeypadAsksAgain() {
        UUID key = screenAfterUsername(PASSWORD_ONLY);
        loginPageJudged(key);
        savedValues.clear();

        logins.entry(browser(OWNER), key).orElseThrow().capture(LoginValues.unread(), now, "naver.com", "nid.naver.com");
        typedOnScreen(key, SECRET, "login-field");

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("로그인 비밀번호 화면이라던 판단이 2차 비밀번호 화면이라고 바뀌면, 다시 판단하는 동안 그 화면에서 받은 PIN 도 저장 후보에서 뺀다")
    void secondPasswordTypedBeforeJudgmentIsDropped() {
        UUID key = screenAfterUsername(PASSWORD_ONLY);
        loginPageJudged(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        Instant asked = now;
        now = now.plusSeconds(1);
        typedOnScreen(key, "482913", "login-field");
        assertThat(entry.captured.get()).as("앞 판단이 로그인 비밀번호 화면이라고 답했다").isNotNull();

        entry.judgedPassword(secondPassword(), LOGIN_PAGE, asked);

        assertThat(entry.captured.get()).isNull();
        assertThat(readUntilDone(key).notice()).isNull();
        assertSaved("먼저 받은 2차 비밀번호를 저장했다");
    }


    @Test
    @DisplayName("카드로 낸 비밀번호가 틀린 뒤 원격 화면의 같은 칸에 비밀번호만 다시 내고 끝나면 카드로 낸 아이디와 새 비밀번호를 저장한다")
    void sameFieldOnScreenReplacesCardPassword() {
        UUID key = screenAfterCard("login-field", LoginStep.CREDENTIALS, WRONG, "username", "password");
        loginPageJudged(key);

        typedOnScreen(key, SECRET, "login-field");

        assertThat(readUntilDone(key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @ParameterizedTest
    @CsvSource({"login-field, other-field", "login-field, ", ", login-field"})
    @DisplayName("카드로 낸 비밀번호가 틀린 뒤 원격 화면에서 낸 비밀번호가 같은 칸의 것인지 확인하지 못하면 저장하지 않고 값을 다시 묻는다")
    void unknownFieldOnScreenAsksAgain(String cardField, String screenField) {
        UUID key = screenAfterCard(cardField, LoginStep.CREDENTIALS, WRONG, "username", "password");
        loginPageJudged(key);

        typedOnScreen(key, SECRET, screenField);

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    private static LoginScreenDigest page(double origin, String text) {
        return new LoginScreenDigest("https://www.naver.com/", "네이버", origin, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", text)), List.of());
    }


    private LoginCardState readUntilDone(UUID key) {
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(page(20, "검색")));
        LoginCardState card = logins.view(browser(OWNER), key, STUCK, ORIGIN);
        for (int i = 0; i < 5 && card.step() != LoginStep.DONE; i++) {
            now = now.plusSeconds(1);
            card = logins.view(browser(OWNER), key, STUCK, ORIGIN);
        }
        return card;
    }


    private static final String WRONG = "{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2}";


    @Test
    @DisplayName("카드로 낸 값이 틀린 뒤 원격 화면에서 제출을 감지하지 못하는 방법으로 로그인하면, 카드 읽기가 끝을 봐도 틀린 값을 저장하지 않고 값을 다시 묻는다")
    void viewAsksAgainWhenScreenLoginWasNotCaptured() {
        UUID key = screenWithoutCapture(LoginStep.CREDENTIALS, WRONG, "username", "password");

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).notice()).as("다음 읽기도 같은 칸이다").isEqualTo("reenter");

        logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET), ORIGIN);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @Test
    @DisplayName("틀린 값을 낸 뒤 원격 화면의 QR 확인을 기다리는 단계를 거쳐 「다 했어요」 로 끝나도 틀린 값을 저장하지 않고 값을 다시 묻는다")
    void doneAsksAgainAfterHumanStepOnScreen() {
        UUID key = screenWithoutCapture(LoginStep.CREDENTIALS, WRONG, "username", "password");
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"휴대폰으로 QR 을 찍어 주세요\"}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(page(10, "QR")));
        assertThat(logins.done(browser(OWNER), key).step()).isEqualTo(LoginStep.HUMAN);
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(page(20, "검색")));

        assertThat(logins.done(browser(OWNER), key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("틀린 값을 낸 뒤 원격 화면에서 다시 로그인하고 인증번호만 카드로 내 끝나면 앞서 낸 틀린 값을 저장하지 않는다")
    void codeAfterScreenLoginDoesNotSaveOldValues() {
        UUID key = screenWithoutCapture(LoginStep.CREDENTIALS, WRONG, "username", "password");
        LoginValues code = values("code", "123456");
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(code), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 5), submitted(LoginStep.CODE)));
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(page(20, "검색")));

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, code, ORIGIN));

        assertThat(card.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("틀린 값을 낸 뒤 비밀번호를 확인하기 전의 퍼즐 화면에서 원격 화면을 열어 감지하지 못하는 방법으로 로그인하면 틀린 값을 저장하지 않고 값을 다시 묻는다")
    void puzzleBeforePasswordCheckDoesNotSaveCardValues() {
        UUID key = screenWithoutCapture(LoginStep.HUMAN, "{\"login\": true, \"stage\": \"human\", \"message\": \"퍼즐을 맞춰 주세요\"}");

        assertThat(readUntilDone(key).notice()).isEqualTo("reenter");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("사이트가 카드 값을 받아 휴대폰 승인을 기다리는 중에 원격 화면으로 마치면 받아들여진 카드 값을 저장한다")
    void approvalAfterCardValuesStillSavesThem() {
        UUID key = screenWithoutCapture(LoginStep.HUMAN, "{\"login\": true, \"stage\": \"approval\", \"message\": \"휴대폰에서 승인해 주세요\"}");

        assertThat(readUntilDone(key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/card-pass");
    }


    @Test
    @DisplayName("사이트가 카드 값을 받아 인증번호를 묻는 중에 원격 화면으로 마치고 카드 읽기가 끝을 보면 받아들여진 카드 값을 저장한다")
    void acceptedCardValuesAreStillSaved() {
        UUID key = screenWithoutCapture(LoginStep.CODE, "{\"login\": true, \"stage\": \"code\", \"code\": 1}", "code");

        assertThat(readUntilDone(key).notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/card-pass");
    }


    @Test
    @DisplayName("원격 화면에서 받은 옛 값이 남아 있어도 그 뒤 카드로 새로 낸 값으로 로그인하면 새로 낸 값을 저장한다")
    void newerCardValuesWinOverCapturedOnes() {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        onSubmit.get().accept(onLoginPage(key, values("username", USER, "password", "old-screen-pass")));
        LoginValues retry = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(retry), any()))
            .thenReturn(submittedJudged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CREDENTIALS)));

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, retry));

        assertThat(card.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
    }


    @Test
    @DisplayName("접힌 카드의 뒤 따라가기가 판단하는 중에 누른 「다 했어요」 는 거절하지 않고 기다렸다가, 따라가기가 끝나면 이어서 판단해 한 번만 저장하고 끝난다")
    void doneWaitsForTheRunningFollow() throws Exception {
        UUID key = UUID.randomUUID();
        AtomicReference<Consumer<LoginValues>> onSubmit = new AtomicReference<>();
        when(watcher.watch(eq(browser(OWNER)), eq(tab), any())).thenAnswer(call -> {
            onSubmit.set(call.getArgument(2));
            return (Runnable)() -> {
            };
        });
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), LoginForm.Progress.FRESH));
        logins.screen(browser(OWNER), key, STUCK, 41L);
        onSubmit.get().accept(onLoginPage(key, values("username", USER, "password", SECRET)));
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.pressedKind = LoginCardMarks.CREDENTIALS;
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<LoginCardState> done = pool.submit(() -> logins.done(browser(OWNER), key));

            assertThatThrownBy(() -> done.get(300, TimeUnit.MILLISECONDS)).as("따라가는 동안은 거절도 답도 하지 않는다").isInstanceOf(TimeoutException.class);
            assertThat(savedValues).isEmpty();
            entry.lock.lock();
            try {
                entry.pressedKind = null;
            } finally {
                entry.lock.unlock();
            }

            assertThat(done.get(5, TimeUnit.SECONDS).step()).isEqualTo(LoginStep.DONE);
            assertThat(savedValues).containsExactly(USER + "/" + SECRET);
            verify(elements).ended(eq(OWNER), any(), any());
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("앞선 판단이 기다리는 상한까지 끝나지 않으면 잠금을 쥐지 않은 채 돌아온다")
    void settleWaitGivesUpWithoutTheLock() {
        LoginEntry entry = new LoginEntry(browser(OWNER), now);
        entry.pressedKind = LoginCardMarks.CREDENTIALS;

        assertThat(entry.lockSettled(Duration.ofMillis(50))).isFalse();
        assertThat(entry.lock.isLocked()).isFalse();

        entry.finished = true;
        assertThat(entry.lockSettled(Duration.ofMillis(50))).as("로그인이 끝났으면 접힌 표시를 기다리지 않는다").isTrue();
        entry.lock.unlock();
    }
}
