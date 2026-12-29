package com.bifos.assistant.browser.login.application;

import java.util.concurrent.atomic.AtomicBoolean;
import static org.mockito.Mockito.doAnswer;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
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
import com.bifos.assistant.browser.login.domain.type.AutoPressResult;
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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
    private final LoginScreens elements = mock(LoginScreens.class);
    private final LoginJudging judging = mock(LoginJudging.class);
    private final LoginFill loginFill = mock(LoginFill.class);
    private final LoginKeepRecords keepRecords = mock(LoginKeepRecords.class);
    private final SavedLoginFill fill = new SavedLoginFill(JudgeDoubles.lateSaves(saved), driver, workLogs, elements, judging, loginFill, keepRecords);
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
        when(driver.resumeWork(browser(OWNER), tab)).thenReturn(true);
        when(saved.available()).thenReturn(true);
        when(judging.autoPress(any(), any(), any())).thenReturn(AutoPressResult.NONE);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 3, null)));
        when(saved.open(eq(OWNER), eq("naver.com"), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            USER.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))));
        LoginScreenDigest digest = mock(LoginScreenDigest.class);
        when(elements.digest(eq(browser(OWNER)), anyString())).thenReturn(Optional.of(digest));
        when(judging.now(any(), any())).thenAnswer(call -> Optional.ofNullable(screens.size() > 1 ? screens.poll() : screens.peek()));
        when(loginFill.fill(any(), any())).thenAnswer(call -> {
            LoginEntry seen = call.getArgument(0);
            LoginValues values = call.getArgument(1);
            values.fields().stream().sorted().forEach(field -> filled.add(field + "=" + new String(values.get(field).orElseThrow(), StandardCharsets.UTF_8)));
            filled.add("held=" + (seen.savedUsername == null ? "" : new String(seen.savedUsername, StandardCharsets.UTF_8)));
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, SUBMITTED, true));
        });
        entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-06T00:00:00Z"));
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
        // 로그인 화면이 아닌 화면은 이 테스트들에서 로그인을 마친 서비스 화면이다. 끝은 판단의 done 이 정한다
        when(judgment.flow()).thenReturn(login ? LoginJudgment.Flow.NONE : new LoginJudgment.Flow(false, null, true, null));
        return new JudgeSlot.Result(judgment, mock(LoginScreenDigest.class), Instant.parse("2026-12-06T00:00:00Z"));
    }


    private void screens(JudgeSlot.Result... results) {
        screens.addAll(Arrays.asList(results));
    }


    @Test
    @DisplayName("계정 줄의 시도는 한 번만 세고, 넣을 칸이 없는 화면이어도 센다")
    void providerCountsOnce() {
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0, null)));
        screens(screen(true, JudgeStage.CREDENTIALS, 3, null), screen(true, JudgeStage.CREDENTIALS, null, 4), screen(false, null, null, null));
        assertThat(fill.provider(entry, form, LoginStep.CREDENTIALS, true)).isPresent();
        verify(saved, times(1)).markAttempt(OWNER, "naver.com");

        screens.clear();
        screens(screen(true, JudgeStage.HUMAN, null, null));
        assertThat(fill.provider(entry, form, LoginStep.CREDENTIALS, true)).isPresent();
        verify(saved, times(2)).markAttempt(OWNER, "naver.com");
    }


    @Test
    @DisplayName("자체 로그인 자동 선택 번호가 간편 로그인 단추와 겹치면 누르지 않고 다시 판단한다")
    void doesNotPressProviderAsSiteLogin() {
        JudgeSlot.Result start = siteButton();
        when(start.judgment().providers()).thenReturn(List.of(new LoginJudgment.Provider(7, "example.com")));

        fill.fillAll(entry, 11L);

        verify(judging, never()).autoPress(any(), any(), any());
        verify(judging).again(eq(entry), any(), eq(Map.of("reason", "site_login_not_chosen")), eq(List.of()));
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("비서의 다시 로그인 중 사람이 카드의 화면을 열면 자체 로그인 단추를 누르거나 다시 판단하지 않는다")
    void stopsSiteLoginWhenTaken() {
        siteButton();
        entry.taken = () -> true;

        verifySiteLoginStopped();
    }


    @Test
    @DisplayName("사람이 원격 화면을 열었으면 자체 로그인 단추를 누르거나 다시 판단하지 않는다")
    void stopsSiteLoginWhenScreenHeld() {
        siteButton();
        entry.screenHeld = true;

        verifySiteLoginStopped();
    }


    private JudgeSlot.Result siteButton() {
        entry.savedSiteLogin = true;
        JudgeSlot.Result start = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(start.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 7));
        screens(start);
        return start;
    }


    private void verifySiteLoginStopped() {
        fill.fillAll(entry, 11L);

        verify(judging, never()).autoPress(any(), any(), any());
        verify(judging, never()).again(any(), any(), any(), any());
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("자체 로그인 단추를 누르지 못하면 그 사유와 새 화면을 주고 다시 고른 단추 뒤에만 저장값을 넣는다")
    void retriesMissedSiteButton() {
        entry.savedSiteLogin = true;
        JudgeSlot.Result start = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(start.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 7));
        JudgeSlot.Result next = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(next.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 9));
        when(judging.again(eq(entry), any(), eq(Map.of("reason", "site_login_press_failed", "picked", 7)), eq(List.of())))
            .thenReturn(Optional.of(next));
        when(judging.autoPress(entry, tab, start)).thenReturn(AutoPressResult.REJUDGE);
        when(judging.autoPress(entry, tab, next)).thenReturn(AutoPressResult.PRESSED);
        screens(start, screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(false, null, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);
        verify(judging).autoPress(entry, tab, start);
        verify(judging).autoPress(entry, tab, next);
        assertThat(entry.submits).isEqualTo(1);
    }


    @Test
    @DisplayName("자체 로그인 칸도 단추도 고르지 못하면 한 번만 다시 판단하고 저장값을 열지 않는다")
    void stopsAfterMissingSiteButtonTwice() {
        entry.savedSiteLogin = true;
        JudgeSlot.Result start = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(judging.again(eq(entry), any(), eq(Map.of("reason", "site_login_not_chosen")), eq(List.of()))).thenReturn(Optional.of(start));
        screens(start);

        fill.fillAll(entry, 11L);

        verify(judging).again(eq(entry), any(), eq(Map.of("reason", "site_login_not_chosen")), eq(List.of()));
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("새 탭에서 자체 로그인 단추를 다시 판단하고 누른 다음 나타난 칸에만 저장값을 넣는다")
    void followsSiteLoginBeforeFilling() {
        entry.savedSiteLogin = true;
        JudgeSlot.Result start = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(start.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 7));
        when(judging.autoPress(entry, tab, start)).thenReturn(AutoPressResult.PRESSED);
        screens(start, screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(false, JudgeStage.DONE, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);
        assertThat(filled).containsExactly("password=" + SECRET, "username=" + USER, "held=" + USER);
        verify(driver).settle(browser(OWNER), tab.tab());
    }


    @Test
    @DisplayName("광고를 닫고 로그인을 눌러야 칸이 나오는 첫 화면이면 두 번 이어 누른 뒤 저장값을 넣고, 처음 주소를 다시 열 때 다시 들어가게 적는다")
    void pressesThroughAdBeforeFilling() {
        entry.savedSiteLogin = true;
        JudgeSlot.Result ad = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(ad.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 7));
        JudgeSlot.Result entrance = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(entrance.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, LoginJudgment.Service.SITE, false, 9));
        when(judging.autoPress(entry, tab, ad)).thenReturn(AutoPressResult.PRESSED);
        when(judging.autoPress(entry, tab, entrance)).thenReturn(AutoPressResult.PRESSED);
        screens(ad, entrance, screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(false, JudgeStage.DONE, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);
        assertThat(filled).containsExactly("password=" + SECRET, "username=" + USER, "held=" + USER);
        assertThat(entry.entered).isTrue();
    }


    @Test
    @DisplayName("이어서 나온 화면을 판단이 원래 사이트로 보지 않으면 주소와 상관없이 더 누르지 않고 저장값도 넣지 않는다")
    void stopsWhenNextScreenIsNotSite() {
        entry.savedSiteLogin = true;
        JudgeSlot.Result start = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(start.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, LoginJudgment.Service.SITE, false, 7));
        JudgeSlot.Result unknown = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(unknown.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 9));
        when(unknown.digest().host()).thenReturn(tab.loginHost());
        when(judging.autoPress(entry, tab, start)).thenReturn(AutoPressResult.PRESSED);
        screens(start, unknown);

        fill.fillAll(entry, 11L);

        verify(judging, never()).autoPress(entry, tab, unknown);
        assertThat(filled).isEmpty();
    }


    @Test
    @DisplayName("판단이 고른 아이디와 비밀번호 칸에 넣고, 제출 뒤 판단이 승인을 기다리면 승인 기다림이고 넣은 아이디를 가리기용으로 쥔다")
    void fillsJudgedFieldsAndHoldsUsername() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.APPROVAL, null, null));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(last.step()).isEqualTo(LoginStep.HUMAN);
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
        LoginEntry fresh = new LoginEntry(browser(OWNER), Instant.parse("2026-12-06T00:00:00Z"));
        fresh.tab = tab;
        fresh.site = "naver.com";
        fresh.judgeOrigin = 11L;
        screens(screen(true, JudgeStage.CREDENTIALS, null, 5));

        assertThat(fill.fillAll(fresh, 11L).step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(filled).isEmpty();
        verify(saved, times(2)).open(eq(OWNER), eq("naver.com"), anySet());
    }


    @ParameterizedTest(name = "비밀번호 칸이 {0}")
    @DisplayName("계정을 보이며 비밀번호만 묻는 칸이 끼워진 화면에 있으면 저장한 값을 풀지 않고 카드로 묻는다")
    @CsvSource({"바깥 화면에 있음, 5, true", "끼워진 화면에 있음, 1000005, false"})
    void passwordOnlyInsideFrameIsNotFilled(String where, int password, boolean opens) {
        JudgeSlot.Result asks = screen(true, JudgeStage.CREDENTIALS, null, password);
        when(asks.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, null, false, false, false, 2));
        when(asks.digest().text(2)).thenReturn(Optional.of(new LoginScreenDigest.Text(2, USER, -1, 0, false)));
        when(driver.paymentScreen(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(false));
        screens(asks);

        fill.fillAll(entry, 11L);

        verify(saved, times(opens ? 1 : 0)).open(OWNER, "naver.com", Set.of("password"));
    }


    @Test
    @DisplayName("비서의 다시 로그인이 아이디를 넣은 뒤 사람이 카드의 화면을 열면 비밀번호를 넣지 않고 멈춘다")
    void stopsWhenTakenBetweenSteps() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, null), screen(true, JudgeStage.CREDENTIALS, null, 5), screen(true, JudgeStage.CODE, null, null));
        AtomicBoolean taken = new AtomicBoolean();
        entry.taken = taken::get;
        doAnswer(call -> {
            LoginValues values = call.getArgument(1);
            values.fields().stream().sorted().forEach(field -> filled.add(field));
            // 아이디를 제출하고 다음 화면을 보는 동안 사람이 카드의 화면을 열었다
            taken.set(true);
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, SUBMITTED, true));
        }).when(loginFill).fill(any(), any());

        fill.fillAll(entry, 11L);

        assertThat(filled).containsExactly("username");
    }


    @Test
    @DisplayName("비서의 다시 로그인이 끝났어도 그사이 사람이 카드의 화면을 열었으면 작업 탭을 되돌리지 않는다")
    void takenAfterDoneSkipsResume() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 5), screen(true, JudgeStage.DONE, null, null));
        doAnswer(call -> {
            entry.taken = () -> true;
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, SUBMITTED, true));
        }).when(loginFill).fill(any(), any());

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(driver, never()).resumeWork(any(), any());
    }


    @Test
    @DisplayName("제출 뒤 판단이 제공자의 동의 화면이면 CONSENT, 계정 고르기 화면이면 ACCOUNT 로 끝나 다른 방식으로 넘어가지 않고 카드가 묻는다")
    void consentAndAccountStop() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.CONSENT, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.CONSENT);

        screens.clear();
        LoginEntry fresh = new LoginEntry(browser(OWNER), Instant.parse("2026-12-06T00:00:00Z"));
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
        assertThat(fill.result(entry, "naver.com", last)).isEqualTo(SavedLoginReason.WRONG_PASSWORD);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
    }


    @Test
    @DisplayName("넣은 아이디와 비밀번호 칸이 다시 보이면 서버가 글 없이 돌아옴으로 판정하지 않고 판단의 칸 단계 그대로이며, 사이트가 거부하면 REJECTED 와 site_rejected 로 기록한다")
    void returnedAndRejectedAreRecorded() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.CREDENTIALS, 3, 4));
        Judged returned = fill.fillAll(entry, 11L);

        screens.clear();
        LoginEntry other = new LoginEntry(browser(OWNER), Instant.parse("2026-12-06T00:00:00Z"));
        other.tab = tab;
        other.site = "naver.com";
        other.judgeOrigin = 11L;
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.REJECTED, null, null));
        Judged rejected = fill.fillAll(other, 11L);

        assertThat(returned.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(rejected.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(fill.result(other, "naver.com", rejected)).isEqualTo(SavedLoginReason.SITE_REJECTED);
        verify(saved, never()).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.SILENT_RETURN);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.SITE_REJECTED);
    }


    @Test
    @DisplayName("사람이 카드의 화면을 열어 값을 넣지 않고 멈췄으면 사이트의 로그인 실패로 적지 않고, 인증번호 화면이면 사람이 할 단계라고 적는다")
    void openedScreenIsNotRecordedAsFailure() {
        entry.taken = () -> true;
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(filled).isEmpty();
        assertThat(fill.result(entry, "naver.com", last)).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(saved, never()).record(any(), any(), any(), any());

        fill.result(entry, "naver.com", new Judged(LoginStep.CODE, null, null));
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
    }


    @Test
    @DisplayName("아이디만 낸 뒤 비밀번호 화면에서 사람이 화면을 열었으면 적지 않아, 다음 브리핑이 저장한 방식으로 다시 해 본다")
    void openedScreenAfterUsernameOnlyIsNotRecorded() {
        // 아이디를 낸 뒤, 비밀번호를 넣기 전에 화면을 열었다
        entry.taken = () -> !filled.isEmpty();
        screens(screen(true, JudgeStage.CREDENTIALS, 3, null), screen(true, JudgeStage.CREDENTIALS, null, 4));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(entry.submits).as("아이디는 냈다").isEqualTo(1);
        assertThat(entry.savedPasswordSent).isFalse();
        assertThat(fill.result(entry, "naver.com", last)).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(saved, never()).record(any(), any(), any(), any());
    }


    @Test
    @DisplayName("비밀번호를 이미 제출한 뒤 결과를 모르는 채 사람이 화면을 열었으면 전처럼 실패로 적어, 다음 브리핑이 같은 비밀번호를 또 내지 않는다")
    void openedScreenAfterSubmitIsRecorded() {
        // 넣기 전에는 열지 않았고, 제출한 뒤에 화면을 열었다
        entry.taken = () -> !filled.isEmpty();
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.CREDENTIALS, 3, 4));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(entry.savedPasswordSent).isTrue();
        assertThat(fill.result(entry, "naver.com", last)).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
    }


    @Test
    @DisplayName("넣기 전부터 오류 글이 남은 비밀번호만의 화면은 저장값을 풀지 않고, 틀린 비밀번호가 아니라 사람이 필요한 것으로 기록한다")
    void preexistingWrongIsNotWrongPassword() {
        screens(screen(true, JudgeStage.WRONG, null, 4));

        Judged last = fill.fillAll(entry, 11L);

        assertThat(last.step()).isEqualTo(LoginStep.WRONG);
        assertThat(filled).isEmpty();
        assertThat(fill.result(entry, "naver.com", last)).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(saved, never()).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("제출 뒤 판단이 스스로 누를 단추(유지 질문의 유지)를 고르면 누르고 화면이 자리 잡은 뒤 다시 판단해, 판단이 끝이면 끝이다")
    void pressesKeepAskAfterSubmit() {
        JudgeSlot.Result ask = screen(true, JudgeStage.KEEP_ASK, null, null);
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), ask, screen(true, JudgeStage.DONE, null, null));
        when(judging.autoPress(any(), any(), eq(ask))).thenReturn(AutoPressResult.PRESSED);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(judging).autoPress(any(), any(), eq(ask));
        verify(driver).settle(browser(OWNER), "LOGIN1");
    }


    @Test
    @DisplayName("누르지 못한 원래 사이트의 유지 질문은 로그인을 마친 화면으로 보고 끝이다")
    void unpressedKeepAskIsEnd() {
        JudgeSlot.Result ask = screen(true, JudgeStage.KEEP_ASK, null, null);
        when(ask.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, LoginJudgment.Service.SITE, false, null));
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), ask);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);

        verify(driver, never()).settle(browser(OWNER), "LOGIN1");
    }


    @Test
    @DisplayName("제출 뒤 승인 화면이면 카드로 넘기기 전에 그 화면의 기기 기억을 켠다")
    void approvalTurnsOnRemember() {
        JudgeSlot.Result approval = screen(true, JudgeStage.APPROVAL, null, null);
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), approval);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.HUMAN);

        verify(judging).keep(any(), eq("LOGIN1"), eq(approval));
    }


    @Test
    @DisplayName("저장한 로그인을 넣어 끝나면 켠 사이트를 다시 로그인을 부른 실행에 한 번 적고 비우며, 끝나지 않은 로그인은 적지 않는다")
    void reportsKeptOnlyWhenDone() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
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

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.HUMAN);

        verify(keepRecords, never()).kept(anyLong(), any(), any());
        assertThat(entry.keptSites).containsExactly("naver.com");
    }


    @Test
    @DisplayName("제출 뒤 판단이 로그인을 마쳤다고(done) 보면 끝 확인 없이 끝이고 작업 기록을 끝으로 채운다")
    void doneIsDecidedByJudgmentOnly() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);
        verify(workLogs).finished(1L, WorkLogResult.DONE);

        screens.clear();
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(false, null, null, null));
        LoginEntry again = new LoginEntry(browser(OWNER), Instant.parse("2026-12-06T00:00:00Z"));
        again.tab = tab;
        again.site = "naver.com";
        again.judgeOrigin = 11L;
        assertThat(fill.fillAll(again, 11L).step()).isEqualTo(LoginStep.DONE);
    }


    @Test
    @DisplayName("판단이 끝이면 기억한 작업 주소로 돌아가기를 부르고, 돌아가지 못해도 끝을 뒤집지 않는다")
    void doneReturnsToWorkPageWithoutRecheck() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
        when(driver.resumeWork(browser(OWNER), tab)).thenReturn(false);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.DONE);
        verify(driver).resumeWork(browser(OWNER), tab);
        verify(workLogs).finished(1L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("값을 넣기 전부터 로그인 화면이 아니면 풀지 않고 로그인 화면 아님이며, 판단이 실패하면 알 수 없음이다")
    void notLoginBeforeFillAndJudgeFailure() {
        screens(screen(false, null, null, null));
        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.NOT_LOGIN);

        screens.clear();
        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.UNKNOWN);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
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
        doReturn(Optional.of(service)).when(elements).digest(browser(OWNER), "LOGIN1");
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
        doReturn(Optional.of(same)).when(elements).digest(browser(OWNER), "LOGIN1");
        screens.clear();
        screens(screen(true, JudgeStage.APPROVAL, null, null));

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(filled).containsExactly("password=" + SECRET, "username=" + USER, "held=" + USER);
        verify(judging, times(1)).now(entry, same);
    }


    @Test
    @DisplayName("아이디, 비밀번호 칸과 함께 보안문자가 있는 화면에는 저장값을 풀지 않고 카드가 사람에게 보인다")
    void captchaWithCredentialsIsNotFilled() {
        JudgeSlot.Result withCaptcha = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        when(withCaptcha.judgment().captcha()).thenReturn(new LoginJudgment.Captcha(5, 6, null));
        screens(withCaptcha);

        assertThat(fill.fillAll(entry, 11L).step()).isEqualTo(LoginStep.CREDENTIALS);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(loginFill, never()).fill(any(), any());
    }


    @Test
    @DisplayName("시도 상한에 이른 줄이라도 사람이 다시 요청한 로그인 화면에는 넣고, 상한에 세지 않으며 끝이면 USED 를 기록한다")
    void cardFillDoesNotCountAttempts() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));

        Optional<Judged> result = fill.card(entry, form, LoginStep.CREDENTIALS);

        assertThat(result).map(Judged::step).contains(LoginStep.DONE);
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).recordValuesUsed(OWNER, "naver.com");
    }


    @Test
    @DisplayName("카드의 꺼내기는 실행 없는 작업 기록을, 간편 로그인의 계정 로그인은 진행 기록의 실행 작업 기록을 남긴다")
    void workLogContextFollowsCaller() {
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
        entry.originExecutionId = 11L;

        fill.card(entry, form, LoginStep.CREDENTIALS);
        screens.clear();
        screens(screen(true, JudgeStage.CREDENTIALS, 3, 4), screen(true, JudgeStage.DONE, null, null));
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


    /** 비밀번호만 묻고 계정 글을 보인 로그아웃 뒤 화면이다. */
    private static JudgeSlot.Result passwordOnly(String account, JudgeStage stage) {
        LoginScreenDigest digest = new LoginScreenDigest(LOGIN, "", 1, List.of(new LoginScreenDigest.Text(2, account)), List.of(), List.of());
        LoginJudgment judgment = mock(LoginJudgment.class);
        when(judgment.login()).thenReturn(true);
        when(judgment.stage()).thenReturn(stage);
        when(judgment.username()).thenReturn(null);
        when(judgment.password()).thenReturn(5);
        when(judgment.flow()).thenReturn(new LoginJudgment.Flow(false, null, false, null, false, false, false, 2));
        return new JudgeSlot.Result(judgment, digest, Instant.parse("2026-12-06T00:00:00Z"));
    }


    @Test
    @DisplayName("비밀번호만 묻는 화면이 저장한 아이디와 글자까지 같은 계정을 보이면 저장한 비밀번호를 그 아이디와 함께 넘겨 한 번 넣는다")
    void fillsPasswordForShownAccount() {
        when(driver.paymentScreen(browser(OWNER), tab.tab())).thenReturn(Optional.of(false));
        when(loginFill.fill(any(), any(), any())).thenAnswer(call -> {
            LoginValues values = call.getArgument(1);
            filled.add(String.join(",", values.fields()) + "=" + new String(values.get("password").orElseThrow(), StandardCharsets.UTF_8));
            filled.add("account=" + new String(call.<byte[]>getArgument(2), StandardCharsets.UTF_8));
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, SUBMITTED, true));
        });
        // 넣은 뒤 같은 화면이 다시 보여도 두 번 넣지 않는다
        screens(passwordOnly(" " + USER + " ", JudgeStage.CREDENTIALS));

        fill.fillAll(entry, 11L);

        assertThat(filled).containsExactly("password=" + SECRET, "account=" + USER);
    }


    @Test
    @DisplayName("비밀번호만 묻는 화면이 결제 화면이거나 결제 화면인지 읽지 못했으면, 계정이 같아도 저장한 값을 풀지 않고 카드로 묻는다")
    void keepsPasswordOnPaymentScreen() {
        for (Optional<Boolean> payment : List.of(Optional.of(true), Optional.<Boolean>empty())) {
            when(driver.paymentScreen(browser(OWNER), tab.tab())).thenReturn(payment);
            screens.clear();
            screens(passwordOnly(USER, JudgeStage.CREDENTIALS));

            assertThat(fill.fillAll(entry, 11L).step()).as("결제 화면 %s", payment).isEqualTo(LoginStep.CREDENTIALS);
        }

        verify(saved, never()).open(any(), anyString(), anySet());
        verify(loginFill, never()).fill(any(), any(), any());
    }


    @Test
    @DisplayName("비밀번호만 묻는 화면의 계정이 저장한 아이디와 다르거나 일부만 같거나 가려져 있으면, 비밀번호를 풀지 않고 카드로 묻는다")
    void keepsPasswordForOtherAccount() {
        for (String account : List.of("other-user", USER + "@example.com", "fos***", USER.toUpperCase(Locale.ROOT), "계정: " + USER)) {
            screens.clear();
            screens(passwordOnly(account, JudgeStage.CREDENTIALS));

            assertThat(fill.fillAll(entry, 11L).step()).as(account).isEqualTo(LoginStep.CREDENTIALS);
        }

        verify(saved, never()).open(OWNER, "naver.com", Set.of("password"));
        verify(loginFill, never()).fill(any(), any(), any());
        assertThat(filled).isEmpty();
    }


    @Test
    @DisplayName("비밀번호만 묻는 화면이 이미 틀렸다는 안내를 보이면 계정이 같아도 저장한 비밀번호를 넣지 않는다")
    void doesNotRefillWrongPasswordForShownAccount() {
        screens(passwordOnly(USER, JudgeStage.WRONG));

        fill.fillAll(entry, 11L);

        verify(saved, never()).open(any(), anyString(), anySet());
        verify(loginFill, never()).fill(any(), any(), any());
        assertThat(filled).isEmpty();
    }
}
