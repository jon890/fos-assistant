package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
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
    private static final String SHOPPING = "https://shopping.naver.com/home";
    private static final String APPROVAL_ANSWER = "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"remainingSeconds\": 170}";
    private static final String NOT_LOGIN_ANSWER = "{\"login\": false, \"done\": true}";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginScreens elements = mock(LoginScreens.class);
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
        when(driver.progress(eq(browser(OWNER)), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
    }


    /** 진행 기록을 새로 만든다. Control Plane 이 다시 뜬 것과 같다. */
    private void build() {
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, clock);
        judging = judge.judging(elements, cards, clock);
        logins = new BrowserLogins(driver, judging, judge.fill(driver, judging), mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class), cards, BrowserLoginsTest.passthroughSteps(),
            clock);
        finish = new CardLoginFinish(logins, judging);
    }


    /** 비서가 보던 탭이 휴대폰 승인을 기다리는 화면이다. 로그인은 됐지만 주문 내역이 승인을 다시 요구할 때다. */
    private void stuckWaitsForApproval(int seconds) {
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(APPROVE, 5)));
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(approvalScreen(APPROVE, seconds)));
        judge.answer.set(APPROVAL_ANSWER);
    }


    /** 휴대폰 승인이 끝나 비서가 보던 탭이 주문 내역으로 넘어갔다. */
    private void stuckShowsOrders() {
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(ORDERS, 9)));
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(ordersScreen()));
        judge.answer.set(NOT_LOGIN_ANSWER);
    }


    /** 승인이 끝나 넘어간 쇼핑 화면이다. 검색 칸 하나와 상품 링크가 아주 많아 글을 다 덜어도 판단 입력 상한을 넘는다. */
    private static LoginScreenDigest bigShoppingScreen() {
        List<LoginScreenDigest.Text> texts = IntStream.range(0, 150).mapToObj(n -> new LoginScreenDigest.Text(n, "오늘의 특가 상품 " + n)).toList();
        List<LoginScreenDigest.Element> links = new ArrayList<>();
        links.add(new LoginScreenDigest.Element(0, "input", "text", "", "검색어 입력"));
        IntStream.range(1, 400).forEach(n -> links.add(new LoginScreenDigest.Element(n, "a", "", "", "상품".repeat(20) + n)));
        return new LoginScreenDigest(SHOPPING, "네이버쇼핑", 11, texts, links, List.of());
    }


    /** 휴대폰 승인이 끝나 비서가 보던 탭이 요소가 아주 많은 쇼핑 화면으로 넘어갔다. */
    private void stuckShowsBigShopping() {
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(SHOPPING, 11, "text")));
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(bigShoppingScreen()));
        judge.answer.set(NOT_LOGIN_ANSWER);
    }


    /** 카드 읽기가 진행 기록의 잠금을 잠깐 쥔 것과 같다. 잠근 뒤에 돌아온다. */
    private Thread holdLock(UUID key, long millis) throws InterruptedException {
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        CountDownLatch locked = new CountDownLatch(1);
        Thread holder = Thread.ofPlatform().start(() -> {
            entry.lock.lock();
            try {
                locked.countDown();
                Thread.sleep(millis);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                entry.lock.unlock();
            }
        });
        locked.await();
        return holder;
    }


    /** 카드를 두 번 읽어 그 화면의 판단이 끝난 카드를 돌려준다. 처음 본 화면은 1초 그대로인 뒤에 판단한다. */
    private LoginCardState viewed(UUID key) {
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        return logins.view(browser(OWNER), key, STUCK, ORIGIN);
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
        assertNotDone(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false));
        assertThat(finish.loggedIn(browser(OWNER), key)).isFalse();

        stuckShowsOrders();
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("(a) 로그인 탭이 아직 휴대폰 승인을 기다리면 작업 탭이 다른 화면으로 옮겨 가 있어도 「로그인을 마쳤어요」 로 닫지 않고 로그인 탭을 그대로 둔다")
    void doneIsRefusedWhileLoginTabStillWaitsForApproval() {
        UUID key = UUID.randomUUID();
        LoginTab tab = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        LoginForm.Progress submitted = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        logins.adopt(key, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN, submitted, tab));
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenReturn(new Judged(LoginStep.HUMAN, form(APPROVE, 5), submitted));
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(approvalScreen(APPROVE, 170)));
        judge.answer.set(APPROVAL_ANSWER);
        assertThat(viewed(key).approval()).isNotNull();
        // 비서가 그 사이 작업 탭을 쇼핑 화면으로 옮겼다. 작업 탭에 로그인 칸이 없어 작업 탭 확인은 통과한다
        when(driver.resumeWork(browser(OWNER), tab)).thenReturn(true);

        assertNotDone(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false));

        assertThat(released).as("로그인 탭과 잠금을 놓지 않는다").hasValue(0);
        verify(driver, never()).close(any(), anyString(), anySet());
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("(b) 로그인은 됐지만 주문 내역이 휴대폰 승인을 다시 요구하면 그 탭을 보던 카드 하나가 승인이 끝날 때 스스로 끝나고 새 로그인 탭을 열지 않는다")
    void stuckApprovalCardFinishesWhenTheTabLeavesTheLoginScreen() {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        assertThat(viewed(key).step()).isEqualTo(LoginStep.HUMAN);

        stuckShowsOrders();
        LoginCardState done = viewed(key);

        assertThat(done.step()).as("웹은 끝을 받으면 카드를 닫고 멈춘 하위 작업을 이어 간다").isEqualTo(LoginStep.DONE);
        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
        assertThat(finish.doneSite(browser(OWNER), key)).as("승인 뒤 끝난 화면의 사이트를 남겨 막힘을 풀 수 있다").contains("naver.com");
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);
        assertThat(finish.doneSite(browser(OWNER), key)).contains("naver.com");
        verify(driver, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("Control Plane 이 다시 떠 진행 기록이 없어도 「로그인을 마쳤어요」 는 멈춘 탭이 아직 휴대폰 승인을 기다리면 닫지 않고, 승인이 끝났으면 닫는다")
    void doneAfterRestartStillChecksTheScreen() {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        viewed(key);
        build();

        assertNotDone(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false));

        stuckShowsOrders();
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);
    }


    /** 비서가 보던 탭이 로그인됐는지 알 수 없는 화면이다. {@code answer} 가 null 이면 판단이 실패한다. */
    private void stuckIsUnclear(String answer) {
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(SHOPPING, 7)));
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(
            new LoginScreenDigest(SHOPPING, "쇼핑", 7, List.of(new LoginScreenDigest.Text(0, "로그인 회원가입")), List.of(), List.of())));
        judge.answer.set(answer);
    }


    private void assertUnconfirmedUntilDone(LoginStep shown, String answer) {
        UUID key = UUID.randomUUID();
        stuckIsUnclear(answer);
        LoginCardState card = viewed(key);
        assertThat(card.step()).isEqualTo(shown);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);

        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_UNCONFIRMED));
        assertThat(finish.continueUnconfirmed(browser(OWNER), key)).as("그대로 이어서 하기는 열려 있고, 확인된 마침은 아니다").isFalse();

        stuckShowsOrders();
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);
    }


    @Test
    @DisplayName("로그인 탭 없이 비서가 보던 탭의 판단이 실패한 카드는 「로그인을 마쳤어요」 로 닫지 않고 확인하지 못했다고 알리며, 그대로 이어서 할 수 있다")
    void doneIsUnconfirmedWhenStuckTabJudgingFails() {
        assertUnconfirmedUntilDone(LoginStep.UNKNOWN, null);
    }


    @Test
    @DisplayName("로그인 탭 없이 비서가 보던 탭이 로그인하지 않은 홈인 카드도 「로그인을 마쳤어요」 로 닫지 않고 확인하지 못했다고 알린다")
    void doneIsUnconfirmedOnLoggedOutStuckTab() {
        assertUnconfirmedUntilDone(LoginStep.NOT_LOGIN, "{\"login\": false, \"done\": false}");
    }


    @Test
    @DisplayName("(c) 휴대폰 승인 뒤 비서가 보던 탭이 판단 입력 상한을 넘는 큰 쇼핑 화면으로 넘어가도 요소를 덜어 로그인 화면이 아님을 판단하고 카드가 스스로 끝난다")
    void approvalCardFinishesOnBigScreen() {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        assertThat(viewed(key).approval()).as("카드는 휴대폰 승인 안내를 보인다").isNotNull();

        stuckShowsBigShopping();
        LoginCardState done = viewed(key);

        assertThat(done.step()).as("큰 화면에서도 끝을 판단한다. 판단이 늘 비면 카드가 휴대폰 승인에 머문다").isEqualTo(LoginStep.DONE);
        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
        assertThat(judge.runs.getLast().input().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(LoginJudge.MAX_INPUT);
    }


    @Test
    @DisplayName("(c) 큰 화면에서 카드 읽기가 잠금을 잠깐 쥔 사이에 「로그인을 마쳤어요」 를 눌러도 \"로그인 완료를 기다리고 있어요\" 로 거절하지 않고 끝을 확인한다")
    void doneWaitsBrieflyForTheLock() throws InterruptedException {
        UUID key = UUID.randomUUID();
        stuckWaitsForApproval(170);
        viewed(key);
        stuckShowsBigShopping();

        Thread holder = holdLock(key, 300);
        // 잠금이 풀리기를 기다려 지나간다. 앞서는 바로 BROWSER_LOGIN_BUSY 였다
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);
        holder.join();

        assertThat(viewed(key).step()).as("다음 카드 읽기는 판단한 끝으로 카드를 끝낸다").isEqualTo(LoginStep.DONE);
        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
    }


    @Test
    @DisplayName("비서가 보던 탭이 값 칸을 보이는 카드는 다른 요청이 잠금을 쥐어 카드 읽기가 바쁨으로 끝나도 읽었을 때와 같이 사람의 말을 믿고 지나간다")
    void valueCardPassesWhileViewIsBusy() throws InterruptedException {
        UUID key = UUID.randomUUID();
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(LOGIN, 3, "username", "password")));
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "로그인", 3, List.of(new LoginScreenDigest.Text(0, "로그인")),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2}");
        assertThat(viewed(key).step()).isEqualTo(LoginStep.CREDENTIALS);
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);

        Thread holder = holdLock(key, 300);
        assertThatThrownBy(() -> logins.view(browser(OWNER), key, STUCK, ORIGIN)).as("그사이의 카드 읽기는 바쁨이다")
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);
        holder.join();
    }


    @Test
    @DisplayName("(c) 카드 읽기가 잠금을 잠깐 쥔 사이에 「화면 열기」 를 눌러도 카드 로그인 진행 중으로 거절하지 않고 원격 화면을 연다")
    void screenWaitsBrieflyForTheLock() throws InterruptedException {
        UUID key = UUID.randomUUID();
        LoginTab tab = new LoginTab("LOGIN1", "nid.naver.com", released::incrementAndGet, LOGIN, STUCK);
        LoginForm.Progress submitted = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        logins.adopt(key, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN, submitted, tab));

        Thread holder = holdLock(key, 300);
        LoginCardState screen = logins.screen(browser(OWNER), key, STUCK);
        holder.join();

        assertThat(screen.tab()).as("원격 화면으로 열 탭은 로그인 탭이다").isEqualTo("LOGIN1");
    }
}
