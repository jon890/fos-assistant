package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** 마침 단추의 답을 docs/features/browser/in-chat-login/design.md 의 「마침 단추의 화면 확인」 표의 칸마다 본다. */
@DisplayName("로그인을 마쳤어요 의 답 표")
class CardLoginFinishTest {

    private static final Long OWNER = 7L;
    private static final Long ORIGIN = 41L;
    private static final String STUCK = "STUCK";
    private static final UUID KEY = UUID.randomUUID();
    /** 설계 문서의 표가 값 칸으로 적은 단계다. */
    private static final Set<LoginStep> VALUE_STEPS = Set.of(LoginStep.CREDENTIALS, LoginStep.USERNAME, LoginStep.WRONG, LoginStep.CODE,
        LoginStep.QUESTION, LoginStep.CAPTCHA);

    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final LoginJudging judging = mock(LoginJudging.class);
    private final CardLoginFinish finish = new CardLoginFinish(logins, judging);


    /** 카드가 확인할 화면이 있는 곳이다. */
    enum Screen {
        /** 전용 로그인 탭 */
        LOGIN_TAB,
        /** 비서가 보던 탭 */
        STUCK_TAB,
        /** 비서가 보던 탭인데 이미 닫혔거나 브라우저가 꺼졌다 */
        STUCK_GONE,
        /** 넘기기가 탭을 남기지 않았다 */
        NO_TAB
    }

    /** 표의 답이다. */
    enum Answer {
        /** 화면을 새로 판단하지 않고 지나간다. 닫을지 이어 갈 수 없다고 할지는 닫는 쪽이 정한다 */
        PASS,
        /** 새로 판단해 끝일 때만 지나간다 */
        JUDGE
    }


    private LoginEntry entry(Screen screen, LoginStep step) {
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.EPOCH);
        if (screen == Screen.LOGIN_TAB) {
            entry.tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
            }, "https://nid.naver.com/nidlogin.login", STUCK);
            entry.step = step;
        } else {
            entry.stuckStep = step;
        }
        when(logins.entry(browser(OWNER), KEY)).thenReturn(Optional.of(entry));
        return entry;
    }


    /** 카드 읽기가 그 단계를 돌려주거나, 다른 요청이 잠금을 쥐어 바쁨으로 끝난다. */
    private void viewed(LoginStep step, boolean busy) {
        if (busy) {
            when(logins.view(any(), any(), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "busy"));
        } else {
            when(logins.view(any(), any(), any(), any())).thenReturn(new LoginCardState("naver.com", "네이버", step, List.of(), null, STUCK));
        }
    }


    private void judged(JudgeStatus status) {
        when(logins.confirmApproval(any())).thenReturn(Optional.ofNullable(status));
        when(judging.statusOn(any(), any())).thenReturn(Optional.ofNullable(status));
    }


    private LoginProof proof(Screen screen) {
        return finish.confirmApproval(browser(OWNER), KEY, screen == Screen.NO_TAB ? null : STUCK, ORIGIN, () -> screen == Screen.STUCK_GONE);
    }


    private ErrorCode press(Screen screen) {
        Throwable thrown = catchThrowable(() -> proof(screen));
        return thrown == null ? null : ((ApiException)thrown).code();
    }


    static Stream<Object[]> cells() {
        // 단계를 하나씩 고르지 않는다. 새 단계가 생기면 값 칸으로 적지 않는 한 새로 판단하는 쪽이어야 한다. null 은 아직 보인 단계가 없는 카드다
        List<LoginStep> steps = new ArrayList<>(List.of(LoginStep.values()));
        steps.add(null);
        return Stream.of(Screen.values()).flatMap(screen -> steps.stream().flatMap(step -> {
            boolean asks = (step == null || !VALUE_STEPS.contains(step)) && (screen == Screen.LOGIN_TAB || screen == Screen.STUCK_TAB);
            return Stream.of(false, true).map(busy -> new Object[] {screen, step, busy, asks ? Answer.JUDGE : Answer.PASS});
        }));
    }


    @ParameterizedTest(name = "화면 {0}, 카드 단계 {1}, 카드 읽기 바쁨 {2} 이면 {3}")
    @MethodSource("cells")
    @DisplayName("값 칸을 보이거나 확인할 화면이 없으면 판단 없이 지나가고, 그 밖의 카드는 새로 판단해 끝일 때만 지나가며, 카드 읽기가 바쁨이어도 답이 같다")
    void answersEachCell(Screen screen, LoginStep step, boolean busy, Answer answer) {
        entry(screen, step);
        viewed(step == null ? LoginStep.JUDGING : step, busy);
        judged(null);

        assertThat(press(screen)).isEqualTo(answer == Answer.JUDGE ? ErrorCode.BROWSER_LOGIN_UNCONFIRMED : null);
        if (answer == Answer.PASS) {
            verifyNoInteractions(judging);
            assertThat(proof(screen)).as("값 칸이고 탭이 닫히지 않았을 때만 사람의 말을 믿는다")
                .isEqualTo(step != null && VALUE_STEPS.contains(step) && screen != Screen.STUCK_GONE ? LoginProof.TRUSTED : LoginProof.UNCONFIRMED);
        }

        judged(JudgeStatus.DONE);
        assertThat(press(screen)).as("끝으로 판단하면 늘 지나간다").isNull();
        if (answer == Answer.JUDGE) {
            assertThat(proof(screen)).isEqualTo(LoginProof.CONFIRMED);
        }
    }


    @ParameterizedTest(name = "카드 단계 {0}")
    @EnumSource(value = LoginStep.class, names = {"CREDENTIALS", "NOT_LOGIN", "LEFT"})
    @DisplayName("진행 기록이 없는 카드는 값 칸을 보일 때만 사람의 말을 믿고, 다른 단계거나 카드를 읽지 못했으면 확인하지 못함이다")
    void withoutRecordOnlyValueCardIsTrusted(LoginStep step) {
        when(logins.entry(browser(OWNER), KEY)).thenReturn(Optional.empty());
        viewed(step, false);
        assertThat(proof(Screen.STUCK_TAB)).isEqualTo(step == LoginStep.CREDENTIALS ? LoginProof.TRUSTED : LoginProof.UNCONFIRMED);
        assertThat(proof(Screen.STUCK_GONE)).as("탭이 닫혔다").isEqualTo(LoginProof.UNCONFIRMED);

        viewed(step, true);
        assertThat(proof(Screen.STUCK_TAB)).as("카드를 읽지 못했다").isEqualTo(LoginProof.UNCONFIRMED);
    }


    @Test
    @DisplayName("판단이 끝을 본 뒤에만 생기는 기록(끝남, 값을 다시 받는 중, 저장 없이 마침)은 확인함이고, 카드가 닫혀 끊긴 기록은 확인하지 못함이다")
    void finishedRecordsAreConfirmed() {
        viewed(LoginStep.UNKNOWN, false);
        entry(Screen.STUCK_GONE, LoginStep.UNKNOWN).finished = true;
        assertThat(proof(Screen.STUCK_GONE)).isEqualTo(LoginProof.CONFIRMED);
        entry(Screen.STUCK_GONE, LoginStep.UNKNOWN).reenter = true;
        assertThat(proof(Screen.STUCK_GONE)).isEqualTo(LoginProof.CONFIRMED);
        entry(Screen.STUCK_GONE, LoginStep.UNKNOWN).unsaved = true;
        assertThat(proof(Screen.STUCK_GONE)).isEqualTo(LoginProof.CONFIRMED);
        entry(Screen.STUCK_TAB, LoginStep.UNKNOWN).ended = true;
        assertThat(proof(Screen.STUCK_TAB)).isEqualTo(LoginProof.UNCONFIRMED);
    }


    @Test
    @DisplayName("아이디나 비밀번호를 낸 뒤의 휴대폰 승인만 승인 대기로 답하고, 값을 내지 않고 앱 코드만 보인 카드와 값 칸을 보인 카드는 아니다")
    void tellsCardAwaitingApproval() {
        LoginEntry entry = entry(Screen.LOGIN_TAB, LoginStep.HUMAN);
        assertThat(finish.awaitsApproval(browser(OWNER), KEY)).as("앱에 넣을 코드를 보인 화면").isFalse();

        entry.submits = 1;
        assertThat(finish.awaitsApproval(browser(OWNER), KEY)).isTrue();

        entry.step = LoginStep.CREDENTIALS;
        assertThat(finish.awaitsApproval(browser(OWNER), KEY)).isFalse();
    }


    @Test
    @DisplayName("원격 화면에서 아이디와 비밀번호를 냈거나 보안 키패드로 비밀번호를 낸 뒤의 휴대폰 승인도 승인 대기로 답한다")
    void tellsRemoteScreenLoginAwaitingApproval() {
        LoginEntry typed = entry(Screen.LOGIN_TAB, LoginStep.HUMAN);
        typed.capture(new LoginValues(new HashMap<>(Map.of("username", "test-user".getBytes(StandardCharsets.UTF_8), "password", "test-password".getBytes(StandardCharsets.UTF_8)))), Instant.EPOCH, typed.workingSite(),
            typed.working().loginHost());
        assertThat(typed.submits).as("원격 화면의 제출은 카드 제출로 세지 않는다").isZero();
        assertThat(finish.awaitsApproval(browser(OWNER), KEY)).as("원격 화면에서 낸 값").isTrue();

        LoginEntry keypad = entry(Screen.LOGIN_TAB, LoginStep.HUMAN);
        keypad.capture(new LoginValues(new HashMap<>()), Instant.EPOCH, keypad.workingSite(), keypad.working().loginHost());
        assertThat(finish.awaitsApproval(browser(OWNER), KEY)).as("읽지 못한 키패드 비밀번호").isTrue();
    }


    @ParameterizedTest(name = "카드의 단계 {0}")
    @EnumSource(value = LoginStep.class, names = {"CODE", "HUMAN", "NOT_LOGIN", "JUDGING"})
    @DisplayName("비서가 보던 탭에 앱 코드만 보인 카드도 지금 화면을 판단해, 휴대폰 앱에서 로그인했을 때만 끝났다고 답한다")
    void confirmsLoginMadeInPhoneApp(LoginStep step) {
        LoginEntry entry = entry(Screen.STUCK_TAB, step);
        judged(JudgeStatus.HUMAN);
        assertThat(finish.confirmShown(browser(OWNER), KEY, STUCK, 31L)).as("아직 승인하지 않았다").isFalse();
        judged(null);
        assertThat(finish.confirmShown(browser(OWNER), KEY, STUCK, 31L)).as("판단하지 못했다").isFalse();
        judged(JudgeStatus.DONE);
        assertThat(finish.confirmShown(browser(OWNER), KEY, STUCK, 31L)).as("앱에서 승인했다").isTrue();
        assertThat(entry.lock.isLocked()).isFalse();
    }


    @Test
    @DisplayName("판단 없이 아이디 칸을 보인 카드나, 볼 탭이나 낸 실행을 모르는 카드는 화면을 판단하지 않는다")
    void doesNotJudgeCardAskingValuesFirst() {
        when(logins.entry(browser(OWNER), KEY)).thenReturn(Optional.empty());
        assertThat(finish.confirmShown(browser(OWNER), KEY, null, 31L)).isFalse();
        assertThat(finish.confirmShown(browser(OWNER), KEY, STUCK, null)).isFalse();
        when(logins.isUnjudged(KEY)).thenReturn(true);
        assertThat(finish.confirmShown(browser(OWNER), KEY, STUCK, 31L)).isFalse();
        verifyNoInteractions(judging);
    }


    @Test
    @DisplayName("승인을 기다리는 카드는 지금 화면을 판단해, 휴대폰에서 이미 승인했을 때만 끝났다고 답한다")
    void confirmsPendingCard() {
        LoginEntry entry = entry(Screen.LOGIN_TAB, LoginStep.HUMAN);
        judged(JudgeStatus.HUMAN);
        assertThat(finish.confirmPending(browser(OWNER), KEY)).isFalse();
        judged(null);
        assertThat(finish.confirmPending(browser(OWNER), KEY)).as("판단하지 못했다").isFalse();
        judged(JudgeStatus.DONE);
        assertThat(finish.confirmPending(browser(OWNER), KEY)).isTrue();

        entry.step = LoginStep.CREDENTIALS;
        assertThat(finish.confirmPending(browser(OWNER), KEY)).as("값 칸을 보인 카드는 판단하지 않는다").isFalse();
        assertThat(entry.lock.isLocked()).isFalse();
    }


    @Test
    @DisplayName("저장할 값을 다시 넣어 달라는 카드만 사람을 기다리는 것으로 답하고, 값을 내 접혔거나 끝났으면 아니다")
    void tellsCardAwaitingReentry() {
        LoginEntry entry = entry(Screen.LOGIN_TAB, LoginStep.DONE);
        assertThat(finish.awaitsReentry(browser(OWNER), KEY)).isFalse();

        entry.reenter = true;
        assertThat(finish.awaitsReentry(browser(OWNER), KEY)).isTrue();

        entry.pressedKind = "credentials";
        assertThat(finish.awaitsReentry(browser(OWNER), KEY)).isFalse();

        entry.pressedKind = null;
        entry.finished = true;
        assertThat(finish.awaitsReentry(browser(OWNER), KEY)).isFalse();
    }


    @Test
    @DisplayName("로그인 탭이 있으면 마지막 화면의 주소가 아니라 그 탭을 열 때의 사이트에 로그인한 것으로 답한다")
    void loginTabKeepsItsOwnSite() {
        LoginEntry entry = entry(Screen.LOGIN_TAB, LoginStep.CREDENTIALS);
        assertThat(finish.doneSite(browser(OWNER), KEY)).as("사이트를 모르는 기록").isEmpty();

        entry.site = "naver.com";
        entry.doneScreen = new LoginScreenDigest("https://shop.example.org/my", "", 1, List.of(), List.of(), List.of());
        assertThat(finish.doneSite(browser(OWNER), KEY)).contains("naver.com");
    }


    static Stream<Object[]> verdicts() {
        return Stream.of(Screen.LOGIN_TAB, Screen.STUCK_TAB).flatMap(screen -> Stream.of(
            new Object[] {screen, JudgeStatus.DONE, false, null},
            new Object[] {screen, JudgeStatus.HUMAN, false, ErrorCode.BROWSER_LOGIN_NOT_DONE},
            new Object[] {screen, JudgeStatus.NEEDS_VALUES, false, ErrorCode.BROWSER_LOGIN_NOT_DONE},
            new Object[] {screen, JudgeStatus.WRONG_VALUES, false, ErrorCode.BROWSER_LOGIN_NOT_DONE},
            new Object[] {screen, JudgeStatus.HUMAN, true, ErrorCode.BROWSER_LOGIN_UNCONFIRMED},
            new Object[] {screen, JudgeStatus.NOT_LOGIN, false, ErrorCode.BROWSER_LOGIN_UNCONFIRMED},
            new Object[] {screen, JudgeStatus.MOVING, false, ErrorCode.BROWSER_LOGIN_UNCONFIRMED},
            new Object[] {screen, null, false, ErrorCode.BROWSER_LOGIN_UNCONFIRMED}));
    }


    @ParameterizedTest(name = "화면 {0}, 새 판단 {1}, 판단할 수 없는 사람 단계 {2} 이면 {3}")
    @MethodSource("verdicts")
    @DisplayName("새로 판단한 답이 끝이면 지나가고, 남은 단계가 분명하면 아직 안 됐다고, 알 수 없으면 확인하지 못했다고 거절한다")
    void answersEachVerdict(Screen screen, JudgeStatus status, boolean unclear, ErrorCode expected) {
        entry(screen, LoginStep.UNKNOWN).unclearHuman = unclear;
        viewed(LoginStep.UNKNOWN, false);
        judged(status);

        assertThat(press(screen)).isEqualTo(expected);
    }


    @ParameterizedTest(name = "카드 단계 {0}")
    @EnumSource(value = LoginStep.class, names = {"CREDENTIALS", "HUMAN"})
    @DisplayName("진행 기록이 없는 판단 전 카드는 값 칸이면 그대로 지나가고, 사람 확인 카드면 기록을 만들어 확인한다")
    void unjudgedCardWithoutRecord(LoginStep step) {
        when(logins.entry(browser(OWNER), KEY)).thenReturn(Optional.empty());
        viewed(step, false);
        when(logins.takeUnjudged(browser(OWNER), KEY)).thenAnswer(call -> {
            entry(Screen.STUCK_TAB, LoginStep.JUDGING);
            return true;
        });
        judged(null);

        assertThat(press(Screen.STUCK_TAB)).isEqualTo(step == LoginStep.HUMAN ? ErrorCode.BROWSER_LOGIN_UNCONFIRMED : null);

        judged(JudgeStatus.DONE);
        assertThat(press(Screen.STUCK_TAB)).as("로그인을 마치고 다시 누르면 지나간다").isNull();
    }
}
