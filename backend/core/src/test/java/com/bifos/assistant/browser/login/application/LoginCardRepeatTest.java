package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 로그인을 마쳤는데도 다시 로그인을 시키던 흐름을 가짜 네이버 화면으로 재현한다(docs/features/browser/in-chat-login/design.md 의 「마침 단추의 화면 확인」).
 *
 * <p>화면은 네 가지다. 아이디와 비밀번호 칸의 로그인 화면, 휴대폰 승인을 기다리는 화면, 승인이 끝난 서비스 화면, 로그인은 됐지만 주문 내역이 휴대폰 승인을
 * 다시 요구하는 화면이다. 운전기와 화면 요약, 판단 실행은 대역이고 진행 기록과 마침 확인은 실제 코드다.
 */
@DisplayName("로그인을 마친 뒤 다시 로그인을 시키는 흐름의 재현")
class LoginCardRepeatTest {

    private static final Long OWNER = 7L;
    private static final Long ORIGIN = 41L;
    private static final String STUCK = "STUCK";
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    private static final String APPROVE = "https://nid.naver.com/push/approve";
    private static final String ORDERS = "https://pay.naver.com/orders";
    private static final String APPROVAL_ANSWER = "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"remainingSeconds\": 170}";
    private static final String NOT_LOGIN_ANSWER = "{\"login\": false}";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginElements elements = mock(LoginElements.class);
    private final JudgeDoubles judge = new JudgeDoubles();
    private final AtomicInteger released = new AtomicInteger();
    private Instant now = Instant.parse("2026-12-10T00:00:00Z");
    private Clock clock;
    private LoginJudging judging;
    private BrowserLogins logins;
    private CardLoginFinish finish;


    private static LoginForm form(String url, double origin, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            fields.add(new LoginForm.Field(i, kinds[i], true, false));
        }
        return new LoginForm(url, origin, false, fields);
    }


    /** 휴대폰 승인을 기다리는 화면이다. 남은 시간 글은 1초마다 바뀐다. */
    private static LoginScreenDigest approvalScreen(String url, int seconds) {
        return new LoginScreenDigest(url, "2단계 인증", 5, List.of(new LoginScreenDigest.Text(0, "휴대폰의 네이버 앱에서 로그인을 승인해 주세요"),
            new LoginScreenDigest.Text(1, "남은 시간 " + seconds + "초")), List.of(), List.of());
    }


    /** 승인이 끝나 열린 주문 내역 화면이다. */
    private static LoginScreenDigest ordersScreen() {
        return new LoginScreenDigest(ORDERS, "주문 내역", 9, List.of(new LoginScreenDigest.Text(0, "최근 주문")), List.of(), List.of());
    }


    @BeforeEach
    void setUp() {
        clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        build();
        when(driver.progress(eq(OWNER), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(anyLong(), anyString(), anySet())).thenReturn(true);
    }


    /** 진행 기록을 새로 만든다. Control Plane 이 다시 뜬 것과 같다. */
    private void build() {
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, new LoginWaits(driver, clock));
        judging = judge.judging(elements, cards, clock);
        logins = new BrowserLogins(driver, judging, judge.fill(driver, judging), mock(LoginSubmitWatch.class), cards, BrowserLoginsTest.passthroughSteps(),
            clock);
        finish = new CardLoginFinish(logins, judging, new LoginWaits(mock(BrowserLoginDriver.class), Clock.systemUTC()));
    }


    /** 비서가 보던 탭이 휴대폰 승인을 기다리는 화면이다. 로그인은 됐지만 주문 내역이 승인을 다시 요구할 때다. */
    private void stuckWaitsForApproval(int seconds) {
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(APPROVE, 5)));
        when(elements.digest(OWNER, STUCK)).thenReturn(Optional.of(approvalScreen(APPROVE, seconds)));
        judge.answer.set(APPROVAL_ANSWER);
    }


    /** 휴대폰 승인이 끝나 비서가 보던 탭이 주문 내역으로 넘어갔다. */
    private void stuckShowsOrders() {
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(ORDERS, 9)));
        when(elements.digest(OWNER, STUCK)).thenReturn(Optional.of(ordersScreen()));
        judge.answer.set(NOT_LOGIN_ANSWER);
    }


    /** 카드를 두 번 읽어 그 화면의 판단이 끝난 카드를 돌려준다. 처음 본 화면은 1초 그대로인 뒤에 판단한다. */
    private LoginCardState viewed(UUID key) {
        logins.view(OWNER, key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        return logins.view(OWNER, key, STUCK, ORIGIN);
    }


    private static void assertNotDone(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).as("아직 로그인이 안 됐다고 알린다").isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
    }


    @Test
    @DisplayName("(a) 비서가 보던 탭이 아직 휴대폰 승인을 기다리는데 「로그인을 마쳤어요」 를 누르면 카드를 닫지 않고 아직 로그인이 안 됐다고 알린다")
    void doneIsRefusedWhileStuckTabStillWaitsForApproval() {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        assertThat(viewed(key).approval()).as("카드는 휴대폰 승인 안내를 보인다").isNotNull();

        // 운영에서는 카드가 뜬 지 4초 만에 눌렀다. 남은 시간만 줄었고 화면은 그대로다
        now = now.plusSeconds(4);
        stuckWaitsForApproval(166);
        assertNotDone(() -> finish.confirmApproval(OWNER, key, STUCK, ORIGIN));
        assertThat(finish.loggedIn(OWNER, key)).isFalse();

        stuckShowsOrders();
        finish.confirmApproval(OWNER, key, STUCK, ORIGIN);
        verify(driver, never()).open(anyLong(), anyString());
    }


    @Test
    @DisplayName("(a) 로그인 탭이 아직 휴대폰 승인을 기다리면 작업 탭이 다른 화면으로 옮겨 가 있어도 「로그인을 마쳤어요」 로 닫지 않고 로그인 탭을 그대로 둔다")
    void doneIsRefusedWhileLoginTabStillWaitsForApproval() {
        UUID key = UUID.randomUUID();
        LoginTab tab = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        LoginForm.Progress submitted = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        logins.adopt(key, OWNER, new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.SETTLED, submitted, tab));
        when(driver.judge(eq(OWNER), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.SETTLED, form(APPROVE, 5), submitted));
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(approvalScreen(APPROVE, 170)));
        judge.answer.set(APPROVAL_ANSWER);
        assertThat(viewed(key).approval()).isNotNull();
        // 비서가 그 사이 작업 탭을 쇼핑 화면으로 옮겼다. 작업 탭에 로그인 칸이 없어 작업 탭 확인은 통과한다
        when(driver.resumeWork(OWNER, tab)).thenReturn(true);

        assertNotDone(() -> finish.confirmApproval(OWNER, key, STUCK, ORIGIN));

        assertThat(released).as("로그인 탭과 잠금을 놓지 않는다").hasValue(0);
        verify(driver, never()).close(anyLong(), anyString(), anySet());
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("(b) 로그인은 됐지만 주문 내역이 휴대폰 승인을 다시 요구하면 그 탭을 보던 카드 하나가 승인이 끝날 때 스스로 끝나고 새 로그인 탭을 열지 않는다")
    void stuckApprovalCardFinishesWhenTheTabLeavesTheLoginScreen() {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        assertThat(viewed(key).step()).isEqualTo(LoginStep.SETTLED);

        stuckShowsOrders();
        LoginCardState done = viewed(key);

        assertThat(done.step()).as("웹은 끝을 받으면 카드를 닫고 멈춘 하위 작업을 이어 간다").isEqualTo(LoginStep.DONE);
        assertThat(finish.loggedIn(OWNER, key)).isTrue();
        finish.confirmApproval(OWNER, key, STUCK, ORIGIN);
        verify(driver, never()).open(anyLong(), anyString());
    }


    @Test
    @DisplayName("Control Plane 이 다시 떠 진행 기록이 없어도 「로그인을 마쳤어요」 는 멈춘 탭이 아직 휴대폰 승인을 기다리면 닫지 않고, 승인이 끝났으면 닫는다")
    void doneAfterRestartStillChecksTheScreen() {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        viewed(key);
        build();

        assertNotDone(() -> finish.confirmApproval(OWNER, key, STUCK, ORIGIN));

        stuckShowsOrders();
        finish.confirmApproval(OWNER, key, STUCK, ORIGIN);
    }
}
