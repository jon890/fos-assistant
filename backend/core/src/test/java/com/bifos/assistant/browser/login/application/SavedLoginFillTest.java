package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.ProviderFill;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 저장값을 판단이 고른 칸에만 넣고 마지막 화면의 판단으로 단계를 정하는지, 사람이 다시 요청한 화면에는 상한에 세지 않고 넣는지 본다(docs/features/browser/
 * in-chat-login/design.md 의 「PR6 다시 요청」, 「PR8 다시 로그인과 기억한 방식」, 스펙 DECISION58). 판단과 넣기는 대역이다.
 */
@DisplayName("저장값 넣기")
class SavedLoginFillTest {

    private static final Long OWNER = 7L;
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Vb8";
    private static final LoginForm.Progress SUBMITTED = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1,
        Set.of("username", "password"), false);

    private final SavedLogins saved = mock(SavedLogins.class);
    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final LoginElements elements = mock(LoginElements.class);
    private final LoginJudging judging = mock(LoginJudging.class);
    private final LoginFill loginFill = mock(LoginFill.class);
    private final LoginEndCheck endCheck = mock(LoginEndCheck.class);
    private final LoginKeepRecords keepRecords = mock(LoginKeepRecords.class);
    private final SavedLoginFill fill = new SavedLoginFill(saved, driver, workLogs, elements, judging, loginFill, endCheck, keepRecords);
    private final LoginTab tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
    });
    private final LoginForm form = new LoginForm(LOGIN, 1, false,
        List.of(new LoginForm.Field(0, "username", true, false), new LoginForm.Field(1, "password", true, false)));
    /** 판단이 차례로 돌려줄 화면이다. 마지막 것은 되풀이한다. */
    private final Deque<JudgeSlot.Result> screens = new ArrayDeque<>();
    /** 넣기가 받은 칸과 값, 그때 진행 기록이 쥔 가리기용 아이디다. */
    private final List<String> filled = new ArrayList<>();
    private LoginEntry entry;


    @BeforeEach
    void setUp() {
        when(driver.resumeWork(OWNER, tab)).thenReturn(true);
        when(saved.available()).thenReturn(true);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 3, null)));
        when(saved.open(eq(OWNER), eq("naver.com"), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            USER.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))));
        LoginScreenDigest digest = mock(LoginScreenDigest.class);
        when(elements.digest(eq(OWNER), anyString())).thenReturn(Optional.of(digest));
        when(judging.now(any(), any())).thenAnswer(call -> Optional.ofNullable(screens.size() > 1 ? screens.poll() : screens.peek()));
        when(loginFill.fill(any(), any())).thenAnswer(call -> {
            LoginEntry seen = call.getArgument(0);
            LoginValues values = call.getArgument(1);
            values.fields().stream().sorted().forEach(field -> filled.add(field + "=" + new String(values.get(field).orElseThrow(), StandardCharsets.UTF_8)));
            filled.add("held=" + (seen.savedUsername == null ? "" : new String(seen.savedUsername, StandardCharsets.UTF_8)));
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, SUBMITTED, true));
        });
        entry = new LoginEntry(OWNER, Instant.parse("2026-12-06T00:00:00Z"));
        entry.tab = tab;
        entry.site = "naver.com";
        entry.judgeOrigin = 11L;
    }


    private static JudgeSlot.Result screen(boolean login, JudgeStage stage, Integer username, Integer password) {
        LoginJudgment judgment = mock(LoginJudgment.class);
        when(judgment.login()).thenReturn(login);
        when(judgment.stage()).thenReturn(stage);
        when(judgment.username()).thenReturn(username);
        when(judgment.password()).thenReturn(password);
        return new JudgeSlot.Result(judgment, mock(LoginScreenDigest.class), Instant.parse("2026-12-06T00:00:00Z"));
    }


    private void screens(JudgeSlot.Result... results) {
        screens.addAll(Arrays.asList(results));
    }


    @Test
    @DisplayName("판단이 고른 아이디와 비밀번호 칸에 넣고, 제출 뒤 판단이 승인을 기다리면 승인 기다림이고 넣은 아이디를 가리기용으로 쥔다")
    void fillsJudgedFieldsAndHoldsUsername() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.APPROVAL, null, null));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(last.step()).isEqualTo(LoginStep.SETTLED);
        assertThat(filled).containsExactly("password=" + SECRET, "username=" + USER, "held=" + USER);
        assertThat(entry.submits).isEqualTo(1);
        assertThat(new String(entry.savedUsername, StandardCharsets.UTF_8)).isEqualTo(USER);
        verify(workLogs).finished(1L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("아이디를 먼저 받는 화면은 아이디를 넣은 뒤 비밀번호만의 화면에 넣고, 처음부터 비밀번호만 받는 화면에는 넣지 않는다")
    void usernameStepBeforePasswordOnly() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, null), screen(true, JudgeStage.CREDENTIALS, null, 5), screen(true, JudgeStage.CODE, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.CODE);
        assertThat(filled).containsExactly("username=" + USER, "held=" + USER, "password=" + SECRET, "held=" + USER);

        filled.clear();
        screens.clear();
        LoginEntry fresh = new LoginEntry(OWNER, Instant.parse("2026-12-06T00:00:00Z"));
        fresh.tab = tab;
        fresh.site = "naver.com";
        fresh.judgeOrigin = 11L;
        screens(screen(true, JudgeStage.CREDENTIALS, null, 5));

        assertThat(fill.fillAll(fresh, 11L).step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(filled).isEmpty();
        verify(saved, times(2)).open(eq(OWNER), eq("naver.com"), anySet());
    }


    @Test
    @DisplayName("비서의 다시 로그인이 아이디를 넣은 뒤 사람이 가져가면 비밀번호를 넣지 않고 멈춘다")
    void stopsWhenTakenBetweenSteps() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, null), screen(true, JudgeStage.CREDENTIALS, null, 5), screen(true, JudgeStage.CODE, null, null));
        AtomicBoolean taken = new AtomicBoolean();
        entry.taken = taken::get;
        doAnswer(call -> {
            LoginValues values = call.getArgument(1);
            values.fields().stream().sorted().forEach(field -> filled.add(field));
            // 아이디를 제출하고 다음 화면을 보는 동안 사람이 「직접 할게요」 로 가져갔다
            taken.set(true);
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, SUBMITTED, true));
        }).when(loginFill).fill(any(), any());

        fill.fillAll(entry, 11L);

        assertThat(filled).containsExactly("username");
    }


    @Test
    @DisplayName("비서의 다시 로그인이 끝났어도 그사이 사람이 가져갔으면 작업 탭을 되돌리지 않는다")
    void takenAfterDoneSkipsResume() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 5));
        doAnswer(call -> {
            entry.taken = () -> true;
            return Optional.of(new Judged(LoginStep.DONE, null, SUBMITTED, true));
        }).when(loginFill).fill(any(), any());

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(driver, never()).resumeWork(anyLong(), any());
    }


    @Test
    @DisplayName("제출 뒤 판단이 제공자의 동의 화면이면 CONSENT, 계정 고르기 화면이면 ACCOUNT 로 끝나 다른 방식으로 넘어가지 않고 카드가 묻는다")
    void consentAndAccountStop() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.CONSENT, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.CONSENT);

        screens.clear();
        LoginEntry fresh = new LoginEntry(OWNER, Instant.parse("2026-12-06T00:00:00Z"));
        fresh.tab = tab;
        fresh.site = "naver.com";
        fresh.judgeOrigin = 11L;
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.ACCOUNT, null, null));

        assertThat(fill.fillAll(fresh, 11L).step()).isEqualTo(LoginStep.ACCOUNT);
    }


    @Test
    @DisplayName("넣은 비밀번호 칸이 다시 보이면 두 번 넣지 않고, 판단이 틀렸다고 보면 틀린 비밀번호로 기록한다")
    void wrongIsJudgedAndNotRefilled() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.WRONG, 3, 4));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(last.step()).isEqualTo(LoginStep.WRONG);
        assertThat(filled).hasSize(3);
        assertThat(fill.result(OWNER, "naver.com", last)).isEqualTo(SavedLoginReason.WRONG_PASSWORD);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
    }


    @Test
    @DisplayName("넣은 아이디와 비밀번호 칸이 글 없이 다시 보이면 RETURNED 와 silent_return, 사이트가 거부하면 REJECTED 와 site_rejected 로 기록한다")
    void returnedAndRejectedAreRecorded() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.CREDENTIALS, 3, 4));
        Judged returned = fill.fillAll(entry, 11L);

        screens.clear();
        LoginEntry other = new LoginEntry(OWNER, Instant.parse("2026-12-06T00:00:00Z"));
        other.tab = tab;
        other.site = "naver.com";
        other.judgeOrigin = 11L;
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.REJECTED, null, null));
        Judged rejected = fill.fillAll(other, 11L);

        assertThat(returned.step()).isEqualTo(LoginStep.RETURNED);
        assertThat(fill.result(OWNER, "naver.com", returned)).isEqualTo(SavedLoginReason.SILENT_RETURN);
        assertThat(rejected.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(fill.result(OWNER, "naver.com", rejected)).isEqualTo(SavedLoginReason.SITE_REJECTED);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.SILENT_RETURN);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.SITE_REJECTED);
    }


    @Test
    @DisplayName("사람의 다시 해 보기는 다시 확인 줄도 열어 넣고, 넣은 값이 글 없이 돌아오면 그 줄을 상태와 상관없이 다시 확인으로 바꾼다")
    void humanRetryOpensRecheckAndMarksSilentReturn() {
        when(saved.target(OWNER, "naver.com", true)).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0, null)));
        when(saved.open(eq(OWNER), eq("naver.com"), anySet(), eq(true))).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            USER.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))));
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.CREDENTIALS, 3, 4));

        Optional<Judged> result = fill.card(entry, form, LoginStep.CREDENTIALS, true);

        assertThat(result).map(Judged::step).contains(LoginStep.RETURNED);
        verify(saved, never()).open(eq(OWNER), eq("naver.com"), anySet());
        verify(saved).markRecheck(OWNER, "naver.com");
        verify(saved, never()).markAttempt(anyLong(), anyString());
    }


    @Test
    @DisplayName("넣기 전부터 오류 글이 남은 비밀번호만의 화면은 저장값을 풀지 않고, 틀린 비밀번호가 아니라 사람이 필요한 것으로 기록한다")
    void preexistingWrongIsNotWrongPassword() {
        screens(screen(true, JudgeStage.WRONG, null, 4));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(last.step()).isEqualTo(LoginStep.WRONG);
        assertThat(filled).isEmpty();
        assertThat(fill.result(OWNER, "naver.com", last)).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(saved, never()).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("제출 뒤 로그인 뒤 유지 질문이 나오면 유지 단추를 누르고 화면이 자리 잡은 뒤 다시 판단해, 끝이면 끝 확인을 거쳐 끝이다")
    void pressesKeepAskAfterSubmit() {
        JudgeSlot.Result ask = screen(true, JudgeStage.KEEP_ASK, null, null);
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), ask, screen(true, JudgeStage.DONE, null, null));
        when(judging.keep(any(), eq("LOGIN1"), eq(ask), eq(true))).thenReturn(KeepPress.PRESSED);
        when(endCheck.confirm(any(), any())).thenReturn(true);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(judging).keep(any(), eq("LOGIN1"), eq(ask), eq(true));
        verify(driver).settle(OWNER, "LOGIN1");
    }


    @Test
    @DisplayName("누르지 못한 유지 질문은 로그인을 마친 화면으로 보고 끝 확인으로 간다")
    void unpressedKeepAskIsEnd() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.KEEP_ASK, null, null));
        when(judging.keep(any(), any(), any(), eq(true))).thenReturn(KeepPress.NONE);
        when(endCheck.confirm(any(), any())).thenReturn(true);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(driver, never()).settle(OWNER, "LOGIN1");
    }


    @Test
    @DisplayName("제출 뒤 승인 화면이면 카드로 넘기기 전에 그 화면의 기기 기억을 켠다")
    void approvalTurnsOnRemember() {
        JudgeSlot.Result approval = screen(true, JudgeStage.APPROVAL, null, null);
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), approval);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.SETTLED);

        verify(judging).keep(any(), eq("LOGIN1"), eq(approval), eq(false));
    }


    @Test
    @DisplayName("저장한 로그인을 넣어 끝나면 켠 사이트를 다시 로그인을 부른 실행에 한 번 적고 비우며, 끝나지 않은 로그인은 적지 않는다")
    void reportsKeptOnlyWhenDone() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
        when(endCheck.confirm(any(), any())).thenReturn(true);
        entry.originExecutionId = 11L;
        entry.keptSites.add("naver.com");

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(keepRecords).kept(OWNER, 11L, List.of("naver.com"));
        assertThat(entry.keptSites).isEmpty();
    }


    @Test
    @DisplayName("제출 뒤 승인 화면에서 멈춘 로그인은 끝나지 않아 켠 사이트를 적지 않는다")
    void unfinishedLoginIsNotReported() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.APPROVAL, null, null));
        entry.originExecutionId = 11L;
        entry.keptSites.add("naver.com");

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.SETTLED);

        verify(keepRecords, never()).kept(anyLong(), any(), any());
        assertThat(entry.keptSites).containsExactly("naver.com");
    }


    @Test
    @DisplayName("제출 뒤 판단이 끝이라고 보면 끝 확인을 거쳐 끝이면 끝이고, 확인하지 못하면 사람이 마쳤다고 누를 승인 기다림이다")
    void doneGoesThroughEndCheck() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
        when(endCheck.confirm(any(), any())).thenReturn(true);
        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);
        verify(workLogs).finished(1L, WorkLogResult.DONE);

        screens.clear();
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(false, null, null, null));
        when(endCheck.confirm(any(), any())).thenReturn(false);
        LoginEntry again = new LoginEntry(OWNER, Instant.parse("2026-12-06T00:00:00Z"));
        again.tab = tab;
        again.site = "naver.com";
        again.judgeOrigin = 11L;
        assertThat(fill.fillAll(again, 11L).step()).isEqualTo(LoginStep.SETTLED);
    }


    @Test
    @DisplayName("판단이 끝을 봐도 작업 탭에 로그인 화면이 남으면 끝이 아니라 승인 기다림이고 같은 로그인 탭을 카드가 이어받는다")
    void doneWaitsForWorkTab() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
        when(endCheck.confirm(any(), any())).thenReturn(true);
        when(driver.resumeWork(OWNER, tab)).thenReturn(false);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.SETTLED);
        verify(workLogs).finished(1L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("값을 넣기 전부터 로그인 화면이 아니면 풀지 않고 로그인 화면 아님이며, 판단이 실패하면 알 수 없음이다")
    void notLoginBeforeFillAndJudgeFailure() {
        screens(screen(false, null, null, null));
        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.NOT_LOGIN);

        screens.clear();
        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.UNKNOWN);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(endCheck, never()).confirm(any(), any());
    }


    @Test
    @DisplayName("멈춘 탭의 판단은 새 로그인 탭이 같은 주소에 같은 칸을 가질 때만 옮겨 쓰고, 이미 로그인돼 서비스 화면이 열렸으면 새 탭을 다시 판단해 풀지 않는다")
    void carriedJudgmentOnlyForSameScreen() {
        LoginScreenDigest stuck = mock(LoginScreenDigest.class);
        when(stuck.url()).thenReturn(LOGIN);
        when(stuck.signatures()).thenReturn(Map.of(3, "input|text|아이디", 4, "input|password|비밀번호"));
        JudgeSlot.Result carried = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        entry.shown = new JudgeSlot.Result(carried.judgment(), stuck, carried.judgedAt());
        entry.shownTab = "STUCK1";
        entry.tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
        }, LOGIN, "STUCK1");

        // 이미 로그인돼 같은 주소가 서비스 화면으로 열렸다. 옛 판단의 칸이 없으니 새로 판단한다
        LoginScreenDigest service = mock(LoginScreenDigest.class);
        when(service.url()).thenReturn(LOGIN);
        when(service.bySignature(anyString())).thenReturn(Optional.empty());
        doReturn(Optional.of(service)).when(elements).digest(OWNER, "LOGIN1");
        screens(screen(false, null, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.NOT_LOGIN);
        verify(judging).now(entry, service);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(workLogs, never()).opening(any(), any(), anyString());

        // 같은 칸이 그대로 있으면 넣기 전에는 판단을 다시 부르지 않고 옮겨 쓴다. 판단은 제출 뒤 화면에 한 번만 돈다
        entry.shown = new JudgeSlot.Result(carried.judgment(), stuck, carried.judgedAt());
        entry.shownTab = "STUCK1";
        LoginScreenDigest same = mock(LoginScreenDigest.class);
        when(same.url()).thenReturn(LOGIN);
        when(same.bySignature("input|text|아이디")).thenReturn(Optional.of(0));
        when(same.bySignature("input|password|비밀번호")).thenReturn(Optional.of(1));
        doReturn(Optional.of(same)).when(elements).digest(OWNER, "LOGIN1");
        screens.clear();
        screens(screen(true, JudgeStage.APPROVAL, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.SETTLED);
        assertThat(filled).containsExactly("password=" + SECRET, "username=" + USER, "held=" + USER);
        verify(judging, times(1)).now(entry, same);
    }


    @Test
    @DisplayName("아이디, 비밀번호 칸과 함께 보안문자가 있는 화면에는 저장값을 풀지 않고 카드가 사람에게 보인다")
    void captchaWithCredentialsIsNotFilled() {
        JudgeSlot.Result withCaptcha = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        when(withCaptcha.judgment().captcha()).thenReturn(new LoginJudgment.Captcha(5, 6, null, null));
        screens(withCaptcha);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.CREDENTIALS);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(loginFill, never()).fill(any(), any());
    }


    @Test
    @DisplayName("시도 상한에 이른 줄이라도 사람이 다시 요청한 로그인 화면에는 넣고, 상한에 세지 않으며 끝이면 USED 를 기록한다")
    void cardFillDoesNotCountAttempts() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        doReturn(Optional.of(new Judged(LoginStep.DONE, null, SUBMITTED, true))).when(loginFill).fill(any(), any());

        Optional<Judged> result = fill.card(entry, form, LoginStep.CREDENTIALS);

        assertThat(result).map(Judged::step).contains(LoginStep.DONE);
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).recordValuesUsed(OWNER, "naver.com");
    }


    @Test
    @DisplayName("카드의 꺼내기는 실행 없는 작업 기록을, 간편 로그인의 계정 로그인은 진행 기록의 실행 작업 기록을 남긴다")
    void workLogContextFollowsCaller() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        doReturn(Optional.of(new Judged(LoginStep.DONE, null, SUBMITTED, true))).when(loginFill).fill(any(), any());
        entry.originExecutionId = 11L;

        fill.card(entry, form, LoginStep.CREDENTIALS);
        ProviderFill provider = fill.provider(entry, form, LoginStep.CREDENTIALS, false).orElseThrow();

        verify(workLogs).opening(OWNER, null, "naver.com");
        verify(workLogs).opening(OWNER, 11L, "naver.com");
        verify(workLogs, times(1)).finished(any(), any());

        // 간편 로그인은 팝업이 닫힌 뒤의 판정으로 결과를 채운다
        fill.finishProvider(provider, new Judged(LoginStep.DONE, null, SUBMITTED));
        verify(workLogs, times(2)).finished(1L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("그 줄의 등록 도메인 밖의 화면에는 넣지 않고 BLOCKED 를 기록하며, 쓸 수 있는 저장값이 없으면 기록 없이 넣지 않는다")
    void refusesOtherHostsAndMissingValues() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        LoginForm other = new LoginForm("https://login.naver.example.com/login", 1, false, form.fields());
        assertThat(fill.card(entry, other, LoginStep.CREDENTIALS)).isEmpty();
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);

        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.empty());
        assertThat(fill.card(entry, form, LoginStep.CREDENTIALS)).isEmpty();

        verify(loginFill, never()).fill(any(), any());
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("간편 로그인 방식만 있는 줄은 넣을 값이 없어 다시 요청에도 계정 로그인에도 넣지 않고 기록과 시도를 남기지 않는다")
    void methodOnlyRowIsNotFilled() {
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0,
            LoginMethod.provider("카카오로 로그인", "카카오", List.of()))));

        assertThat(fill.card(entry, form, LoginStep.CREDENTIALS)).isEmpty();
        assertThat(fill.provider(entry, form, LoginStep.CREDENTIALS, true)).isEmpty();

        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved, never()).record(anyLong(), anyString(), any(), any());
    }


    @Test
    @DisplayName("저장할 때의 로그인 호스트가 아니어도 그 줄의 등록 도메인 아래 https 로그인 화면이면 다시 요청에도 계정 로그인에도 저장값을 넣는다")
    void fillsOtherHostInSameRegisteredDomain() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        LoginForm mobile = new LoginForm("https://m.naver.com/login", 1, false, form.fields());

        assertThat(fill.card(entry, mobile, LoginStep.CREDENTIALS)).isPresent();
        assertThat(fill.provider(entry, mobile, LoginStep.CREDENTIALS, false)).isPresent();

        assertThat(filled).contains("password=" + SECRET, "username=" + USER);
        verify(saved, never()).record(anyLong(), anyString(), eq(SavedLoginEvent.BLOCKED), any());
    }


    @Test
    @DisplayName("간편 로그인 방식을 기억했어도 자기 아이디와 비밀번호가 남은 줄은 계정 로그인에 그 값을 넣는다(바로 로그인 후보와 같은 조건)")
    void methodRowWithValuesIsFilled() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0,
            LoginMethod.provider("카카오로 로그인", "카카오", List.of()), true)));

        assertThat(fill.provider(entry, form, LoginStep.CREDENTIALS, false)).isPresent();

        assertThat(filled).contains("password=" + SECRET, "username=" + USER);
    }
}
