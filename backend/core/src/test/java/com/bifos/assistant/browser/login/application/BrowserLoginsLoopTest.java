package com.bifos.assistant.browser.login.application;

import static org.mockito.ArgumentMatchers.eq;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.assertj.core.api.ThrowableAssert;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 로그인 고리(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」)에서 끝은 판단만 정하는지 본다. 판단이 끝이라고 보면 작업 탭을 다시 열어 판단을
 * 뒤집지 않고 기억한 작업 주소로 돌아가고, 사람 할 일이면 판단의 안내 한 줄을 보이며, 사람이 마쳤다고 하면 로그인 탭을 다시 판단한다. 운영에서 작업 탭
 * 확인이 늘 실패해 카드가 휴대폰 승인 문구에 머물던 결함의 회귀 테스트다.
 */
@DisplayName("로그인 고리의 끝 판단")
class BrowserLoginsLoopTest {

    private static final Long OWNER = 7L;
    private static final String START = "https://login.example.com/login";
    private static final String WORK = "https://shop.example.com/item/1";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final AtomicReference<String> answer = new AtomicReference<>();
    private BrowserLogins logins;
    private CardLoginFinish finish;

    private final SavedLogins saved = mock(SavedLogins.class);
    /** 판단이 돈 횟수다. */
    private final AtomicInteger runs = new AtomicInteger();
    /** 참이면 판단이 다른 스레드에서 200ms 걸려 끝난다. 운영처럼 카드 읽기가 판단을 기다리지 않는다. */
    private final AtomicBoolean slowJudge = new AtomicBoolean();
    private final BackgroundTasks background = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            return slowJudge.get() ? Thread.ofVirtual().start(task) : JudgeDoubles.NOW.start(name, task);
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return Thread.ofVirtual().unstarted(task);
        }
    };


    @BeforeEach
    void setUp() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(Instant.parse("2026-12-14T00:00:00Z"));
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, new LoginWaits(driver, clock));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            runs.incrementAndGet();
            if (slowJudge.get()) {
                LockSupport.parkNanos(Duration.ofMillis(200).toNanos());
            }
            return Optional.ofNullable(answer.get());
        }), cards, background,
            JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), clock);
        logins = new BrowserLogins(driver, judging, new LoginFill(driver, judging, mock(LoginReads.class), mock(BrowserLoginLink.class)), mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class), cards,
            BrowserLoginsTest.passthroughSteps(), clock);
        finish = new CardLoginFinish(logins, judging, new LoginWaits(mock(BrowserLoginDriver.class), clock));
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
        screen(1);
    }


    /** 로그인 탭에 보일 화면이다. {@code origin} 을 바꾸면 다른 문서라 판단을 새로 부른다. */
    private void screen(double origin) {
        when(elements.digest(browser(OWNER), "T1")).thenReturn(Optional.of(new LoginScreenDigest(START, "로그인", origin, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of())));
    }


    /** 값을 넣고 제출한 뒤의 로그인 탭 진행 기록이다. 작업 주소를 기억한 로그인 탭이다. */
    private static LoginEntry submittedEntry() {
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-14T00:00:00Z"));
        entry.judgeOrigin = 11L;
        entry.site = "example.com";
        entry.tab = new LoginTab("T1", "login.example.com", () -> {
        }, START, "STUCK", WORK);
        entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        entry.submits = 1;
        return entry;
    }


    /** 저장값 다시 로그인이 사람 할 일에서 멈춰 카드가 이어받은 진행 기록을 그 넘기기에 등록한다. */
    private LoginEntry adopted(UUID key) {
        LoginEntry entry = submittedEntry();
        logins.adopt(key, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "example.com", LoginStep.HUMAN,
            entry.progress, entry.tab, List.of()));
        LoginEntry registered = logins.entry(browser(OWNER), key).orElseThrow();
        registered.judgeOrigin = 11L;
        registered.submits = 1;
        return registered;
    }


    /** 제출 뒤 판정 식이 칸 모양을 정하지 못한 화면이다. 끝인지는 판단이 정한다. */
    private static Judged moved(LoginEntry entry, LoginStep step) {
        return new Judged(step, new LoginForm(START, 2, false, List.of()), entry.progress, true);
    }


    @Test
    @DisplayName("제출 뒤 판단이 끝이라고 보면 작업 탭을 다시 판정하지 않고 끝내며 기억한 작업 주소로 돌아가기를 한 번 부른다")
    void judgedDoneFinishesWithoutWorkTabCheck() {
        answer.set("{\"login\": false, \"done\": true}");
        // 작업 주소를 열지 못해도 끝을 뒤집지 않는다. 비서가 다음 화면에서 로그인을 다시 보면 고리를 처음부터 연다
        when(driver.resumeWork(any(), any())).thenReturn(false);
        LoginEntry entry = submittedEntry();

        LoginCardState state = logins.applied(entry, moved(entry, LoginStep.UNKNOWN));

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(entry.finished).isTrue();
        verify(driver, times(1)).resumeWork(browser(OWNER), entry.tab);
    }


    @Test
    @DisplayName("로그인 탭이 로그인 호스트를 벗어나도 판단이 아이디와 비밀번호 화면이라고 보면 끝이 아니고 값 받기 카드다")
    void leavingLoginHostIsNotDoneByItself() {
        answer.set("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}");
        LoginEntry entry = submittedEntry();

        LoginCardState state = logins.applied(entry, moved(entry, LoginStep.LEFT));

        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(entry.finished).isFalse();
        verify(driver, never()).resumeWork(any(), any());
    }


    @Test
    @DisplayName("값을 낸 뒤 로그인하지 않은 홈으로 옮겨 가거나 화면이 아직 넘어가는 중이면 끝이 아니고 받은 값을 저장하지 않는다")
    void loggedOutHomeAndMovingScreenAreNotDone() {
        for (String[] each : new String[][] {{"{\"login\": false, \"done\": false}", "NOT_LOGIN"}, {"{\"login\": false, \"moving\": true}", "JUDGING"}}) {
            answer.set(each[0]);
            LoginEntry entry = submittedEntry();

            LoginCardState state = logins.applied(entry, moved(entry, LoginStep.LEFT));

            assertThat(state.step()).as(each[0]).isEqualTo(LoginStep.valueOf(each[1]));
            assertThat(entry.finished).as(each[0]).isFalse();
        }
        verify(driver, never()).resumeWork(any(), any());
        verify(driver, never()).close(any(), anyString(), anySet());
    }


    @Test
    @DisplayName("값을 낸 뒤 로그인하지 않은 홈이거나 판단하지 못한 카드의 「로그인을 마쳤어요」 는 거절하고 로그인 탭을 그대로 두며, 판단이 끝이라고 봐야 끝낸다")
    void finishedButtonNeedsJudgedLogin() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        int origin = 2;
        for (String each : new String[] {"{\"login\": false, \"done\": false}", null}) {
            screen(origin++);
            answer.set(each);
            logins.applied(entry, moved(entry, LoginStep.LEFT));
            assertThat(entry.step).isIn(LoginStep.NOT_LOGIN, LoginStep.UNKNOWN);

            assertUnconfirmed(() -> finish.confirmApproval(browser(OWNER), key, null, null, () -> false));

            assertThat(finish.loggedIn(browser(OWNER), key)).isFalse();
        }
        verify(driver, never()).close(any(), anyString(), anySet());

        screen(origin);
        answer.set("{\"login\": false, \"done\": true}");
        finish.confirmApproval(browser(OWNER), key, null, null, () -> false);

        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
        verify(driver, times(1)).resumeWork(browser(OWNER), entry.tab);
    }


    private static void assertUnconfirmed(ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_UNCONFIRMED));
    }


    @Test
    @DisplayName("새 문서로 바뀐 직후라 판단이 아직 뒤에서 도는 카드의 「로그인을 마쳤어요」 는 그 판단을 기다려, 로그인하지 않은 홈이면 거절하고 카드를 둔다")
    void finishedButtonWaitsForJudgeOfNewDocument() {
        slowJudge.set(true);
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        entry.step = LoginStep.UNKNOWN;
        // 드라이버의 판정 식은 로그인 호스트를 벗어난 화면을 LEFT 로 준다
        when(driver.judge(eq(browser(OWNER)), any(), any())).thenReturn(moved(entry, LoginStep.LEFT));
        screen(2);
        answer.set("{\"login\": false, \"done\": false}");

        assertUnconfirmed(() -> finish.confirmApproval(browser(OWNER), key, "STUCK", 11L, () -> false));

        assertThat(entry.step).as("판단이 아직 없어 판정 식의 단계만 남은 카드다").isEqualTo(LoginStep.LEFT);
        assertThat(finish.loggedIn(browser(OWNER), key)).isFalse();
        verify(driver, never()).close(any(), anyString(), anySet());

        screen(3);
        answer.set("{\"login\": false, \"done\": true}");
        finish.confirmApproval(browser(OWNER), key, "STUCK", 11L, () -> false);

        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
        verify(driver, times(1)).resumeWork(browser(OWNER), entry.tab);
    }


    @Test
    @DisplayName("「로그인을 마쳤어요」 를 다시 누르면 화면이 그대로여도 앞선 답을 쓰지 않고 한 번 새로 판단한다")
    void finishedButtonJudgesSameScreenAgain() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        answer.set("{\"login\": false, \"done\": false}");
        logins.applied(entry, moved(entry, LoginStep.LEFT));
        int before = runs.get();

        assertUnconfirmed(() -> finish.confirmApproval(browser(OWNER), key, null, null, () -> false));
        assertThat(runs).as("누를 때마다 한 번이다").hasValue(before + 1);

        answer.set("{\"login\": false, \"done\": true}");
        finish.confirmApproval(browser(OWNER), key, null, null, () -> false);
        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
    }


    @Test
    @DisplayName("「로그인을 마쳤어요」 뒤 새 판단이 화면을 보고 사람 단계라고만 답하면 이어서 할 수 있는 거절이고, 제공자 화면의 사람 단계면 아직 안 됐다는 거절이다")
    void unclearHumanScreenCanContinue() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        answer.set("{\"login\": false, \"done\": false}");
        logins.applied(entry, moved(entry, LoginStep.LEFT));

        answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"화면에서 로그인이 됐는지 확인해 주세요\"}");
        assertUnconfirmed(() -> finish.confirmApproval(browser(OWNER), key, null, null, () -> false));
        assertThat(entry.finished).isFalse();

        answer.set("{\"login\": true, \"stage\": \"human\", \"service\": \"provider\", \"message\": \"퍼즐을 풀어 주세요\"}");
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, null, null, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
    }


    @Test
    @DisplayName("확인하지 못한 카드에서 그대로 이어서 하기를 고르면 다시 판단하거나 저장하지 않고 작업 주소로 돌아가며, 로그인됐다고 답하지 않는다")
    void continueUnconfirmedReturnsToWorkWithoutLogin() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        answer.set("{\"login\": false, \"done\": false}");
        logins.applied(entry, moved(entry, LoginStep.LEFT));
        int before = runs.get();

        assertThat(finish.continueUnconfirmed(browser(OWNER), key)).isFalse();

        assertThat(finish.loggedIn(browser(OWNER), key)).isFalse();
        finish.release(key, true);
        assertThat(runs).hasValue(before);
        verify(saved, never()).save(any(), any(), any(), any(), any());
        verify(driver, times(1)).close(any(), anyString(), anySet());
    }


    @Test
    @DisplayName("판단이 휴대폰 승인을 기다린다고 보면 사람 할 일 카드에 판단의 안내 한 줄을 보이고 고정 문구를 쓰지 않는다")
    void humanStepShowsModelMessage() {
        answer.set("{\"login\": true, \"stage\": \"approval\", \"method\": \"휴대폰 앱 승인\", \"message\": \"예시 앱에서 로그인 요청을 승인해 주세요\"}");
        LoginEntry entry = submittedEntry();

        LoginCardState state = logins.applied(entry, moved(entry, LoginStep.UNKNOWN));

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.siteMessage()).isEqualTo("예시 앱에서 로그인 요청을 승인해 주세요");
        assertThat(entry.finished).isFalse();
    }


    @Test
    @DisplayName("판단의 안내 한 줄에 넣은 아이디가 들어 있으면 그 줄을 보이지 않는다")
    void humanMessageWithHeldValueIsDropped() {
        answer.set("{\"login\": true, \"stage\": \"human\", \"method\": \"퍼즐\", \"message\": \"kimuser 계정의 퍼즐을 풀어 주세요\"}");
        LoginEntry entry = submittedEntry();
        entry.username = "kimuser".getBytes(StandardCharsets.UTF_8);

        LoginCardState state = logins.applied(entry, moved(entry, LoginStep.UNKNOWN));

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.siteMessage()).isNull();
        assertThat(state.screen()).as("화면에서만 할 수 있는 일이라 원격 화면 단추를 크게 보인다").isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("사람 할 일 카드의 「다 했어요」 는 판단이 아직 사람 할 일이면 거절하고, 화면이 바뀌어 판단이 끝이라고 보면 끝낸다")
    void humanDoneRejudgesLoginTab() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        answer.set("{\"login\": true, \"stage\": \"approval\", \"message\": \"앱에서 승인해 주세요\"}");

        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, null, null, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertThat(entry.finished).isFalse();
        verify(driver, never()).resumeWork(any(), any());

        // 휴대폰에서 승인해 로그인 탭이 서비스 화면으로 넘어갔다
        screen(2);
        answer.set("{\"login\": false, \"done\": true}");
        finish.confirmApproval(browser(OWNER), key, null, null, () -> false);

        assertThat(entry.finished).isTrue();
        verify(driver, times(1)).resumeWork(browser(OWNER), entry.tab);
    }


    @Test
    @DisplayName("판단이 실패하면 끝인지 모르므로 사람 할 일이 아니라 원격 화면을 크게 권하는 카드다")
    void failedJudgeIsUnknown() {
        answer.set(null);
        LoginEntry entry = submittedEntry();
        entry.presses = 1;

        LoginCardState state = logins.applied(entry, moved(entry, LoginStep.UNKNOWN));

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("직전 판단이 로그인 화면이 아니라고 본 카드에서 원격 화면을 열어도 예외 없이 연다")
    void screenOpensAfterNotLoginJudgment() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        entry.shown = new JudgeSlot.Result(LoginJudgment.notLogin(), new LoginScreenDigest(START, "로그인", 1, List.of(), List.of(), List.of()),
            Instant.parse("2026-12-14T00:00:00Z"));

        assertThatCode(() -> logins.screen(browser(OWNER), key, "STUCK")).doesNotThrowAnyException();
    }
}
