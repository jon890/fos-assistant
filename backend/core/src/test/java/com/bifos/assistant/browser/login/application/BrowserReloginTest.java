package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
    private final BrowserOwnership humans = mock(BrowserOwnership.class);
    private final BrowserLoginHold loginHold = mock(BrowserLoginHold.class);
    private final ReloginGate gate = spy(new ReloginGate());
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginFill fill = mock(SavedLoginFill.class);
    private final ProviderRelogin providers = mock(ProviderRelogin.class);
    /** 판단을 부른 진행 기록이다. */
    private final List<LoginEntry> judgedEntries = new ArrayList<>();
    /** 저장 줄 요약이다. 없는 사이트는 줄이 없는 것이다. 시도를 세면 그 줄의 최근 시도 수가 는다. */
    private final Map<String, ReloginOrder.Row> rows = new HashMap<>();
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


    /**
     * 아이디와 비밀번호 칸, 간편 로그인 단추가 함께 있는 로그인 화면이다. 단추는 글과 제공자 등록 도메인의 짝이고 등록 도메인은 null 일 수 있다. 단추 번호는
     * 10 부터다.
     */
    private static JudgeSlot.Result withProviders(String[]... buttons) {
        JudgeSlot.Result result = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        List<LoginJudgment.Provider> providers = new ArrayList<>();
        for (int i = 0; i < buttons.length; i++) {
            providers.add(new LoginJudgment.Provider(10 + i, buttons[i][1]));
            when(result.digest().element(10 + i)).thenReturn(Optional.of(new LoginScreenDigest.Element(10 + i, "a", "", "", buttons[i][0])));
        }
        when(result.judgment().providers()).thenReturn(providers);
        return result;
    }


    /** 멈춘 탭의 판단이 돌려줄 화면이다. null 이면 판단 실패다. */
    private void stuckJudged(JudgeSlot.Result result) {
        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            judgedEntries.add(JudgeDoubles.allow(call.getArgument(0), "naver.com"));
            return Optional.ofNullable(result);
        });
    }


    @BeforeEach
    void setUp() {
        relogin = new BrowserRelogin(saved, driver, humans, loginHold, gate, logins, fill, providers,
            Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC));
        tab = new LoginTab("LOGIN", "nid.naver.com", () -> {
        });
        when(saved.available()).thenReturn(true);
        siteRow(0, null);
        when(saved.rows(eq(OWNER), any())).thenAnswer(call -> {
            Map<String, ReloginOrder.Row> asked = new HashMap<>();
            ((Collection<?>)call.getArgument(1)).forEach(site -> Optional.ofNullable(rows.get(String.valueOf(site)))
                .ifPresent(row -> asked.put(String.valueOf(site), row)));
            return asked;
        });
        when(saved.exists(eq(OWNER), anyString())).thenAnswer(call -> rows.containsKey(call.<String>getArgument(1)));
        doAnswer(call -> {
            ReloginOrder.Row row = rows.get(call.<String>getArgument(1));
            rows.put(call.getArgument(1), new ReloginOrder.Row(row.enabled(), row.valuesUsable(), row.method(), row.recentAttempts() + 1));
            return null;
        }).when(saved).markAttempt(eq(OWNER), anyString());
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(LOGIN_URL, 1, "username", "password")));
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(browser(OWNER)), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        stuckJudged(screen(true, JudgeStage.CREDENTIALS, 3, 4));
        when(fill.result(eq(OWNER), eq("naver.com"), any())).thenAnswer(call -> {
            Judged last = call.getArgument(2);
            return last.step() == LoginStep.DONE ? null : last.step() == LoginStep.WRONG ? SavedLoginReason.WRONG_PASSWORD : SavedLoginReason.NEEDS_HUMAN;
        });
    }


    /** 네이버 사이트 줄이다. 시도 수가 상한 밑이면 자기 값을 넣을 수 있다. */
    private void siteRow(int attempts, LoginMethod method) {
        rows.put("naver.com", new ReloginOrder.Row(true, attempts < 3 && (method == null || method.kind() == LoginMethod.Kind.SITE), method, attempts));
    }


    private void fillReturns(LoginStep step) {
        doAnswer(call -> {
            LoginEntry entry = call.getArgument(0);
            entry.submits++;
            return new Judged(step, null, SUBMITTED, true);
        }).when(fill).fillAll(any(), any());
    }


    @Test
    @DisplayName("사람 없는 실행은 그 사이트의 최근 다시 로그인이 사람 단계에서 멈췄으면 로그인 탭을 열지 않고 시도도 세지 않는다")
    void unattendedSkipsSiteThatLastNeededHuman() {
        when(saved.lastNeededHuman(OWNER, "naver.com")).thenReturn(true);
        fillReturns(LoginStep.DONE);

        Relogin skipped = relogin.attemptUnattended(browser(OWNER), STUCK, 11L);

        assertThat(skipped.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(skipped.tab()).isNull();
        verify(driver, never()).open(browser(OWNER), STUCK);
        verify(saved, never()).markAttempt(OWNER, "naver.com");
        verify(fill, never()).fillAll(any(), any());
    }


    @Test
    @DisplayName("사람 없는 실행도 사람 단계에서 멈춘 기록이 없으면 저장한 로그인으로 다시 해 본다")
    void unattendedTriesWithoutHumanStepHistory() {
        fillReturns(LoginStep.DONE);

        assertThat(relogin.attemptUnattended(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);
        verify(saved).markAttempt(OWNER, "naver.com");
    }


    @Test
    @DisplayName("사람 없는 실행의 다시 로그인도 비서가 로그인이 필요하다고 본 맥락으로 판단한다")
    void unattendedKeepsLoginRequest() {
        fillReturns(LoginStep.DONE);

        relogin.attemptUnattended(browser(OWNER), STUCK, 11L);

        assertThat(LoginJudging.ask(judgedEntries.getFirst(), JudgeQuestion.FIRST, "www.naver.com").loginRequested()).isTrue();
        assertThat(LoginJudge.instructions(LoginJudging.ask(judgedEntries.getFirst(), JudgeQuestion.FIRST, "www.naver.com")))
            .as("다시 로그인할 때는 오류 페이지인지 묻지 않고 로그인 링크를 고르게 한다").contains("`loginRequested` 가 true").doesNotContain("`pageError`");
    }


    @Test
    @DisplayName("사람이 기다리는 실행의 다시 로그인은 사람 단계에서 멈춘 기록이 있어도 해 본다")
    void attendedIgnoresHumanStepHistory() {
        when(saved.lastNeededHuman(OWNER, "naver.com")).thenReturn(true);
        fillReturns(LoginStep.DONE);

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);
    }


    @Test
    @DisplayName("자체 로그인 단추를 다시 판단한 결과가 비면 처음 판단의 간편 로그인 선택지를 남긴다")
    void keepsFirstChoicesWhenRetryIsEmpty() {
        siteRow(0, LoginMethod.site());
        JudgeSlot.Result first = withProviders(new String[] {"다른 계정으로 계속", "example.com"});
        when(first.judgment().username()).thenReturn(null);
        when(first.judgment().password()).thenReturn(null);
        stuckJudged(first);
        when(fill.retrySiteLogin(any(), eq(STUCK), any())).thenReturn(Optional.empty());

        Relogin result = relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L);

        verify(fill).retrySiteLogin(any(), eq(STUCK), any());
        assertThat(result.outcome()).isEqualTo(ReloginOutcome.PROVIDER_CHOICE);
        verify(saved, never()).markAttempt(any(), any());
    }


    @Test
    @DisplayName("해 보던 화면을 사이트가 막았으면 결과에 막힘을 담고, 그 뒤에 오류가 나도 막힘을 잃지 않는다")
    void keepsSiteBlock() {
        siteRow(0, LoginMethod.site());
        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            call.<LoginEntry>getArgument(0).siteBlocked.set(true);
            return Optional.of(screen(true, JudgeStage.HUMAN, null, null));
        });
        assertThat(relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L).siteBlocked()).isTrue();

        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            call.<LoginEntry>getArgument(0).siteBlocked.set(true);
            throw new IllegalStateException("judge");
        });
        assertThat(relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L).siteBlocked()).as("막힘을 본 뒤 오류").isTrue();
    }


    @Test
    @DisplayName("아이디와 비밀번호 칸이 없어도 로그인 화면으로 본 문서의 공개 표시를 읽기 시작한다")
    void notesPublicDisplayWithoutInputFields() {
        siteRow(0, LoginMethod.site());
        stuckJudged(screen(true, JudgeStage.CREDENTIALS, null, null));
        when(fill.retrySiteLogin(any(), eq(STUCK), eq(Map.of("reason", "site_login_not_chosen")))).thenReturn(Optional.empty());

        relogin.attempt(browser(OWNER), STUCK, 11L);

        verify(driver).noteJudgedScreen(eq(browser(OWNER)), eq(STUCK), eq("naver.com"), eq("nid.naver.com"), any());
    }


    @Test
    @DisplayName("멈춘 탭의 판단이 없으면 공개 표시를 읽지 않는다")
    void skipsPublicDisplayWhenJudgmentMissing() {
        stuckJudged(null);

        relogin.attempt(browser(OWNER), STUCK, 11L);

        verify(driver, never()).noteJudgedScreen(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("멈춘 화면이 저장하지 않는 사이트면 저장한 값이 있어도 로그인 탭을 열거나 시도로 세지 않고 카드로 간다")
    void skipsSavedValuesOfUnsavedSite() {
        JudgeSlot.Result result = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            call.<LoginEntry>getArgument(0).saving.never("naver.com");
            return Optional.of(result);
        });

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        verify(driver, never()).open(any(), anyString());
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(fill, never()).fillAll(any(), any());
    }


    @Test
    @DisplayName("다시 로그인의 결과는 방식을 해 보지 못했거나 도중에 던져도 그때까지 받은 저장 답을 담는다")
    void resultCarriesAnswers() {
        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            call.<LoginEntry>getArgument(0).saving.never("naver.com");
            return Optional.of(screen(true, JudgeStage.HUMAN, null, null));
        });
        assertThat(relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L).saving().answer("naver.com")).isEqualTo(LoginJudgment.ValueSaving.NEVER);

        when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
            call.<LoginEntry>getArgument(0).saving.never("naver.com");
            throw new IllegalStateException("판단 실패");
        });
        Relogin failed = relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 12L);
        assertThat(failed.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(failed.saving().answer("naver.com")).isEqualTo(LoginJudgment.ValueSaving.NEVER);
    }


    @Test
    @DisplayName("저장하지 말라는 답을 받은 화면이 막히기도 했으면 결과가 둘을 함께 담고, 그 뒤에 오류가 나거나 탭을 빼도 잃지 않는다")
    void resultCarriesAnswersAndBlock() {
        for (boolean fails : List.of(false, true)) {
            when(fill.judgeNow(any(), eq(STUCK))).thenAnswer(call -> {
                LoginEntry entry = call.getArgument(0);
                entry.saving.never("naver.com");
                entry.siteBlocked.set(true);
                if (fails) {
                    throw new IllegalStateException("판단 실패");
                }
                return Optional.of(screen(true, JudgeStage.HUMAN, null, null));
            });

            Relogin result = relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L).withTries(List.of()).withoutTab();

            assertThat(result.siteBlocked()).as("오류 %s", fails).isTrue();
            assertThat(result.saving().answer("naver.com")).as("오류 %s", fails).isEqualTo(LoginJudgment.ValueSaving.NEVER);
        }
    }


    @Test
    @DisplayName("새 로그인 탭에서 저장하지 않는 사이트로 판단돼 값을 넣지 않으면 여러 번 되풀이해도 시도와 실패로 세지 않고 그 탭을 카드에 넘긴다")
    void withheldFillIsNotAnAttempt() {
        doAnswer(call -> {
            call.<LoginEntry>getArgument(0).fillWithheld = true;
            return new Judged(LoginStep.CREDENTIALS, null, LoginForm.Progress.FRESH);
        }).when(fill).fillAll(any(), any());

        for (long origin = 1; origin <= 4; origin++) {
            Relogin result = relogin.attempt(browser(OWNER), STUCK, origin);
            assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
            assertThat(result.tab()).isEqualTo(tab);
            assertThat(result.tries()).isEmpty();
        }

        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved, never()).record(anyLong(), anyString(), any(), any());
        verify(fill, never()).result(anyLong(), anyString(), any());
    }


    @Test
    @DisplayName("멈춘 화면에 자체 로그인 칸과 이동 단추가 없으면 다시 판단한 뒤에만 저장한 로그인을 시작한다")
    void retriesMissingSiteLoginBeforeOpeningTab() {
        siteRow(0, LoginMethod.site());
        stuckJudged(screen(true, JudgeStage.CREDENTIALS, null, null));
        JudgeSlot.Result fields = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        when(fill.retrySiteLogin(any(), eq(STUCK), eq(Map.of("reason", "site_login_not_chosen")))).thenReturn(Optional.of(fields));
        fillReturns(LoginStep.DONE);

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);
        verify(saved).markAttempt(OWNER, "naver.com");
    }


    @Test
    @DisplayName("자체 로그인 저장값이 있고 모델이 입력칸으로 가는 단추를 고르면 새 로그인 탭에서 자체 로그인을 시도한다")
    void rememberedSiteOpensFields() {
        siteRow(0, LoginMethod.site());
        JudgeSlot.Result start = screen(true, JudgeStage.CREDENTIALS, null, null);
        when(start.judgment().flow()).thenReturn(new LoginJudgment.Flow(false, null, false, 7));
        stuckJudged(start);
        fillReturns(LoginStep.DONE);

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);
        assertThat(judgedEntries).singleElement().satisfies(entry -> assertThat(entry.savedSiteLogin).isTrue());
        verify(fill).fillAll(any(), eq(11L));
    }


    @Test
    @DisplayName("판단이 끝을 보면 사용을 기록하고 진행 기록을 닫으며 남은 탭이 없고, 판단은 실행 안의 자식으로 돈다")
    void doneRecordsUse() {
        fillReturns(LoginStep.DONE);

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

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

        relogin.attempt(browser(OWNER), STUCK, 11L, false);

        assertThat(judgedEntries).singleElement().satisfies(entry -> assertThat(entry.child).isFalse());
    }


    @Test
    @DisplayName("판단이 틀렸다고 보면 틀린 비밀번호로, 승인 기다림이나 인증번호는 사람이 필요한 것으로 기록하고 진행 기록을 맡겨 카드가 탭을 이어받는다")
    void failuresParkEntryForCard() {
        fillReturns(LoginStep.WRONG);
        Relogin wrong = relogin.attempt(browser(OWNER), STUCK, 11L);
        assertThat(wrong.reason()).isEqualTo(SavedLoginReason.WRONG_PASSWORD);
        assertThat(wrong.tab()).isSameAs(tab);

        fillReturns(LoginStep.HUMAN);
        Relogin settled = relogin.attempt(browser(OWNER), STUCK, 12L);
        assertThat(settled.reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        assertThat(settled.step()).isEqualTo(LoginStep.HUMAN);

        fillReturns(LoginStep.CODE);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 13L).step()).isEqualTo(LoginStep.CODE);
        verify(logins, times(3)).park(any());
        verify(logins, never()).discard(any());
    }


    @Test
    @DisplayName("PR10: 비서가 알린 로그인 주소 화면이 쿠키로 이미 로그인돼 로그인 화면이 아니면 값을 풀지 않고 judged_not_login 이되, 실패로 기록하지 않는다")
    void loginUrlNotLoginIsNotRecorded() {
        stuckJudged(screen(false, null, null, null));

        Relogin result = relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L);

        assertThat(result.reason()).isEqualTo(SavedLoginReason.JUDGED_NOT_LOGIN);
        assertThat(judgedEntries).hasSize(1);
        assertThat(LoginJudging.ask(judgedEntries.getFirst(), JudgeQuestion.FIRST, "www.naver.com").loginRequested())
            .as("명시한 로그인 요청 맥락을 저장 로그인 판단에도 전한다").isTrue();
        verify(saved, never()).record(anyLong(), anyString(), any(), any());
        verify(driver, never()).open(any(), anyString());
        verify(fill, never()).fillAll(any(), any());
    }


    @Test
    @DisplayName("PR10: 비서가 알린 로그인 주소에서 새 로그인 탭으로 요청 맥락을 이어 저장한 값을 넣는다")
    void loginUrlLoginScreenUsesSavedValues() {
        when(fill.fillAll(any(), any())).thenAnswer(call -> {
            LoginEntry entry = call.getArgument(0);
            assertThat(LoginJudging.ask(entry, JudgeQuestion.FIRST, "www.naver.com").loginRequested())
                .as("새 로그인 탭에서도 비서가 요청한 로그인이라는 맥락을 보낸다").isTrue();
            return new Judged(LoginStep.DONE, form("https://www.naver.com/", 2), LoginForm.Progress.FRESH);
        });

        Relogin result = relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 12L);

        assertThat(result.done()).isTrue();
        assertThat(judgedEntries).as("판단은 화면마다 한 번이다").hasSize(1);
    }


    @Test
    @DisplayName("저장 기능과 사이트 스위치가 켜져 있으면 로그인 주소를 판단하며, 저장 줄이 없어도 카드에 보일 제공자를 찾는다")
    void worthTrying() {
        assertThat(relogin.worthTrying(OWNER, "naver.com")).isTrue();
        assertThat(relogin.worthTrying(OWNER, "coupang.com")).isTrue();

        rows.put("naver.com", new ReloginOrder.Row(false, true, null, 0));
        assertThat(relogin.worthTrying(OWNER, "naver.com")).isFalse();

        when(saved.available()).thenReturn(false);
        assertThat(relogin.worthTrying(OWNER, "coupang.com")).isFalse();
    }


    @Test
    @DisplayName("PR10: 그 사이트 줄에 저장값이나 기억한 방식이 있을 때만 그 사이트에 저장한 로그인이 있다고 보고, 다른 사이트 줄만 있으면 없다고 본다")
    void siteSaved() {
        assertThat(relogin.siteSaved(OWNER, "naver.com")).isTrue();
        assertThat(relogin.siteSaved(OWNER, "coupang.com")).as("다른 사이트 줄만 있다").isFalse();

        rows.put("coupang.com", new ReloginOrder.Row(true, false, null, 0));
        assertThat(relogin.siteSaved(OWNER, "coupang.com")).as("값도 방식도 없는 줄").isFalse();

        rows.put("coupang.com", new ReloginOrder.Row(true, false, LoginMethod.site(), 0));
        assertThat(relogin.siteSaved(OWNER, "coupang.com")).isTrue();
    }


    @Test
    @DisplayName("경계는 맞는데 판단이 로그인 화면이 아니라고 보면 값을 풀지 않고 judged_not_login 을 기록하며 알리지 않는다")
    void judgedNotLoginIsRecordedWithoutAlert() {
        stuckJudged(screen(false, null, null, null));

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.reason()).isEqualTo(SavedLoginReason.JUDGED_NOT_LOGIN);
        assertThat(result.alert()).isFalse();
        assertThat(result.tab()).isNull();
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN);
        verify(saved, never()).markAttempt(any(), any());
        verify(driver, never()).open(any(), anyString());
        verify(fill, never()).fillAll(any(), any());
    }


    @Test
    @DisplayName("멈춘 탭의 판단이 실패하거나 인증번호, 승인, 보안문자 화면이거나 아이디 칸과 함께 보안문자가 있으면 값을 풀지 않고 기록 없이 카드로 간다")
    void judgeFailureOrHumanStepsSkip() {
        stuckJudged(null);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        for (JudgeStage stage : List.of(JudgeStage.CODE, JudgeStage.APPROVAL, JudgeStage.CAPTCHA, JudgeStage.HUMAN)) {
            stuckJudged(screen(true, stage, null, null));
            assertThat(relogin.attempt(browser(OWNER), STUCK, null).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        }
        // 아이디, 비밀번호 칸과 함께 보안문자가 있어도 사람이 풀 화면이다
        JudgeSlot.Result withCaptcha = screen(true, JudgeStage.CREDENTIALS, 3, 4);
        when(withCaptcha.judgment().captcha()).thenReturn(new LoginJudgment.Captcha(5, 6, null));
        stuckJudged(withCaptcha);
        assertThat(relogin.attempt(browser(OWNER), STUCK, null).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(driver, never()).open(any(), anyString());
        verify(saved, never()).record(any(), any(), any(), any());
        verify(saved, never()).markAttempt(any(), any());
    }


    @Test
    @DisplayName("같은 주소로 새로 연 로그인 탭이 제출 전부터 로그인 화면이 아니면 실패로 기록하지 않고 로그인 탭을 결과에 남긴다")
    void freshTabWithoutLoginScreen() {
        when(fill.fillAll(any(), any())).thenReturn(new Judged(LoginStep.NOT_LOGIN, null, LoginForm.Progress.FRESH, false));

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.NO_LOGIN_SCREEN);
        assertThat(result.reason()).isNull();
        assertThat(result.tab()).isSameAs(tab);
        verify(fill, never()).result(any(), any(), any());
        verify(logins).park(any());
    }


    @Test
    @DisplayName("기억한 간편 로그인 방식이 있으면 판단을 넘겨 같은 제공자의 단추를 누르게 하고, 제공자 등록 도메인 없는 옛 방식은 그 글을 판단 맥락에 준다")
    void rememberedMethodGoesToProviders() {
        siteRow(0, LoginMethod.provider("카카오로 로그인", "카카오", List.of()).confirmedByUser());
        stuckJudged(withProviders(new String[] {"카카오로 로그인", "kakao.com"}));
        when(providers.attempt(any(), eq(STUCK), any(), any())).thenReturn(Relogin.skipped("naver.com"));

        relogin.attempt(browser(OWNER), STUCK, 11L);

        verify(providers).attempt(any(), eq(STUCK), argThat(option -> option.label().equals("카카오로 로그인")), any());
        assertThat(judgedEntries).singleElement().satisfies(entry -> assertThat(entry.remembered).isEqualTo("카카오로 로그인"));
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("설정이 꺼졌거나 줄이 없거나 사람이 가져갔거나 로그인 카드가 로그인 탭을 쥐면 시도하지 않고 기록도 없다")
    void skipsWithoutRecord() {
        when(saved.available()).thenReturn(false);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(saved.available()).thenReturn(true);

        when(humans.taken(OWNER)).thenReturn(true);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(humans.taken(OWNER)).thenReturn(false);

        when(loginHold.held(OWNER)).thenReturn(true);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        when(loginHold.held(OWNER)).thenReturn(false);

        assertThat(gate.enterCard(OWNER)).isTrue();
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        gate.leaveCard(OWNER);

        rows.clear();
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(driver, never()).open(any(), anyString());
        verify(saved, never()).record(any(), any(), any(), any());
        verify(saved, never()).markAttempt(any(), any());
    }


    @Test
    @DisplayName("최근 1시간 시도가 3번이거나 같은 실행에서 이미 시도했으면 시도하지 않고 상한 걸림을 기록하며 시도 수에 넣지 않는다")
    void rateLimited() {
        fillReturns(LoginStep.DONE);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).done()).isTrue();

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        siteRow(3, null);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 12L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(saved, times(2)).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
        verify(saved, times(1)).markAttempt(OWNER, "naver.com");
        verify(driver, times(1)).open(browser(OWNER), STUCK);

        // 1시간이 지나 시도 수가 줄면 다른 실행에서 다시 된다
        siteRow(2, null);
        assertThat(relogin.attempt(browser(OWNER), STUCK, 13L).done()).isTrue();
    }


    @Test
    @DisplayName("https 가 아니면 판단과 상관없이 막고 알리고, 공개 웹이 아닌 주소는 막되 알리지 않으며, 같은 등록 도메인의 다른 호스트는 막지 않는다")
    void blocksAndAlerts() {
        fillReturns(LoginStep.DONE);
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form("https://m.naver.com/login", 1, "username", "password")));
        assertThat(relogin.attempt(browser(OWNER), STUCK, 10L).done()).isTrue();
        verify(saved, never()).record(anyLong(), anyString(), eq(SavedLoginEvent.BLOCKED), any());
        judgedEntries.clear();
        Mockito.clearInvocations(driver);

        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form("http://nid.naver.com/nidlogin.login", 1, "username", "password")));
        Relogin other = relogin.attempt(browser(OWNER), STUCK, 12L);
        assertThat(other.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(other.alert()).isTrue();
        assertThat(other.reason()).isEqualTo(SavedLoginReason.NOT_LOGIN_PAGE);
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);

        rows.put("office.internal", rows.get("naver.com"));
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form("https://office.internal/login", 1, "username", "password")));
        Relogin site = relogin.attempt(browser(OWNER), STUCK, 13L);
        assertThat(site.reason()).isEqualTo(SavedLoginReason.NOT_LOGIN_PAGE);
        assertThat(site.alert()).isFalse();
        verify(driver, never()).open(any(), anyString());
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
            Future<Relogin> first = pool.submit(() -> relogin.attempt(browser(OWNER), STUCK, 11L));
            assertThat(inFill.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(gate.relogging(OWNER)).isTrue();
            assertThat(gate.enterCard(OWNER)).isFalse();
            Future<Relogin> second = pool.submit(() -> relogin.attempt(browser(OWNER), STUCK, 12L));
            assertThat(joining.await(5, TimeUnit.SECONDS)).isTrue();
            finish.countDown();

            assertThat(first.get(5, TimeUnit.SECONDS).done()).isTrue();
            Relogin joined = second.get(5, TimeUnit.SECONDS);
            assertThat(joined.done()).isTrue();
            assertThat(joined.tab()).isNull();
            verify(driver, times(1)).open(browser(OWNER), STUCK);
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
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(moved));

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(result.alert()).isTrue();
        verify(fill, never()).fillAll(any(), any());
        verify(logins).discard(any());
    }


    @Test
    @DisplayName("넣는 도중 예외가 나면 진행 기록을 닫고 시간 초과로 기록한다")
    void fillFailureDiscards() {
        when(fill.fillAll(any(), any())).thenThrow(new IllegalStateException("cdp"));

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.reason()).isEqualTo(SavedLoginReason.TIMEOUT);
        assertThat(result.tab()).isNull();
        verify(logins).discard(any());
        verify(fill).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
    }


    @Test
    @DisplayName("자리를 잡기 전에 읽은 시도 수가 그사이 상한에 닿았으면 자리를 잡은 뒤 다시 읽어 시도하지 않는다")
    void rereadsTargetAfterSeat() {
        ReloginOrder.Row before = new ReloginOrder.Row(true, true, null, 2);
        ReloginOrder.Row after = new ReloginOrder.Row(true, false, null, 3);
        when(saved.rows(eq(OWNER), any())).thenReturn(Map.of("naver.com", before), Map.of("naver.com", after));

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
        verify(driver, never()).open(any(), anyString());
    }


    /** 제공자 시도가 돌려줄 결과다. 시도를 세는 줄을 부른 뒤 그 결과를 돌려준다. */
    private void providerReturns(ReloginTry.Result kind, LoginStep step) {
        doAnswer(call -> {
            ((Runnable)call.getArgument(3)).run();
            LoginMethod.Option option = call.getArgument(2);
            boolean done = kind == ReloginTry.Result.DONE;
            Relogin result = new Relogin(done ? ReloginOutcome.DONE : ReloginOutcome.FAILED, done ? null : SavedLoginReason.NEEDS_HUMAN, false,
                "naver.com", step, null, done ? null : tab);
            return result.tried(new ReloginTry(option.site(), option.name(), kind));
        }).when(providers).attempt(any(), eq(STUCK), any(), any());
    }


    @Test
    @DisplayName("사이트에 기억한 방식이 없으면 다른 사이트에 저장한 Google 단추를 누르지 않고 로그인 카드로 간다")
    void savedProviderWithoutSiteRow() {
        rows.clear();
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}, new String[] {"카카오로 계속", "kakao.com"}));
        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);
        Relogin fromLoginUrl = relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(fromLoginUrl.outcome()).isEqualTo(ReloginOutcome.PROVIDER_CHOICE);
        assertThat(fromLoginUrl.tries()).isEmpty();
        verify(providers, never()).attempt(any(), any(), any(), any());
        verify(saved, never()).markAttempt(any(), any());
    }


    @Test
    @DisplayName("사이트 자체 아이디가 틀려도 그 사이트에서 고른 적 없는 제공자를 시도하지 않고 카드로 간다")
    void wrongSiteValuesDoNotTryUnchosenProvider() {
        siteRow(0, LoginMethod.site());
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}));
        fillReturns(LoginStep.WRONG);
        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.done()).isFalse();
        assertThat(result.tab()).isSameAs(tab);
        assertThat(result.tries()).extracting(ReloginTry::provider, ReloginTry::result).containsExactly(
            tuple(null, ReloginTry.Result.NEXT));
        verify(providers, never()).attempt(any(), any(), any(), any());
        verify(saved).markAttempt(OWNER, "naver.com");
    }


    @Test
    @DisplayName("사이트가 자체 아이디를 거부하면 기억하지 않은 제공자는 누르지 않는다")
    void rejectedDoesNotTryUnchosenProvider() {
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}));
        when(fill.result(eq(OWNER), eq("naver.com"), any())).thenAnswer(call -> switch (call.<Judged>getArgument(2).step()) {
            case REJECTED -> SavedLoginReason.SITE_REJECTED;
            default -> SavedLoginReason.NEEDS_HUMAN;
        });
        for (LoginStep step : List.of(LoginStep.REJECTED)) {
            siteRow(0, LoginMethod.site());
            rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
            fillReturns(step);

            Relogin result = relogin.attempt(browser(OWNER), STUCK, null);

            assertThat(result.done()).as(step.name()).isFalse();
            assertThat(result.tries()).as(step.name()).extracting(ReloginTry::provider, ReloginTry::result).containsExactly(
                tuple(null, ReloginTry.Result.NEXT));
        }
        verify(providers, never()).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("사람이 할 단계(승인 기다림, 인증번호)나 동의, 계정 고르기에서 멈추면 다른 방식으로 넘어가지 않고 카드가 그 탭을 이어받는다")
    void humanStepStops() {
        siteRow(0, LoginMethod.site());
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}));
        for (LoginStep step : List.of(LoginStep.HUMAN, LoginStep.CODE, LoginStep.UNKNOWN)) {
            fillReturns(step);

            Relogin result = relogin.attempt(browser(OWNER), STUCK, (long)step.ordinal() + 20);

            assertThat(result.tab()).as(step.name()).isSameAs(tab);
            assertThat(result.tries()).as(step.name()).singleElement().extracting(ReloginTry::result).isEqualTo(ReloginTry.Result.STOP);
        }
        verify(providers, never()).attempt(any(), any(), any(), any());
        verify(logins, never()).dispose(any(), any());
    }


    @Test
    @DisplayName("최근 시도가 2번인 사이트 줄에서는 방식이 여럿이어도 한 번만 해 보고 상한 걸림을 기록한다")
    void hourlyLimitIsCheckedBeforeEachWay() {
        rows.put("naver.com", new ReloginOrder.Row(true, true, LoginMethod.provider("Google로 계속", "Google", "google.com", List.of()).confirmedByUser(), 2));
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}));
        providerReturns(ReloginTry.Result.NEXT, LoginStep.WRONG);

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.tries()).hasSize(1);
        verify(providers).attempt(any(), any(), any(), any());
        verify(driver, never()).open(any(), anyString());
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
    }


    @Test
    @DisplayName("승인한 실행이 띄운 자기 로그인 카드의 사람 차지만 있으면 저장 로그인으로 다시 해 본다")
    void ownLoginCardDoesNotBlock() {
        fillReturns(LoginStep.DONE);
        when(humans.human(OWNER)).thenReturn(true);
        when(humans.taken(OWNER)).thenReturn(false);

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.DONE);
    }


    @Test
    @DisplayName("방식 사이에 사람이 브라우저를 가져가면 남은 방식을 하지 않고, 그때까지의 시도가 남은 결과를 돌려준다")
    void personTakesBetweenWays() {
        rows.put("naver.com", new ReloginOrder.Row(true, true, LoginMethod.provider("Google로 계속", "Google", "google.com", List.of()).confirmedByUser(), 0));
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}));
        providerReturns(ReloginTry.Result.NEXT, LoginStep.WRONG);
        // 시작 확인, 자리 잡기, 첫 방식 앞에서는 쥐지 않았고 둘째 방식 앞에서 쥐었다
        when(humans.taken(OWNER)).thenReturn(false, false, false, true);

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.done()).isFalse();
        assertThat(result.tab()).isNull();
        assertThat(result.tries()).singleElement().extracting(ReloginTry::result).isEqualTo(ReloginTry.Result.NEXT);
        verify(providers).attempt(any(), any(), any(), any());
        verify(driver, never()).open(any(), anyString());
        verify(logins).dispose(browser(OWNER), tab);
    }


    @Test
    @DisplayName("사이트 스위치가 꺼졌으면 저장한 제공자가 있어도 판단하지 않고 카드로 간다")
    void siteSwitchOffSkips() {
        rows.put("naver.com", new ReloginOrder.Row(false, true, LoginMethod.site(), 0));
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));

        assertThat(relogin.attempt(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        assertThat(judgedEntries).isEmpty();
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("시도 목록에는 값과 주소가 없다")
    void triesCarryNoValues() {
        siteRow(0, LoginMethod.site());
        fillReturns(LoginStep.DONE);

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.tries()).singleElement().satisfies(each -> {
            assertThat(each.provider()).isNull();
            assertThat(String.valueOf(each)).doesNotContain("nid.naver.com", "http");
        });
    }


    @Test
    @DisplayName("저장한 적 없는 사이트의 http 로그인 화면은 다른 사이트의 저장 로그인이 있어도 막은 꺼내기로 알리지 않고 기록 없이 카드로 간다")
    void unsavedSiteBoundaryDoesNotAlert() {
        rows.clear();
        rows.put("google.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0));
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form("http://nid.naver.com/nidlogin.login", 1, "username", "password")));

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(result.alert()).isFalse();
        verify(saved, never()).record(any(), any(), any(), any());
        assertThat(judgedEntries).isEmpty();
    }


    @Test
    @DisplayName("기억한 간편 로그인이 실패하고 사이트 자체 아이디로 끝나면 사이트 줄의 방식을 사이트 아이디로 바꾼다")
    void siteValuesDoneReplacesRememberedProvider() {
        rows.put("naver.com", new ReloginOrder.Row(true, true, LoginMethod.provider("Google로 계속", "Google", "google.com", List.of()).confirmedByUser(), 0));
        stuckJudged(withProviders(new String[] {"Google로 계속", "google.com"}));
        providerReturns(ReloginTry.Result.NEXT, LoginStep.WRONG);
        fillReturns(LoginStep.DONE);

        Relogin result = relogin.attempt(browser(OWNER), STUCK, 11L);

        assertThat(result.done()).isTrue();
        verify(saved).setMethod(OWNER, "naver.com", "SITE");
    }


    @Test
    @DisplayName("비서가 알린 화면에 로그인 입구만 있고 저장한 로그인이 없으면 값을 풀지 않고 입구라고 알린다")
    void entranceWithoutSavedLogin() {
        rows.clear();
        LoginJudgment entrance = new LoginJudgment(true, JudgeStage.CREDENTIALS, null, null, null, List.of(), null, List.of(), List.of(), null, false,
            List.of(new LoginJudgment.Button(3, ButtonUse.CONTINUE)), null, null, null, List.of(), false, null, null, null, null, null, null, null,
            new LoginJudgment.Flow(false, null, false, 3));
        stuckJudged(new JudgeSlot.Result(entrance, mock(LoginScreenDigest.class), Instant.parse("2026-12-02T00:00:00Z")));

        assertThat(relogin.attemptAtLoginUrl(browser(OWNER), STUCK, 11L).outcome()).isEqualTo(ReloginOutcome.LOGIN_ENTRANCE);

        verify(driver, never()).open(any(), anyString());
        verify(fill, never()).fillAll(any(), any());
    }


    @Test
    @DisplayName("비서가 알린 화면이 로그인됐다는 근거 없는 공개 화면이면 이미 로그인됐다고 하지 않고 열지 못했다고 알리며 실패로 기록하지 않는다")
    void unopenedLoginRequest() {
        stuckJudged(new JudgeSlot.Result(LoginJudgment.notLogin(), mock(LoginScreenDigest.class), Instant.parse("2026-12-02T00:00:00Z")));

        Relogin result = relogin.attemptRequested(browser(OWNER), STUCK, 11L);

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);
        assertThat(result.reason()).isNull();
        verify(saved, never()).record(anyLong(), anyString(), any(), any());
    }
}
