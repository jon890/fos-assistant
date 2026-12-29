package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardTick;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 카드에서 값을 넣거나 누르면 카드가 한 줄({@code WORKING})로 접히고, 서버의 뒤 따라가기가 웹의 읽기와 상관없이 끝이나 사람이 할 단계를 정하는지 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR11 접힌 줄과 서버 단계」, 스펙 REQ37). 운전기, 판단, 저장은 대역이다.
 */
@DisplayName("접힌 로그인 카드의 뒤 따라가기")
class LoginCardFollowTest {

    private static final Long OWNER = 7L;
    private static final Long ORIGIN = 41L;
    private static final String STUCK = "STUCK";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Fw3";
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    private static final String CODE_ANSWER = "{\"login\": true, \"stage\": \"code\", \"code\": 1}";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    private final List<String> dialogWatch = new ArrayList<>();
    private final JudgeDoubles judge = new JudgeDoubles();
    private final List<String> savedValues = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-12T00:00:00Z");
    private BrowserLogins logins;
    private LoginFill fill;
    private LoginCardFollow follow;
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


    private static LoginForm.Progress submitted(LoginStep step) {
        return new LoginForm.Progress("nid.naver.com", Optional.of(step), 1, Set.of("username", "password"), false);
    }


    /** 인증번호 칸 하나가 있는 같은 문서의 화면 요약이다. */
    private static LoginScreenDigest codeScreen(double origin) {
        return new LoginScreenDigest(LOGIN, "로그인", origin, List.of(new LoginScreenDigest.Text(0, "인증번호를 넣어 주세요")),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호")), List.of());
    }


    @BeforeEach
    void setUp() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, clock);
        LoginJudging judging = judge.judging(elements, cards, clock);
        fill = spy(judge.fill(driver, judging));
        logins = new BrowserLogins(driver, judging, fill, watcher, mock(LoginKeepRecords.class), cards, BrowserLoginsTest.passthroughSteps(),
            clock);
        follow = new LoginCardFollow(logins, JudgeDoubles.NOW);
        tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
        });
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(LOGIN, 1, "username", "password")));
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(browser(OWNER)), eq("nid.naver.com"), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
        when(driver.resumeWork(any(), any())).thenReturn(true);
        when(watcher.dialogs(eq(browser(OWNER)), any(), any(), any())).thenAnswer(call -> {
            dialogWatch.add("started");
            return (Runnable)() -> dialogWatch.add("stopped");
        });
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            LoginCredentials credentials = call.getArgument(3);
            savedValues.add(new String(credentials.username(), StandardCharsets.UTF_8));
            credentials.wipe();
            return SaveOutcome.SAVED;
        });
    }


    /** 아이디와 비밀번호를 넣어 인증번호 화면으로 바뀐 접힌 카드의 넘기기다. */
    private UUID collapsedOnCode() {
        UUID key = UUID.randomUUID();
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS), true));
        LoginCardState state = logins.submit(browser(OWNER), key, STUCK, entered);
        assertThat(state.step()).isEqualTo(LoginStep.WORKING);
        return key;
    }


    @Test
    @DisplayName("값을 넣고 제출하면 응답은 누른 종류(credentials)의 WORKING 이고 칸과 값이 없으며, 접힌 동안의 카드 읽기는 화면을 다시 읽지 않고 WORKING 이다")
    void submitCollapsesAndViewStaysWorking() {
        UUID key = UUID.randomUUID();
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS), true));

        LoginCardState state = logins.submit(browser(OWNER), key, STUCK, entered);
        clearInvocations(driver);
        LoginCardState viewed = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(state.step()).isEqualTo(LoginStep.WORKING);
        assertThat(state.working()).isEqualTo(LoginCardMarks.CREDENTIALS);
        assertThat(state.fields()).isEmpty();
        assertThat(state.toString()).doesNotContain(SECRET).doesNotContain(USER);
        assertThat(viewed.step()).isEqualTo(LoginStep.WORKING);
        verify(driver, never()).judge(any(), any(), any());
    }


    @Test
    @DisplayName("값을 내 접힌 동안만 진행 중인 로그인이고, 사람이 할 단계로 펼쳐지거나 다른 사용자가 보면 진행 중이 아니다")
    void inProgressOnlyWhileCollapsed() {
        CardLoginFinish finish = new CardLoginFinish(logins, mock(LoginJudging.class));
        UUID key = collapsedOnCode();

        assertThat(finish.inProgress(browser(OWNER), key)).isTrue();
        assertThat(finish.inProgress(browser(OWNER + 1), key)).isFalse();

        follow.giveUp(browser(OWNER), key);
        assertThat(finish.inProgress(browser(OWNER), key)).isFalse();
    }


    @Test
    @DisplayName("접힌 동안 같은 넘기기의 다른 누르기(값 넣기, 원격 화면)는 BROWSER_LOGIN_BUSY 로 거절한다")
    void otherPressesAreBusyWhileWorking() {
        UUID key = collapsedOnCode();

        assertThatThrownBy(() -> logins.submit(browser(OWNER), key, STUCK, values("code", "123456"))).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThatThrownBy(() -> logins.screen(browser(OWNER), key, STUCK)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
    }


    @Test
    @DisplayName("따라가기가 사람이 할 단계(인증번호)를 보면 누른 종류를 지우고 그 단계로 펼치며, 그 뒤 카드 읽기는 그 단계이고 다음 누르기를 받는다")
    void humanStepReopens() {
        UUID key = collapsedOnCode();
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.CODE, form("https://nid.naver.com/2fa", 2, "code"), submitted(LoginStep.CREDENTIALS)));

        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
        assertThat(seen.state().fields()).containsExactly("code");
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().pressedKind).isNull();
        assertThat(logins.view(browser(OWNER), key, STUCK).step()).isEqualTo(LoginStep.CODE);
        assertThat(follow.tick(browser(OWNER), key).kind()).as("펼친 뒤에는 더 따라가지 않는다").isEqualTo(LoginCardTick.Kind.GONE);
    }


    @Test
    @DisplayName("웹이 읽지 않아도 따라가기가 끝을 보면 저장하고 DONE 이며 알림 없이 끝을 알린다")
    void followFinishesWithoutView() {
        UUID key = collapsedOnCode();
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        // 접은 요청의 카드가 판단 중이었던 것과 같다. 따라가기가 화면을 다시 읽어 끝을 본다
        entry.folded = null;
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.naver.com/", 3), submitted(LoginStep.CODE)));

        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(seen.state().step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER);
        assertThat(entry.pressedKind).isNull();
    }


    @Test
    @DisplayName("브라우저 확인 창은 누르기 동안만 받는다. 값을 넣기 직전에 받기 시작해 접힌 동안 이어지고, 다시 펼치면 멈춘다")
    void dialogsAreWatchedOnlyWhileWorking() {
        UUID key = collapsedOnCode();
        assertThat(dialogWatch).containsExactly("started");

        follow.tick(browser(OWNER), key);

        assertThat(dialogWatch).containsExactly("started", "stopped");
    }


    @Test
    @DisplayName("누른 지 120초가 지나도 정해지지 않으면 끝인지 모르므로 큰 화면 단추의 UNKNOWN 으로 펼치고, 다음 카드 읽기는 화면을 다시 판단한다")
    void stallsAfterLimit() {
        UUID key = collapsedOnCode();
        now = now.plus(LoginCardFollow.LIMIT);

        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(seen.state().approval()).isNull();
        assertThat(seen.state().screen()).isEqualTo(LoginCardState.PRIMARY);
        clearInvocations(driver);
        when(driver.judge(any(), any(), any())).thenReturn(new Judged(LoginStep.UNKNOWN, null, LoginForm.Progress.FRESH));
        assertThat(logins.view(browser(OWNER), key, STUCK).step()).isEqualTo(LoginStep.UNKNOWN);
        // 상한에 닿아도 끝으로 보지 않고, 펼친 뒤의 읽기는 다시 판단한다(flow.md 「로그인 고리」 의 경로 표)
        verify(driver).judge(any(), any(), any());
    }


    @Test
    @DisplayName("따라가기가 예상 밖 예외로 멈추면 접힌 카드를 큰 화면 단추의 UNKNOWN 으로 펼쳐 바쁨으로 남기지 않는다")
    void giveUpReopensCard() {
        UUID key = collapsedOnCode();

        follow.giveUp(browser(OWNER), key);

        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        assertThat(entry.pressedKind).isNull();
        when(driver.judge(any(), any(), any())).thenReturn(new Judged(LoginStep.UNKNOWN, null, LoginForm.Progress.FRESH));
        LoginCardState viewed = logins.view(browser(OWNER), key, STUCK);
        assertThat(viewed.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(viewed.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("같은 문서에 머무는 화면은 인증번호를 넣은 뒤 요약이 그대로여도 앞 차례의 CODE 판단을 쓰지 않고 새로 판단한다")
    void sameScreenIsJudgedAgainAfterPress() {
        UUID key = UUID.randomUUID();
        // 웹이 카드를 처음 읽어 판단할 실행을 정한다
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(codeScreen(5)));
        judge.answer.set(CODE_ANSWER);
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CODE, form(LOGIN, 5, "code"), submitted(LoginStep.CREDENTIALS), true));
        LoginCardState first = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, entered, ORIGIN));
        int before = judge.runs.size();

        LoginValues code = values("code", "123456");
        // 판단이 고른 칸에 넣는 길(LoginFill)은 운전기의 탭 작업으로 넣는다. 넣고 제출한 판정을 돌려주게 한다
        doReturn(Optional.of(new Judged(LoginStep.CODE, form(LOGIN, 5, "code"), submitted(LoginStep.CODE), true))).when(fill).fill(any(), eq(code));
        LoginCardState pressed = logins.submit(browser(OWNER), key, STUCK, code, ORIGIN);

        assertThat(first.step()).isEqualTo(LoginStep.CODE);
        assertThat(pressed.step()).isEqualTo(LoginStep.WORKING);
        assertThat(pressed.working()).isEqualTo(LoginCardMarks.CODE);
        assertThat(judge.runs).as("같은 요약도 누른 뒤에는 새 차례로 다시 판단한다").hasSize(before + 1);
    }


    @Test
    @DisplayName("따라가기는 화면이 1초 그대로이기를 기다리지 않고 지금 화면을 판단해 그 단계로 펼치며, 펼치기 전의 카드 읽기는 접힌 줄이다")
    void judgesCurrentScreenWithoutWaiting() {
        UUID key = collapsedOnCode();
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judgeOrigin = ORIGIN;
        entry.folded = null;
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CODE, form(LOGIN, 7, "code"), submitted(LoginStep.CREDENTIALS)));
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(codeScreen(7)));
        judge.answer.set(CODE_ANSWER);

        LoginStep viewed = logins.view(browser(OWNER), key, STUCK).step();
        LoginCardTick reopened = follow.tick(browser(OWNER), key);

        assertThat(viewed).as("따라가기가 펼치기 전의 카드 읽기는 접힌 줄이다").isEqualTo(LoginStep.WORKING);
        assertThat(reopened.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(reopened.state().step()).isEqualTo(LoginStep.CODE);
    }


    @Test
    @DisplayName("누른 뒤 판단이 실패하면 끝인지 모르므로 큰 화면 단추의 UNKNOWN 으로 펼치고, 처음 화면의 판단 실패는 지금처럼 UNKNOWN 이다")
    void judgmentFailureAfterPressSettles() {
        UUID first = UUID.randomUUID();
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(codeScreen(1)));
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(codeScreen(5)));
        judge.answer.set(null);
        logins.view(browser(OWNER), first, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        assertThat(logins.view(browser(OWNER), first, STUCK, ORIGIN).step()).isEqualTo(LoginStep.UNKNOWN);

        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CODE, form(LOGIN, 5, "code"), submitted(LoginStep.CREDENTIALS), true));
        LoginCardState reopened = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, entered, ORIGIN));

        assertThat(reopened.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(reopened.approval()).isNull();
        assertThat(reopened.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("보낸 아이디와 비밀번호를 사이트에 넣지 못하면 카드를 접지 않고 칸과 '넣지 못함' 안내, 큰 화면 단추를 보이며, 다음 읽기에도 안내가 남는다")
    void unfilledDoesNotCollapse() {
        UUID key = UUID.randomUUID();
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 1, "username", "password"), LoginForm.Progress.FRESH));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 1, "username", "password"),
            LoginForm.Progress.FRESH));

        LoginCardState state = logins.submit(browser(OWNER), key, STUCK, entered);

        assertThat(state.step()).isNotEqualTo(LoginStep.WORKING);
        assertThat(state.notice()).isEqualTo(BrowserLogins.UNFILLED);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        assertThat(entry.pressedKind).as("접지 않았으니 뒤 따라가기도 없다").isNull();
        assertThat(dialogWatch).containsExactly("started", "stopped");
        assertThat(logins.view(browser(OWNER), key, STUCK).notice()).isEqualTo(BrowserLogins.UNFILLED);
    }


    @Test
    @DisplayName("값을 받은 요청이나 다른 요청이 잠금을 쥐고 판단하는 동안의 카드 읽기는 BROWSER_LOGIN_BUSY 대신 칸 없는 판단 중(JUDGING)이고, 사이트를 모르면 바쁨이다")
    void viewWhileSubmittingIsJudging() throws Exception {
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.site = "naver.com";
        // 칸이 필요한 단계라 마지막으로 알던 단계를 돌려줄 수 없는 때다
        entry.step = LoginStep.CREDENTIALS;
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            entry.lock.lock();
            try {
                entry.submitting = true;
                held.countDown();
                release.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                entry.submitting = false;
                entry.lock.unlock();
            }
        });
        holder.start();
        held.await();
        try {
            LoginCardState viewed = logins.view(browser(OWNER), key, STUCK, ORIGIN);

            assertThat(viewed.step()).isEqualTo(LoginStep.JUDGING);
            assertThat(viewed.fields()).isEmpty();
            entry.submitting = false;
            assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).as("값을 받은 요청이 아닌 잠금도 사람이 넣을 단계면 바쁨 대신 판단 중이다(카드를 만드는 사이)")
                .isEqualTo(LoginStep.JUDGING);
            entry.site = null;
            assertThatThrownBy(() -> logins.view(browser(OWNER), key, STUCK, ORIGIN)).as("사이트를 아직 모르면 그대로 바쁨이다")
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        } finally {
            release.countDown();
            holder.join();
        }
    }


    @Test
    @DisplayName("같은 문서에 머무는 사이트에서 두 번째로 넣고 제출해 다시 틀리거나(WRONG) 인증번호 단계(CODE)면 제출 진행이 그대로여도 알림과 함께 다시 연다")
    void sameDocumentResubmitReopens() {
        for (LoginStep step : List.of(LoginStep.WRONG, LoginStep.CODE)) {
            UUID key = UUID.randomUUID();
            LoginForm screen = step == LoginStep.CODE ? form(LOGIN, 1, "code") : form(LOGIN, 1, "username", "password");
            Judged result = new Judged(step, screen, submitted(LoginStep.CREDENTIALS), true);
            when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any())).thenReturn(result);
            // 판단이 고른 칸에 넣는 길도 같은 문서에 넣고 제출한 판정을 돌려준다
            doReturn(Optional.of(result)).when(fill).fill(any(), any());

            for (int round = 0; round < 2; round++) {
                LoginCardState state = logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET));
                assertThat(state.step()).as("%s %d번째 제출", step, round + 1).isEqualTo(LoginStep.WORKING);
                LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
                entry.folded = new LoginCardState("naver.com", "네이버", step, screen.cardFields(step), null, null);

                LoginCardTick seen = follow.tick(browser(OWNER), key);

                assertThat(seen.kind()).as("%s %d번째 제출", step, round + 1).isEqualTo(LoginCardTick.Kind.REOPENED);
            }
        }
    }


    @Test
    @DisplayName("값을 넣지 못한 안내는 원격 화면을 열면 지운다")
    void unfilledClearsWhenScreenOpens() {
        UUID key = UUID.randomUUID();
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 1, "username", "password"), LoginForm.Progress.FRESH));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 1, "username", "password"),
            LoginForm.Progress.FRESH));
        assertThat(logins.submit(browser(OWNER), key, STUCK, entered).notice()).isEqualTo(BrowserLogins.UNFILLED);

        logins.screen(browser(OWNER), key, STUCK);

        assertThat(logins.entry(browser(OWNER), key).orElseThrow().unfilled).isFalse();
    }


    private static final String HOME = "https://www.naver.com/";

    /** 판단을 뒤에서 돌리는 일이다. 실제처럼 부른 읽기가 끝난 뒤에 돈다. */
    private final List<Runnable> later = new ArrayList<>();
    /** 판단이 돌 때마다 올라가는 화면 글의 차례다. 판단하는 동안 배너 글이 바뀌는 화면이다. */
    private int banner;


    /** 끼워진 화면 다섯이 있고 판단하는 동안 글이 바뀌는 로그인 뒤 화면이다. */
    private LoginScreenDigest churning(List<LoginScreenDigest.Element> elements) {
        String text = "광고 " + "가".repeat(banner + 1);
        List<LoginScreenDigest.Inner> ads = IntStream.range(0, 5)
            .mapToObj(i -> new LoginScreenDigest.Inner(i + 1, "ad" + i, "https://ad.example.net/" + i, 10 + banner)).toList();
        return new LoginScreenDigest(HOME, "홈", 3, List.of(new LoginScreenDigest.Text(0, text)), elements, List.of(), ads);
    }


    /** 뒤에서 도는 판단을 미루는 일 처리기로 다시 만들고, 아이디와 비밀번호를 낸 접힌 카드를 둔다. */
    private UUID collapsedOnChurningScreen(String answer, LoginForm after, List<LoginScreenDigest.Element> found) {
        return collapsedWithJudge(() -> Optional.of(answer), after, () -> churning(found));
    }


    /** 판단의 답과 화면 요약을 부를 때마다 정하는 접힌 카드다. 판단은 뒤에서 도는 일이라 따라가기 읽기 사이에 돈다. */
    private UUID collapsedWithJudge(Supplier<Optional<String>> answers, LoginForm after, Supplier<LoginScreenDigest> screen) {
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
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, clock);
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            banner++;
            return answers.get();
        }), cards, deferred, JudgeDoubles.accountPicks(), driver, clock);
        logins = new BrowserLogins(driver, judging, judge.fill(driver, judging), watcher, mock(LoginKeepRecords.class), cards,
            BrowserLoginsTest.passthroughSteps(), clock);
        follow = new LoginCardFollow(logins, JudgeDoubles.NOW);
        UUID key = UUID.randomUUID();
        LoginValues entered = values("username", USER, "password", SECRET);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.UNKNOWN, after, submitted(LoginStep.CREDENTIALS), true));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, after, submitted(LoginStep.CREDENTIALS)));
        when(driver.inspect(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(after));
        when(elements.digest(browser(OWNER), "LOGIN1")).thenAnswer(call -> Optional.of(screen.get()));
        assertThat(logins.submit(browser(OWNER), key, STUCK, entered, ORIGIN).step()).isEqualTo(LoginStep.WORKING);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.judgeOrigin = ORIGIN;
        entry.folded = null;
        return key;
    }


    /** 1초 간격의 따라가기를 몇 번 돈다. 미뤄 둔 판단은 읽기 사이에 돈다. 마지막으로 본 것을 돌려준다. */
    private LoginCardTick followSeconds(UUID key, int seconds) {
        LoginCardTick seen = null;
        for (int i = 0; i < seconds; i++) {
            seen = follow.tick(browser(OWNER), key);
            if (seen.kind() != LoginCardTick.Kind.WAIT) {
                return seen;
            }
            now = now.plusSeconds(2);
            List<Runnable> due = List.copyOf(later);
            later.clear();
            due.forEach(Runnable::run);
        }
        return seen;
    }


    @Test
    @DisplayName("판단하는 동안 글이 계속 바뀌는 화면(끼워진 화면 5개)에서도 따라가기가 끝이라는 판단을 적용해 저장하고 끝낸다")
    void churningScreenFinishes() {
        UUID key = collapsedOnChurningScreen("{\"login\": false, \"done\": true}", form(HOME, 3), List.of());

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(savedValues).containsExactly(USER);
    }


    @Test
    @DisplayName("따라가기는 모델의 답을 기다리는 동안 로그인 잠금을 쥐지 않아 그만두기가 멈추지 않는다")
    void followDoesNotHoldLockWhileJudging() {
        UUID key = collapsedOnChurningScreen("{\"login\": false, \"done\": true}", form(HOME, 3), List.of());
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();

        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(banner).as("모델 호출은 따라가기 읽기 밖에서 돈다").isZero();
        assertThat(later).hasSize(1);
        assertThat(entry.lock.isLocked()).isFalse();
    }


    @Test
    @DisplayName("글이 바뀌는 틀린 비밀번호 화면은 끝내지 않고 다시 넣는 카드로 펼치며 저장하지 않는다")
    void churningWrongPasswordDoesNotFinish() {
        UUID key = collapsedOnChurningScreen("{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}",
            form(HOME, 3, "username", "password"), List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"),
                new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"), new LoginScreenDigest.Element(3, "button", "submit", "", "로그인")));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.WRONG);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("글이 바뀌는 추가 인증 화면은 끝내지 않고 인증번호 카드로 펼치며 저장하지 않는다")
    void churningCodeScreenDoesNotFinish() {
        UUID key = collapsedOnChurningScreen(CODE_ANSWER, form(HOME, 3, "code"),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호")));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("값을 낸 뒤 로그인하지 않은 홈으로 옮겨 가면 접힌 카드를 끝내지 않고 다시 펼치며 저장하지 않는다")
    void loggedOutHomeReopensCard() {
        UUID key = collapsedOnChurningScreen("{\"login\": false, \"done\": false}", form(HOME, 3), List.of());

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.NOT_LOGIN);
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().finished).isFalse();
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("판단이 아직 넘어가는 중이라고 답하는 화면은 끝내지 않고 저장하지 않는다")
    void churningMovingScreenDoesNotFinish() {
        UUID key = collapsedOnChurningScreen("{\"login\": false, \"moving\": true}", form(HOME, 3), List.of());

        LoginCardTick seen = followSeconds(key, 4);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("끝이라고 판단하는 사이 비밀번호 칸이 새로 뜨면 끝내지 않고 저장하지 않는다")
    void doneWithNewPasswordFieldDoesNotFinish() {
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME, 3, "password"), () -> banner == 0 ? screenAt(HOME, 3)
            : screenAt(HOME, 3, new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")));

        follow.tick(browser(OWNER), key);
        later.removeFirst().run();
        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("끝이라는 판단 뒤 다시 읽으니 문서가 바뀌었으면 끝내지 않고 저장하지 않는다")
    void doneOnReplacedDocumentDoesNotFinish() {
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME, 3), () -> screenAt(HOME, 3 + banner));

        LoginCardTick seen = followSeconds(key, 4);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(savedValues).isEmpty();
    }


    private static final String DONE_ANSWER = "{\"login\": false, \"done\": true}";
    private static final String WRONG_ANSWER = "{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}";


    private static LoginScreenDigest screenAt(String url, double origin, LoginScreenDigest.Element... found) {
        return new LoginScreenDigest(url, "화면", origin, List.of(new LoginScreenDigest.Text(0, "본문")), List.of(found), List.of());
    }


    @Test
    @DisplayName("로그인 뒤 주소에 쿼리와 # 이 있어도 끝이라는 판단을 적용해 저장하고 끝낸다")
    void doneOnAddressWithQueryFinishes() {
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME + "?from=login#top", 3), () -> screenAt(HOME, 3));

        LoginCardTick seen = followSeconds(key, 6);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(savedValues).containsExactly(USER);
    }


    @Test
    @DisplayName("로그인 뒤 화면에 처음부터 이메일 칸(뉴스레터)이 있어도 끝이라는 판단을 적용해 저장하고 끝낸다")
    void doneWithExistingEmailFieldFinishes() {
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME, 3, "username"),
            () -> screenAt(HOME, 3, new LoginScreenDigest.Element(1, "input", "email", "", "뉴스레터 이메일")));

        LoginCardTick seen = followSeconds(key, 6);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(savedValues).containsExactly(USER);
    }


    @Test
    @DisplayName("끝이라고 판단하는 사이 인증번호 칸이 새로 뜨면 끝내지 않고 저장하지 않는다")
    void doneWithNewCodeFieldDoesNotFinish() {
        String[] answer = {DONE_ANSWER};
        UUID key = collapsedWithJudge(() -> Optional.of(answer[0]), form(HOME, 3, "code"), () -> banner == 0 ? screenAt(HOME, 3)
            : screenAt(HOME, 3, new LoginScreenDigest.Element(1, "input", "text", "", "인증번호")));

        follow.tick(browser(OWNER), key);
        later.removeFirst().run();
        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("끝이라고 판단하는 사이 로그인 낱말이 없는 입력 칸이 새로 떠도 그 답을 버리고 화면을 다시 판단한다")
    void doneWithAnyNewFieldIsJudgedAgain() {
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME, 3), () -> banner == 0 ? screenAt(HOME, 3)
            : screenAt(HOME, 3, new LoginScreenDigest.Element(1, "input", "text", "", "여섯 자리")));
        follow.tick(browser(OWNER), key);
        later.removeFirst().run();

        assertThat(follow.tick(browser(OWNER), key).kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(savedValues).isEmpty();
        assertThat(followSeconds(key, 6).kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(banner).as("바뀐 화면을 다시 판단한다").isEqualTo(2);
    }


    @Test
    @DisplayName("판단이 한 번 실패하면 펼치지 않고 다시 판단해 끝낸다")
    void oneFailedJudgmentIsRetried() {
        UUID key = collapsedWithJudge(() -> banner == 1 ? Optional.empty() : Optional.of(DONE_ANSWER), form(HOME, 3), () -> screenAt(HOME, 3));

        LoginCardTick seen = followSeconds(key, 6);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
    }


    @Test
    @DisplayName("글이 바뀌는 화면에서 판단이 세 번 실패하면 큰 화면 단추로 펼치고 판단을 더 부르지 않는다")
    void threeFailedJudgmentsSettle() {
        UUID key = collapsedWithJudge(Optional::empty, form(HOME, 3), () -> churning(List.of()));

        LoginCardTick seen = followSeconds(key, 10);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(banner).isEqualTo(3);
    }


    @Test
    @DisplayName("틀린 비밀번호로 판단하는 사이 홈으로 넘어가면 그 판단을 버리고 홈 화면을 판단해 끝낸다")
    void wrongVerdictForLeftScreenIsDropped() {
        UUID key = collapsedWithJudge(() -> Optional.of(banner == 1 ? WRONG_ANSWER : DONE_ANSWER), form(HOME, 4),
            () -> banner == 0 ? screenAt(LOGIN, 3, new LoginScreenDigest.Element(1, "input", "text", "", "아이디"),
                new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"), new LoginScreenDigest.Element(3, "button", "submit", "", "로그인"))
                : screenAt(HOME, 4));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(savedValues).containsExactly(USER);
    }


    private static LoginScreenDigest.Element[] loginFields() {
        return new LoginScreenDigest.Element[] {new LoginScreenDigest.Element(1, "input", "text", "", "아이디"),
            new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"), new LoginScreenDigest.Element(3, "button", "submit", "", "로그인")};
    }


    @Test
    @DisplayName("같은 문서에서 로그인 칸이 사라지고 홈이 나온 뒤 늦게 온 틀린 비밀번호 답은 버리고 홈을 판단해 끝낸다")
    void wrongVerdictForLeftStepInSameDocumentIsDropped() {
        UUID key = collapsedWithJudge(() -> Optional.of(banner == 1 ? WRONG_ANSWER : DONE_ANSWER), form(HOME, 3),
            () -> banner == 0 ? screenAt(HOME, 3, loginFields()) : screenAt(HOME, 3));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(savedValues).containsExactly(USER);
    }


    @Test
    @DisplayName("끝이라는 답을 기다리는 사이 입력 칸 없는 휴대폰 승인 화면으로 바뀌면 끝내지 않고 저장하지 않는다")
    void doneThenApprovalScreenDoesNotFinish() {
        String approval = "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"remainingSeconds\": 100, \"buttons\": []}";
        UUID key = collapsedWithJudge(() -> Optional.of(banner == 1 ? DONE_ANSWER : approval), form(HOME, 3),
            () -> new LoginScreenDigest(HOME, "화면", 3, List.of(new LoginScreenDigest.Text(0, banner == 0 ? "본문" : "휴대폰에서 승인해 주세요")), List.of(), List.of()));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(savedValues).isEmpty();
    }


    /** 판단이 돌 때마다 안내 글(추천 검색어)이 바뀌는 검색창이다. name 과 id 가 없어 안내 글이 라벨이다. */
    private LoginScreenDigest.Element searchBox() {
        return new LoginScreenDigest.Element(9, "input", "text", "", "추천 " + "가".repeat(banner + 1));
    }


    private LoginScreenDigest withSearchBox(LoginScreenDigest.Element... found) {
        List<LoginScreenDigest.Element> elements = new ArrayList<>(List.of(found));
        elements.add(searchBox());
        return screenAt(HOME, 3, elements.toArray(LoginScreenDigest.Element[]::new));
    }


    @Test
    @DisplayName("검색창 안내 글이 계속 바뀌는 화면에서도 끝이라는 답을 적용해 저장하고 끝낸다")
    void rotatingSearchBoxDoesNotBlockDone() {
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME, 3), this::withSearchBox);

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.DONE);
        assertThat(savedValues).containsExactly(USER);
    }


    @Test
    @DisplayName("검색창 안내 글이 계속 바뀌는 틀린 비밀번호 화면은 다시 넣는 카드로 펼친다")
    void rotatingSearchBoxDoesNotBlockWrongPassword() {
        UUID key = collapsedWithJudge(() -> Optional.of(WRONG_ANSWER), form(HOME, 3, "username", "password"), () -> withSearchBox(loginFields()));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.WRONG);
    }


    @Test
    @DisplayName("검색창 안내 글이 계속 바뀌는 추가 인증 화면은 인증번호 카드로 펼친다")
    void rotatingSearchBoxDoesNotBlockCode() {
        UUID key = collapsedWithJudge(() -> Optional.of(CODE_ANSWER), form(HOME, 3, "code"),
            () -> withSearchBox(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호")));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
    }


    @Test
    @DisplayName("로그인 칸이 남은 채 인증번호 칸이 새로 뜨면 늦게 온 틀린 비밀번호 답은 버리고 인증번호 카드로 펼친다")
    void wrongVerdictAfterNewCodeFieldIsDropped() {
        LoginScreenDigest.Element otp = new LoginScreenDigest.Element(4, "input", "text", "", "인증번호");
        String code = "{\"login\": true, \"stage\": \"code\", \"code\": 4}";
        UUID key = collapsedWithJudge(() -> Optional.of(banner == 1 ? WRONG_ANSWER : code), form(HOME, 3, "code"), () -> {
            List<LoginScreenDigest.Element> found = new ArrayList<>(List.of(loginFields()));
            if (banner > 0) {
                found.add(otp);
            }
            return screenAt(HOME, 3, found.toArray(LoginScreenDigest.Element[]::new));
        });

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
    }


    @Test
    @DisplayName("화면이 달라진 채 받은 끝이라는 답은 문서가 바뀌면 다시 처음부터 두 번을 센다")
    void doneCountDoesNotCarryToAnotherDocument() {
        // 읽을 때마다 글이 달라지고, 두 번째 판단을 시작하기 전에 새 문서가 열린다
        double[] origin = {3};
        UUID key = collapsedWithJudge(() -> Optional.of(DONE_ANSWER), form(HOME, 3), () -> new LoginScreenDigest(HOME, "화면", origin[0],
            List.of(new LoginScreenDigest.Text(0, "본문" + "가".repeat(banner))), List.of(), List.of()));
        follow.tick(browser(OWNER), key);
        later.removeFirst().run();
        follow.tick(browser(OWNER), key);
        origin[0] = 4;
        follow.tick(browser(OWNER), key);
        later.removeFirst().run();

        LoginCardTick seen = follow.tick(browser(OWNER), key);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.WAIT);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("판단하는 동안 단추 앞에 링크가 끼어들면 옛 단추 번호의 답을 버리고 다시 판단한 뒤 카드를 펼친다")
    void answerWithShiftedPressTargetIsDropped() {
        LoginScreenDigest.Element field = new LoginScreenDigest.Element(1, "input", "text", "", "인증번호");
        UUID key = collapsedWithJudge(
            () -> Optional.of("{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [" + (banner == 1 ? 2 : 3) + "]}"),
            form(HOME, 3, "code"), () -> banner == 0 ? screenAt(HOME, 3, field, new LoginScreenDigest.Element(2, "button", "button", "", "인증번호 받기"))
                : screenAt(HOME, 3, field, new LoginScreenDigest.Element(2, "a", "", "", "광고"),
                    new LoginScreenDigest.Element(3, "button", "button", "", "인증번호 받기")));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(banner).as("바뀐 화면을 다시 판단한다").isEqualTo(2);
    }


    @Test
    @DisplayName("남은 시간이 읽을 때마다 줄어드는 단추를 답이 골라도 그 답을 적용해 인증번호 카드를 펼친다")
    void countdownButtonDoesNotBlockCode() {
        LoginScreenDigest.Element field = new LoginScreenDigest.Element(1, "input", "text", "", "인증번호");
        int[] left = {59};
        UUID key = collapsedWithJudge(() -> Optional.of("{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [2]}"),
            form(HOME, 3, "code"),
            () -> screenAt(HOME, 3, field, new LoginScreenDigest.Element(2, "button", "button", "", "다시 받기 (02:" + left[0]-- + ")")));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
        assertThat(banner).as("한 번의 판단을 그대로 쓴다").isEqualTo(1);
    }


    @Test
    @DisplayName("지문은 같고 단추 번호만 밀린 화면은 저장된 답을 버리고 다시 판단해 카드를 펼친다")
    void shiftedNumberWithSamePrintIsJudgedAgain() {
        LoginScreenDigest.Element field = new LoginScreenDigest.Element(1, "input", "text", "", "인증번호");
        UUID key = collapsedWithJudge(
            () -> Optional.of("{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [" + (banner == 1 ? 2 : 3) + "]}"),
            form(HOME, 3, "code"),
            () -> screenAt(HOME, 3, field, new LoginScreenDigest.Element(banner == 0 ? 2 : 3, "button", "button", "", "인증번호 받기")));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
        assertThat(banner).isEqualTo(2);
    }


    @Test
    @DisplayName("지문은 같은데 입력 칸이 새로 생긴 것으로 보이면 저장한 답을 지우고 다시 판단한다")
    void newInputWithSamePrintIsJudgedAgain() {
        // 이름의 숫자만 바뀐 칸은 지문이 같지만 새 입력 칸으로 본다
        UUID key = collapsedWithJudge(() -> Optional.of(CODE_ANSWER), form(HOME, 3, "code"), () -> screenAt(HOME, 3,
            new LoginScreenDigest.Element(1, "input", "text", "", "인증번호", "one-time-code", banner == 0 ? "otp1" : "otp2", "", -1, "", false)));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CODE);
        assertThat(banner).isEqualTo(2);
    }


    @Test
    @DisplayName("동의 항목의 글 번호와 같은 번호의 다른 요소가 바뀌어도 동의 답을 버리지 않는다")
    void consentItemNumbersAreNotComparedAsElements() {
        UUID key = collapsedWithJudge(
            () -> Optional.of("{\"login\": true, \"stage\": \"consent\", \"consent\": {\"items\": [1], \"allow\": 2}}"), form(HOME, 3),
            () -> new LoginScreenDigest(HOME, "동의", 3, List.of(new LoginScreenDigest.Text(0, "본문"), new LoginScreenDigest.Text(1, "이메일 제공")),
                List.of(new LoginScreenDigest.Element(1, "a", "", "", banner == 0 ? "광고 하나" : "광고 둘"),
                    new LoginScreenDigest.Element(2, "button", "button", "", "동의하고 계속하기")),
                List.of()));

        LoginCardTick seen = followSeconds(key, 8);

        assertThat(seen.kind()).isEqualTo(LoginCardTick.Kind.REOPENED);
        assertThat(seen.state().step()).isEqualTo(LoginStep.CONSENT);
        assertThat(banner).as("한 번의 판단을 그대로 쓴다").isEqualTo(1);
    }
}
