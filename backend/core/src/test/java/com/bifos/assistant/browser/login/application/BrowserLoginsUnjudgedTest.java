package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.LockSupport;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 비서가 로그인 주소로 알렸고 저장한 로그인이 없어 "판단 전" 으로 적은 넘기기의 카드를 본다(docs/features/browser/in-chat-login/design.md 의 「PR10 저장한
 * 로그인 먼저」 의 기본 칸 카드와 첫 제출 뒤 판단 표, 스펙 REQ36, REQ7, DECISION101, DECISION103). 운전기, 값 넣기, 저장은 대역이고 판단은 정해 둔 답이다.
 */
@DisplayName("판단 전 기본 칸 카드")
class BrowserLoginsUnjudgedTest {

    private static final Long OWNER = 7L;
    private static final Long ORIGIN = 41L;
    private static final String STUCK = "STUCK";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Zx9";
    private static final String LOGIN = "https://login.coupang.com/login/login.pang";
    private static final String CREDENTIALS_ANSWER = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final LoginFill fill = mock(LoginFill.class);
    private final JudgeDoubles judge = new JudgeDoubles();
    private final List<String> savedValues = new ArrayList<>();
    /** 저장 대역이 받은 저장 상태다. {@link #savedValues} 와 같은 차례다. */
    private final List<SavedLoginStatus> savedStatuses = new ArrayList<>();
    /** 값 넣기 대역이 받은 칸과 값이다. 받은 뒤 지워지므로 받을 때 글로 옮겨 둔다. */
    private final List<Map<String, String>> filled = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-10T00:00:00Z");
    private BrowserLogins logins;
    private LoginTab tab;

    private final Clock clock = mock(Clock.class);
    private LoginCards cards;
    private CardLoginFinish finish;


    @BeforeEach
    void setUp() {
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        cards = BrowserLoginsTest.cards(driver, saved, clock);
        LoginJudging judging = judge.judging(elements, cards, clock);
        logins = new BrowserLogins(driver, judging, fill, watcher, mock(LoginKeepRecords.class), cards, BrowserLoginsTest.passthroughSteps(), clock);
        finish = new CardLoginFinish(logins, judging);
        tab = new LoginTab("LOGIN1", "login.coupang.com", () -> {
        });
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(browser(OWNER)), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
        when(driver.resumeWork(any(), any())).thenReturn(true);
        when(saved.available()).thenReturn(true);
        when(saved.savesFor(any(), any())).thenReturn(true);
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            LoginCredentials credentials = call.getArgument(3);
            savedValues.add(new String(credentials.username(), StandardCharsets.UTF_8) + "/" + new String(credentials.password(), StandardCharsets.UTF_8));
            savedStatuses.add(call.getArgument(4));
            credentials.wipe();
            return SaveOutcome.SAVED;
        });
        when(fill.fill(any(), any())).thenAnswer(call -> {
            LoginValues values = call.getArgument(1);
            Map<String, String> got = new HashMap<>();
            values.fields().forEach(field -> got.put(field, new String(values.get(field).orElseThrow(), StandardCharsets.UTF_8)));
            filled.add(got);
            return Optional.of(new Judged(LoginStep.DONE, form("https://www.coupang.com/"), LoginForm.Progress.FRESH, true));
        });
    }


    private static LoginForm form(String url, String... kinds) {
        List<LoginForm.Field> fields = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            fields.add(new LoginForm.Field(i, kinds[i], true, false));
        }
        return new LoginForm(url, 1, false, fields);
    }


    private static LoginValues values() {
        Map<String, byte[]> map = new HashMap<>();
        map.put("username", USER.getBytes(StandardCharsets.UTF_8));
        map.put("password", SECRET.getBytes(StandardCharsets.UTF_8));
        return new LoginValues(map);
    }


    /** 제출 뒤 새로 연 로그인 탭의 화면이다. 서버가 넣은 칸의 값을 사이트가 다시 그린 글도 들어 있다. */
    private void loginTabShows(String text) {
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "", 1,
            List.of(new LoginScreenDigest.Text(0, text), new LoginScreenDigest.Text(1, USER + " 님")),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "button", "submit", "", "로그인")),
            List.of())));
    }


    @Test
    @DisplayName("멈춘 탭의 화면을 읽지 못하면 판단 전 넘기기의 카드는 판단 없이 비서가 준 주소의 사이트 이름, 아이디와 비밀번호 칸, 작은 화면 단추를 보인다")
    void basicCardWithoutJudging() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");

        LoginCardState state = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(state.site()).isEqualTo("coupang.com");
        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(state.screen()).isEqualTo(LoginCardState.SECONDARY);
        assertThat(judge.runs).as("판단을 부르지 않는다").isEmpty();
    }


    @Test
    @DisplayName("멈춘 탭에 고를 방법이 없으면 한 번만 읽고 기본 칸 카드를 보이며, 사람이 마쳤다고 하면 그 말을 믿는다")
    void screenWithoutWaysKeepsBasicCard() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        stuckTabShows("비정상적인 접근이 감지되었습니다", "{\"login\": true, \"stage\": \"human\", \"blocked\": true}");

        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).as("화면이 멈추기를 기다리는 동안").isEqualTo(LoginStep.JUDGING);
        now = now.plusSeconds(2);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).fields()).containsExactly("username", "password");
        assertThat(judge.runs).as("방법을 읽는 판단은 한 번뿐이다").hasSize(1);
        assertThat(finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false)).isEqualTo(LoginProof.TRUSTED);
    }


    @Test
    @DisplayName("로그인 방법을 읽다가 30초를 넘겨 기본 칸 카드로 정했으면 읽던 기록을 남기지 않아, 사람이 마쳤다고 하면 그 말을 믿는다")
    void slowReadLeavesNoRecord() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        stuckTabShows("로그인", CREDENTIALS_ANSWER);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).isEqualTo(LoginStep.JUDGING);
        assertThat(logins.entry(browser(OWNER), key)).isPresent();

        now = now.plus(LoginCards.PEEK_LIMIT).plusSeconds(1);

        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(logins.entry(browser(OWNER), key)).isEmpty();
        assertThat(finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false)).isEqualTo(LoginProof.TRUSTED);
    }


    @Test
    @DisplayName("카드를 10분 넘게 두어 진행 기록이 정리돼도 첫 제출 전이면 여전히 기본 칸 카드다")
    void lateCardStillBasic() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        logins.view(browser(OWNER), key, STUCK, ORIGIN);

        now = now.plusSeconds(11 * 60);
        logins.expire();

        LoginCardState state = logins.view(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(state.fields()).containsExactly("username", "password");
        assertThat(judge.runs).isEmpty();
    }


    @Test
    @DisplayName("판단 전이 아닌 넘기기(플러그인과 화면을 읽은 뒤의 알림)는 지금처럼 멈춘 탭을 판정한다")
    void otherHandoffJudgesAsBefore() {
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form("https://nid.naver.com/nidlogin.login", "username", "password")));
        logins.unjudged(UUID.randomUUID(), browser(OWNER), "coupang.com");

        LoginCardState state = logins.view(browser(OWNER), UUID.randomUUID(), STUCK);

        assertThat(state.site()).isEqualTo("naver.com");
        verify(driver).inspect(browser(OWNER), STUCK);
    }


    @Test
    @DisplayName("다른 사용자의 판단 전 넘기기 번호로는 기본 칸 카드를 보이지 않는다")
    void otherUserDoesNotSeeBasicCard() {
        when(driver.inspect(browser(8L), STUCK)).thenReturn(Optional.empty());
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");

        assertThat(logins.view(browser(8L), key, STUCK).site()).isEmpty();
    }


    @Test
    @DisplayName("첫 제출 뒤 연 화면이 쿠키로 이미 로그인된 화면(login: false)이면 값을 넣지 않고 카드를 끝으로 접으며, 그 값으로 로그인한 적이 없어 받은 값을 확인 안 됨으로 저장한다")
    void notLoginAfterFirstSubmitSaves() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("마이쿠팡");
        judge.answer.set("{\"login\": false, \"done\": true}");
        LoginValues sent = values();

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, sent, ORIGIN));

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(state.notice()).isEqualTo("saved");
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(savedStatuses).as("DECISION112: 로그인한 적이 없는 값은 확인 안 됨").containsExactly(SavedLoginStatus.UNVERIFIED);
        assertThat(filled).as("사이트 칸에 넣지 않는다").isEmpty();
        assertThat(sent.get("password")).get().satisfies(bytes -> assertThat(bytes).containsOnly((byte)0));
        assertThat(judge.runs).hasSize(1);
        assertThat(judge.runs.getFirst().originExecutionId()).isEqualTo(ORIGIN);
    }


    private void stuckTabShows(String text, String answer) {
        stuckTabShows("https://www.coupang.com/", text, answer);
    }


    /** 비서가 보던 탭의 지금 화면과 그 화면의 판단이다. */
    private void stuckTabShows(String url, String text, String answer) {
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.of(new LoginScreenDigest(url, "", 1,
            List.of(new LoginScreenDigest.Text(0, text)), List.of(), List.of())));
        judge.answer.set(answer);
    }


    @Test
    @DisplayName("사이트가 막은 판단 전 카드는 마쳤다는 말을 믿은 뒤 지금 화면을 한 번 판단해 로그인됐을 때만 확인했다고 답하고, 아니어도 거절하지 않는다")
    void blockedCardIsJudgedOnDone() {
        UUID loggedIn = UUID.randomUUID();
        UUID blocked = UUID.randomUUID();
        logins.unjudged(loggedIn, browser(OWNER), "coupang.com");
        assertThat(finish.confirmApproval(browser(OWNER), loggedIn, STUCK, ORIGIN, () -> false)).isEqualTo(LoginProof.TRUSTED);
        assertThat(judge.runs).isEmpty();

        stuckTabShows("마이쿠팡 로그아웃", "{\"login\": false, \"done\": true}");
        assertThat(finish.confirmBlocked(browser(OWNER), loggedIn, STUCK, ORIGIN)).isTrue();
        assertThat(judge.runs).as("같은 화면을 두 번 묻지 않는다").hasSize(1);

        logins.unjudged(blocked, browser(OWNER), "coupang.com");
        stuckTabShows("비정상적인 접근이 감지되었습니다", "{\"login\": true, \"stage\": \"human\", \"blocked\": true}");
        assertThat(finish.confirmBlocked(browser(OWNER), blocked, STUCK, ORIGIN)).isFalse();
    }


    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "https://my.coupang.com/orders, coupang.com",
        "https://mail.example.org/, example.org",
        "about:blank, -"
    })
    @DisplayName("비서가 보던 탭으로 로그인을 확인하면, 카드의 사이트가 아니라 그 화면의 사이트에 로그인한 것으로 답한다")
    void doneSiteIsTheShownScreen(String url, String site) {
        UUID blocked = UUID.randomUUID();
        UUID judged = UUID.randomUUID();
        logins.unjudged(blocked, browser(OWNER), "coupang.com");
        stuckTabShows(url, "내 정보 로그아웃", "{\"login\": false, \"done\": true}");

        assertThat(finish.doneSite(browser(OWNER), blocked)).as("진행 기록이 없다").isEmpty();
        assertThat(finish.confirmBlocked(browser(OWNER), blocked, STUCK, ORIGIN)).isTrue();
        assertThat(finish.doneSite(browser(OWNER), blocked)).isEqualTo(Optional.ofNullable(site));
        assertThat(finish.confirmApproval(browser(OWNER), judged, STUCK, ORIGIN, () -> false)).isEqualTo(LoginProof.CONFIRMED);
        assertThat(finish.doneSite(browser(OWNER), judged)).isEqualTo(Optional.ofNullable(site));
    }


    @Test
    @DisplayName("사이트가 막은 카드의 탭이 닫혀 화면을 읽지 못하거나 남긴 탭이 없으면 로그인을 확인했다고 답하지 않는다")
    void blockedCardWithoutScreenIsNotConfirmed() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(Optional.empty());

        assertThat(finish.confirmBlocked(browser(OWNER), key, null, ORIGIN)).isFalse();
        assertThat(finish.confirmBlocked(browser(OWNER), key, STUCK, ORIGIN)).isFalse();
    }


    /** 첫 제출 뒤 연 화면이 아직 넘어가는 중인 카드다. 뒤 따라가기는 아직 돌리지 않는다. */
    private LoginCardState firstSubmitMoving(UUID key) {
        return submitFirst(key, "잠시만 기다려 주세요", "{\"login\": false, \"moving\": true}");
    }


    /** 첫 제출 뒤 연 화면이 정해 둔 답으로 판단된 카드다. */
    private LoginCardState firstSubmitJudged(UUID key, String text, String answer) {
        return CardFollows.unfold(logins, OWNER, key, submitFirst(key, text, answer));
    }


    private LoginCardState submitFirst(UUID key, String text, String answer) {
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows(text);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form("https://www.coupang.com/"), LoginForm.Progress.FRESH));
        judge.answer.set(answer);
        return logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN);
    }


    /** 카드와 로그인 탭이 그대로이고 연결됐다고 답하지 않는다. */
    private void assertStillOpen(UUID key) {
        assertThat(finish.loggedIn(browser(OWNER), key)).as("연결됐다고 답하지 않는다").isFalse();
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().finished).isFalse();
        verify(driver, never()).close(any(), anyString(), anySet());
        verify(driver, never()).resumeWork(any(), any());
    }


    @Test
    @DisplayName("첫 제출 뒤 연 화면이 로그인하지 않은 홈이면 카드와 로그인 탭을 그대로 두고, 로그인한 화면으로 바뀐 뒤 「로그인을 마쳤어요」 를 눌러야 끝난다")
    void loggedOutHomeAfterFirstSubmitKeepsCard() {
        UUID key = UUID.randomUUID();

        LoginCardState state = firstSubmitJudged(key, "로그인 회원가입", "{\"login\": false, \"done\": false, \"message\": \"화면에서 로그인해 주세요\"}");

        assertThat(state.step()).isEqualTo(LoginStep.NOT_LOGIN);
        assertThat(state.siteMessage()).isEqualTo("화면에서 로그인해 주세요");
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(savedValues).as("로그인이 끝나기 전에는 저장하지 않는다").isEmpty();
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_UNCONFIRMED));
        assertStillOpen(key);

        loginTabShows("마이쿠팡 로그아웃");
        judge.answer.set("{\"login\": false, \"done\": true}");
        finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false);

        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
        logins.end(key, true);
        assertThat(savedValues).as("DECISION103: 받은 값은 끝날 때 한 번 저장한다").containsExactly(USER + "/" + SECRET);
        assertThat(savedStatuses).as("DECISION112: 로그인한 적이 없는 값은 확인 안 됨").containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("첫 제출 뒤 연 화면이 아직 넘어가는 중이면 끝으로 보지 않고 받은 값도 저장하지 않은 채 다시 판단한다")
    void movingScreenAfterFirstSubmitKeepsCard() {
        UUID key = UUID.randomUUID();

        LoginCardState state = firstSubmitMoving(key);

        assertThat(state.step()).as("뒤 따라가기가 이어서 보도록 접힌다").isEqualTo(LoginStep.WORKING);
        assertThat(savedValues).isEmpty();
        assertStillOpen(key);
    }


    @Test
    @DisplayName("첫 제출 뒤 화면이 넘어가는 중을 거쳐 로그인된 화면이 되면 카드가 저절로 끝나고 받은 값을 확인 안 됨으로 저장한다")
    void movingThenLoggedInFinishes() {
        UUID key = UUID.randomUUID();
        firstSubmitMoving(key);

        loginTabShows("마이쿠팡 로그아웃");
        judge.answer.set("{\"login\": false, \"done\": true}");
        LoginCardState state = settled(key);

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(finish.loggedIn(browser(OWNER), key)).isTrue();
        assertThat(filled).as("이미 로그인돼 값을 넣지 않는다").isEmpty();
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("첫 제출 뒤 화면이 넘어가는 중을 거쳐 로그인 칸을 보이면 다시 묻지 않고 받은 값을 한 번 넣는다")
    void movingThenCredentialsFillsHeldValues() {
        UUID key = UUID.randomUUID();
        firstSubmitMoving(key);
        assertThat(filled).isEmpty();

        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        settled(key);
        settled(key);

        assertThat(filled).containsExactly(Map.of("username", USER, "password", SECRET));
    }


    @Test
    @DisplayName("모델이 넘어가는 중 화면을 사람 할 일로 함께 적어도 사람 할 일 카드를 보이거나 값을 미리 저장하지 않고, 로그인 칸이 나오면 받은 값을 넣는다")
    void movingHumanScreenStillWaits() {
        UUID key = UUID.randomUUID();

        LoginCardState state = submitFirst(key, "잠시만 기다려 주세요", "{\"login\": true, \"stage\": \"human\", \"moving\": true}");

        assertThat(state.step()).isEqualTo(LoginStep.WORKING);
        assertThat(savedValues).isEmpty();

        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        settled(key);

        assertThat(filled).containsExactly(Map.of("username", USER, "password", SECRET));
    }


    @Test
    @DisplayName("첫 제출 뒤 화면이 넘어가는 중을 거쳐 로그인하지 않은 홈이 되면 카드를 두고, 끝나지 않고 닫힐 때 받은 값을 확인 안 됨으로 한 번 저장한다")
    void movingThenLoggedOutHomeKeepsCard() {
        UUID key = UUID.randomUUID();
        firstSubmitMoving(key);

        loginTabShows("로그인 회원가입");
        judge.answer.set("{\"login\": false, \"done\": false}");
        assertThat(settled(key).step()).isEqualTo(LoginStep.NOT_LOGIN);
        settled(key);

        assertThat(savedStatuses).isEmpty();
        assertThat(filled).isEmpty();
        assertStillOpen(key);
        logins.end(key, false);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("첫 제출 뒤 넘어가는 중에 화면이 다른 사이트로 가면 로그인 칸이 보여도 받은 값을 넣거나 저장하지 않고 지우며, 까닭을 카드에 달고 「로그인을 마쳤어요」 도 거절한다")
    void movingThenOtherSiteDropsHeldValues() {
        UUID key = UUID.randomUUID();
        firstSubmitMoving(key);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        byte[] held = entry.receivedToMask().getLast();

        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest("https://login.example.org/", "", 2, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "button", "submit", "", "로그인")),
            List.of())));
        judge.answer.set(CREDENTIALS_ANSWER);
        settled(key);
        // 까닭은 카드가 나갈 때 붙으므로, 펼친 뒤 웹이 다시 읽는 카드로 본다
        LoginCardState card = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(filled).isEmpty();
        assertThat(savedValues).isEmpty();
        assertThat(held).containsOnly((byte)0);
        assertThat(card.refusedReason()).as("값을 넣지 않은 까닭").isEqualTo(LoginCardState.RefusedReason.SITE_CHANGED);
        assertThat(card.refusedSite()).as("원래 사이트가 아니라 옮겨 간 사이트를 알린다").isEqualTo("example.org");
        assertThat(card.fields()).as("옮겨 간 사이트의 칸은 보이지 않는다").isEmpty();
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));
        assertStillOpen(key);
    }


    @Test
    @DisplayName("원격 화면을 열면 넘어가던 화면이 로그인 칸으로 정해져도 사람이 쓰는 화면에 받은 값을 넣지 않는다")
    void openedScreenStopsWaitingToFill() {
        UUID key = UUID.randomUUID();
        firstSubmitMoving(key);
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        LoginCardFollow follow = new LoginCardFollow(logins, JudgeDoubles.NOW);
        follow.tick(browser(OWNER), key);
        // 접힌 카드는 원격 화면을 열지 않는다. 넘어가는 중이 상한을 넘어 큰 화면 열기로 펼쳐진 뒤에 연다
        now = now.plus(LoginJudging.MOVING_LIMIT).plusSeconds(1);
        assertThat(follow.tick(browser(OWNER), key).state().step()).isEqualTo(LoginStep.UNKNOWN);
        when(watcher.watch(eq(browser(OWNER)), any(), any())).thenReturn(() -> {
        });
        logins.screen(browser(OWNER), key, STUCK);

        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        settled(key);

        assertThat(filled).isEmpty();
    }


    /** 카드를 두 번 읽어 바뀐 화면의 판단이 끝난 카드를 돌려준다. 처음 본 화면은 잠깐 그대로인 뒤에 판단한다. */
    private LoginCardState settled(UUID key) {
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(2);
        return CardFollows.unfold(logins, OWNER, key, logins.view(browser(OWNER), key, STUCK, ORIGIN));
    }


    @Test
    @DisplayName("첫 제출 뒤 연 화면을 판단하지 못하면 끝으로 보지 않고 큰 화면 단추의 카드를 두며, 「로그인을 마쳤어요」 도 거절한다")
    void unjudgedScreenAfterFirstSubmitKeepsCard() {
        UUID key = UUID.randomUUID();

        LoginCardState state = firstSubmitJudged(key, "로그인", null);

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), key, STUCK, ORIGIN, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_UNCONFIRMED));
        assertStillOpen(key);
    }


    @Test
    @DisplayName("첫 제출 뒤 접근 제한이나 봇 확인 화면(human)이면 판단의 안내와 큰 화면 단추의 사람 할 일 카드이고, 원격 화면으로 칸 값을 읽지 못하고 마치면 쥔 값을 확인 안 됨으로 한 번 저장한다")
    void humanAfterFirstSubmitAsksForScreenAndSavesOnDone() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("Access Denied");
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"화면에서 접근 확인을 마쳐 주세요\"}");

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.siteMessage()).isEqualTo("화면에서 접근 확인을 마쳐 주세요");
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.tab()).isEqualTo("LOGIN1");
        assertThat(filled).isEmpty();
        assertThat(savedValues).as("DECISION121: 끝나거나 닫힐 때 저장한다").isEmpty();

        when(watcher.watch(eq(browser(OWNER)), any(), any())).thenReturn(() -> {
        });
        logins.screen(browser(OWNER), key, STUCK);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.coupang.com/"), LoginForm.Progress.FRESH));
        // 사람이 원격 화면에서 확인을 마쳐 서비스 화면이 됐다
        loginTabShows("마이쿠팡");
        judge.answer.set("{\"login\": false, \"done\": true}");
        LoginCardState done = logins.done(browser(OWNER), key);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(savedStatuses).as("원격 화면에서 칸 값을 읽지 못해 쥔 값으로 저장하므로 확인 안 됨이다")
            .containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("같은 탭이 이미 사람 확인 화면으로 판단됐으면 새 판단 전 카드는 아이디 칸 대신 판단이 쓴 안내 한 줄과 큰 화면 단추를 판단 없이 바로 보인다")
    void knownHumanTabSkipsCredentialFields() {
        UUID first = UUID.randomUUID();
        logins.unjudged(first, browser(OWNER), "coupang.com");
        loginTabShows("Access Denied");
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"로봇이 아닌지 묻는 확인 칸을 눌러 주세요\"}");
        LoginCardState judged = CardFollows.unfold(logins, OWNER, first, logins.submit(browser(OWNER), first, STUCK, values(), ORIGIN));
        assertThat(judged.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(judged.siteMessage()).as("판단이 사람 확인으로 나온 그때 카드가 판단의 안내로 할 일을 알린다").isEqualTo("로봇이 아닌지 묻는 확인 칸을 눌러 주세요");
        int runs = judge.runs.size();

        UUID again = UUID.randomUUID();
        logins.unjudged(again, browser(OWNER), "coupang.com");
        LoginCardState state = logins.view(browser(OWNER), again, STUCK, ORIGIN);

        assertThat(state.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(state.fields()).as("아이디 칸을 먼저 받지 않는다").isEmpty();
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(state.siteMessage()).isEqualTo("로봇이 아닌지 묻는 확인 칸을 눌러 주세요");
        assertThat(judge.runs).as("다시 판단하지 않는다").hasSize(runs);
        // 판단 없이 보인 카드라 진행 기록이 없다. 그래도 마침 단추는 비서가 보던 탭을 새로 판단한다
        assertThat(logins.entry(browser(OWNER), again)).isEmpty();
        Optional<LoginScreenDigest> blocked = elements.digest(browser(OWNER), "LOGIN1");
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(blocked);
        assertThatThrownBy(() -> finish.confirmApproval(browser(OWNER), again, STUCK, ORIGIN, () -> false)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).as("사람 확인 화면이 그대로면 확인 없이 닫지 않는다").isEqualTo(ErrorCode.BROWSER_LOGIN_UNCONFIRMED));
        loginTabShows("마이쿠팡 로그아웃");
        Optional<LoginScreenDigest> loggedIn = elements.digest(browser(OWNER), "LOGIN1");
        when(elements.digest(browser(OWNER), STUCK)).thenReturn(loggedIn);
        judge.answer.set("{\"login\": false, \"done\": true}");
        assertThatCode(() -> finish.confirmApproval(browser(OWNER), again, STUCK, ORIGIN, () -> false)).as("로그인을 마치고 다시 누르면 지나간다").doesNotThrowAnyException();
        UUID other = UUID.randomUUID();
        logins.unjudged(other, browser(8L), "coupang.com");
        assertThat(logins.view(browser(8L), other, STUCK, ORIGIN).fields()).as("다른 사용자의 카드는 이 표시를 쓰지 않는다").containsExactly("username", "password");
    }


    @Test
    @DisplayName("기본 칸 카드의 비밀번호가 틀려 카드에서 고쳐 넣은 뒤 인증번호 단계를 원격 화면에서 마치면 처음 값이 아니라 고쳐 넣은 비밀번호를 저장한다")
    void correctedPasswordWinsOverHeldOnRemoteDone() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}");
        LoginForm.Progress submitted = new LoginForm.Progress("login.coupang.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"),
            false);
        doAnswer(call -> {
            LoginValues values = call.getArgument(1);
            filled.add(Map.of("fields", String.join(",", new TreeSet<>(values.fields()))));
            return Optional.of(filled.size() == 1 ? new Judged(LoginStep.WRONG, form(LOGIN, "username", "password"), submitted, true)
                : new Judged(LoginStep.CODE, form(LOGIN, "code"), submitted, true));
        }).when(fill).fill(any(), any());
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));
        Map<String, byte[]> fixed = new HashMap<>();
        fixed.put("password", "fixed-pw".getBytes(StandardCharsets.UTF_8));
        // 고쳐 넣은 값은 사이트가 받아 인증번호를 묻는다
        judge.answer.set("{\"login\": true, \"stage\": \"code\", \"code\": 1}");
        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, new LoginValues(fixed), ORIGIN));

        when(watcher.watch(eq(browser(OWNER)), any(), any())).thenReturn(() -> {
        });
        logins.screen(browser(OWNER), key, STUCK);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.coupang.com/"), LoginForm.Progress.FRESH));
        // 사람이 원격 화면에서 인증번호를 넣어 서비스 화면이 됐다
        loginTabShows("마이쿠팡");
        judge.answer.set("{\"login\": false, \"done\": true}");
        LoginCardState done = logins.done(browser(OWNER), key);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/fixed-pw");
        assertThat(savedStatuses).as("사이트에 넣고 제출한 비밀번호라 쓸 수 있음").containsExactly(SavedLoginStatus.READY);
    }


    @Test
    @DisplayName("사이트가 아이디를 기억해 비밀번호 칸만 보이면 첫 제출에 값을 넣지 않고, 카드로 비밀번호만 제출해 마쳐도 기본 칸 카드로 받은 아이디와 함께 저장한다")
    void passwordOnlyScreenSavesHeldUsername() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 2, \"submit\": 3}");
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "password"), LoginForm.Progress.FRESH));

        LoginCardState first = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(filled).isEmpty();
        assertThat(first.fields()).containsExactly("password");
        Map<String, byte[]> typed = new HashMap<>();
        typed.put("password", "typed-pw".getBytes(StandardCharsets.UTF_8));
        LoginCardState done = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, new LoginValues(typed), ORIGIN));

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/typed-pw");
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.READY);
    }


    @Test
    @DisplayName("로그인 주소가 다른 등록 도메인의 로그인 화면(외부 SSO 등)으로 옮겨 가면 카드에 보인 사이트로 받은 값을 넣거나 저장하지 않고 지운 뒤 새 사이트의 카드를 보인다")
    void redirectedToOtherSiteDoesNotFill() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "shop.example");
        loginTabShows("로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}");
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "username", "password"),
            LoginForm.Progress.FRESH));

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(filled).isEmpty();
        assertThat(savedValues).isEmpty();
        assertThat(state.site()).isEqualTo("coupang.com");
        assertThat(state.step()).as("새 사이트의 화면은 지금 카드처럼 판단한다").isEqualTo(LoginStep.JUDGING);
        logins.end(key, true);
        assertThat(savedValues).as("받은 값은 다른 사이트로 저장되지 않는다").isEmpty();
    }


    /** 기본 칸 카드의 첫 제출에서 로그인 탭을 열지 못하고, 그다음부터는 {@code coupang.com} 의 로그인 탭이 열린다. */
    private UUID firstSubmitWithoutTab(String shownSite) {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), shownSite);
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.empty(), Optional.of(tab));
        LoginCardState unopened = logins.submit(browser(OWNER), key, STUCK, values().shownOn(shownSite), ORIGIN);
        assertThat(unopened.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(filled).isEmpty();
        return key;
    }


    /** 진행 기록이 쥔 값이 모두 0 으로 지워졌는가. 실패해도 값이 테스트 출력에 남지 않게 참과 거짓으로만 본다. */
    private static boolean wiped(List<byte[]> held) {
        return held.stream().allMatch(value -> Arrays.equals(value, new byte[value.length]));
    }


    @Test
    @DisplayName("첫 제출에서 로그인 탭을 열지 못했어도 받아 둔 값은 10분까지 두고, 10분이 지나면 진행 기록을 빼면서 메모리에서 지운다")
    void heldValuesAreWipedAfterLifetimeWithoutTab() {
        UUID key = firstSubmitWithoutTab("coupang.com");
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        List<byte[]> held = entry.receivedToMask();
        assertThat(held.size()).isEqualTo(2);

        now = now.plusSeconds(10 * 60);
        logins.expire();
        assertThat(wiped(held)).as("기한 전에는 지우지 않는다").isFalse();
        assertThat(entry.holdsCredentials("coupang.com")).isTrue();

        now = now.plusSeconds(1);
        logins.expire();
        assertThat(wiped(held)).as("기한이 지나면 지운다").isTrue();
        assertThat(entry.receivedToMask().isEmpty()).isTrue();
        assertThat(logins.entry(browser(OWNER), key).isPresent()).isFalse();
    }


    @Test
    @DisplayName("로그인 탭을 열지 못한 카드에서 사람이 다시 눌러 진행 기록이 남아도 받아 둔 값은 처음 받은 때부터 10분이 지나면 지운다")
    void heldValuesAreWipedWhileEntryStays() {
        UUID key = firstSubmitWithoutTab("coupang.com");
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.empty());
        List<byte[]> held = logins.entry(browser(OWNER), key).orElseThrow().receivedToMask();
        now = now.plusSeconds(9 * 60);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);

        now = now.plusSeconds(61);
        logins.expire();

        assertThat(wiped(held)).isTrue();
        assertThat(logins.entry(browser(OWNER), key).isPresent()).as("기록은 사람의 마지막 요청부터 10분까지 남는다").isTrue();
    }


    @Test
    @DisplayName("로그인 탭을 열지 못한 기록을 다시 로그인이 남긴 탭의 기록으로 바꾸면 앞 기록이 받아 둔 값을 지운다")
    void heldValuesAreWipedWhenReloginReplacesEntry() {
        UUID key = firstSubmitWithoutTab("coupang.com");
        List<byte[]> held = logins.entry(browser(OWNER), key).orElseThrow().receivedToMask();

        logins.adopt(key, browser(OWNER), new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "coupang.com", LoginStep.HUMAN,
            LoginForm.Progress.FRESH, tab));

        assertThat(wiped(held)).isTrue();
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().tab).isEqualTo(tab);
    }


    /** 다시 로그인이 사람 할 일에서 멈춰 카드에 넘기는 로그인 탭이다. */
    private static Relogin leftByRelogin(LoginTab left) {
        return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "coupang.com", LoginStep.HUMAN, LoginForm.Progress.FRESH, left);
    }


    /** 다른 요청이 그 진행 기록의 잠금을 기다릴 때까지 기다린다. */
    private static void awaitQueued(LoginEntry entry) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!entry.lock.hasQueuedThreads() && System.nanoTime() < until) {
            Thread.sleep(5);
        }
        assertThat(entry.lock.hasQueuedThreads()).as("잠금을 기다리는 요청").isTrue();
    }


    @Test
    @DisplayName("다시 로그인이 앞 기록의 요청이 끝나기를 기다리는 동안 카드를 읽어도, 다시 로그인이 남긴 탭을 닫지 않고 카드가 이어받는다")
    void viewWhileReplacingKeepsReloginTab() throws Exception {
        UUID key = firstSubmitWithoutTab("coupang.com");
        when(driver.judge(eq(browser(OWNER)), any(), any())).thenReturn(new Judged(LoginStep.CODE, form(LOGIN, "code"), LoginForm.Progress.FRESH));
        LoginEntry before = logins.lockedLoginEntry(browser(OWNER), key);
        CompletableFuture<Void> adopting;
        try {
            adopting = CompletableFuture.runAsync(() -> logins.adopt(key, browser(OWNER), leftByRelogin(tab)));
            awaitQueued(before);

            logins.view(browser(OWNER), key, STUCK, ORIGIN);
        } finally {
            before.lock.unlock();
        }
        adopting.get(5, TimeUnit.SECONDS);

        assertThat(logins.entry(browser(OWNER), key).orElseThrow().tab).isEqualTo(tab);
        verify(driver, never()).close(any(), anyString(), anySet());
    }


    @Test
    @DisplayName("만료가 기록을 빼는 순간 잠금을 기다리던 제출은 빠진 기록이 아니라 새 기록에 값을 받고, 그 값도 10분이 지나면 지운다")
    void submitWaitingForExpiredEntryUsesNewEntry() throws Exception {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.empty());
        LoginEntry expired = logins.lockedLoginEntry(browser(OWNER), key);
        CompletableFuture<LoginCardState> submitting;
        try {
            submitting = CompletableFuture.supplyAsync(() -> logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));
            awaitQueued(expired);
            now = now.plusSeconds(10 * 60 + 1);
            logins.expire();
            assertThat(logins.entry(browser(OWNER), key).isPresent()).as("만료가 기록을 뺐다").isFalse();
        } finally {
            expired.lock.unlock();
        }
        assertThat(submitting.get(5, TimeUnit.SECONDS).step()).isEqualTo(LoginStep.UNKNOWN);

        assertThat(expired.receivedToMask().isEmpty()).as("빠진 기록에는 값이 없다").isTrue();
        LoginEntry current = logins.entry(browser(OWNER), key).orElseThrow();
        List<byte[]> held = current.receivedToMask();
        assertThat(held.size()).isEqualTo(2);
        now = now.plusSeconds(10 * 60 + 1);
        logins.expire();
        assertThat(wiped(held)).isTrue();
    }


    @Test
    @DisplayName("제출이 로그인 탭을 여는 중에 다시 로그인이 기록을 바꾸면, 제출이 끝난 뒤 그 탭과 로그인 잠금을 놓고 값을 지우며 다시 로그인이 남긴 탭은 둔다")
    void tabOpenedByReplacedSubmitIsClosed() throws Exception {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch opened = new CountDownLatch(1);
        AtomicInteger released = new AtomicInteger();
        LoginTab submitted = new LoginTab("LOGIN1", "login.coupang.com", released::incrementAndGet);
        LoginTab left = new LoginTab("RELOGIN1", "login.coupang.com", () -> {
        });
        when(driver.open(browser(OWNER), STUCK)).thenAnswer(call -> {
            opening.countDown();
            assertThat(opened.await(5, TimeUnit.SECONDS)).isTrue();
            return Optional.of(submitted);
        });
        loginTabShows("로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"message\": \"화면에서 확인해 주세요\"}");
        CompletableFuture<LoginCardState> submitting = CompletableFuture.supplyAsync(() -> logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));
        assertThat(opening.await(5, TimeUnit.SECONDS)).isTrue();
        LoginEntry before = logins.entry(browser(OWNER), key).orElseThrow();

        CompletableFuture<Void> adopting = CompletableFuture.runAsync(() -> logins.adopt(key, browser(OWNER), leftByRelogin(left)));
        awaitQueued(before);
        opened.countDown();
        assertThat(submitting.get(5, TimeUnit.SECONDS).step()).isEqualTo(LoginStep.HUMAN);
        adopting.get(5, TimeUnit.SECONDS);

        verify(driver).close(eq(browser(OWNER)), eq("LOGIN1"), anySet());
        assertThat(released.get()).as("앞 제출의 로그인 잠금").isEqualTo(1);
        assertThat(before.receivedToMask().isEmpty()).isTrue();
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().tab).isEqualTo(left);
        verify(driver, never()).close(eq(browser(OWNER)), eq("RELOGIN1"), anySet());
    }


    /** 사람이 원격 화면에서 로그인을 마치고 "다 했어요" 를 눌렀다. 제출 감지는 값을 받지 못했다. */
    private LoginCardState finishOnScreen(UUID key) {
        when(watcher.watch(eq(browser(OWNER)), any(), any())).thenReturn(() -> {
        });
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form("https://www.coupang.com/"), LoginForm.Progress.FRESH));
        loginTabShows("마이쿠팡");
        judge.answer.set("{\"login\": false, \"done\": true}");
        return logins.done(browser(OWNER), key);
    }


    @Test
    @DisplayName("첫 제출에서 로그인 탭을 열지 못한 뒤 다른 사이트의 탭이 열려 두 번째 제출이 거절되면, 원격 화면으로 로그인을 마쳐도 앞 사이트에서 받은 값을 새 사이트에 저장하지 않는다")
    void heldValuesAreNotSavedToOtherSiteAfterRefusedSubmit() {
        UUID key = firstSubmitWithoutTab("shop.example");
        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "username", "password"),
            LoginForm.Progress.FRESH));
        LoginCardState refused = logins.submit(browser(OWNER), key, STUCK, values().shownOn("shop.example"), ORIGIN);
        assertThat(refused.site()).isEqualTo("coupang.com");

        LoginCardState done = finishOnScreen(key);

        assertThat(filled).isEmpty();
        assertThat(savedValues).isEmpty();
        assertThat(done.notice()).as("새 사이트의 값을 다시 받는다").isEqualTo("reenter");
        assertThat(done.refusedReason()).as("화면을 연 뒤에는 앞 거절을 알리지 않는다").isNull();
        LoginCardState again = logins.submit(browser(OWNER), key, STUCK, values().shownOn("shop.example"), ORIGIN);
        assertThat(savedValues).isEmpty();
        assertThat(again.notice()).isEqualTo("reenter");
        assertThat(again.refusedReason()).as("다시 넣어 달라는 칸에 앞 사이트의 값을 내도 까닭을 알린다").isEqualTo("site_changed");
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).refusedReason()).as("카드를 다시 읽어도").isEqualTo("site_changed");
    }


    @Test
    @DisplayName("원격 화면을 연 채 낸 값이 다른 사이트라 거절된 뒤 다 했어요를 누르면, 로그인이 끝나지 않아 칸이 다시 보여도 앞 거절의 까닭은 사라진다")
    void doneForgetsRefusedReason() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        when(watcher.watch(eq(browser(OWNER)), any(), any())).thenReturn(() -> {
        });
        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "username", "password"),
            LoginForm.Progress.FRESH));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(logins.submit(browser(OWNER), key, STUCK, values().shownOn("shop.example"), ORIGIN).refusedReason()).isEqualTo("site_changed");

        LoginCardState done = logins.done(browser(OWNER), key);

        assertThat(done.fields()).containsExactly("username", "password");
        assertThat(done.refusedReason()).isNull();
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).refusedReason()).as("카드를 다시 읽어도").isNull();
    }


    @Test
    @DisplayName("첫 제출에서 로그인 탭을 열지 못한 뒤 곧바로 화면 열기로 다른 사이트의 탭이 열리면, 로그인을 마쳐도 앞 사이트에서 받은 값을 새 사이트에 저장하지 않는다")
    void heldValuesAreNotSavedToOtherSiteOpenedOnScreen() {
        UUID key = firstSubmitWithoutTab("shop.example");

        LoginCardState done = finishOnScreen(key);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("첫 제출에서 로그인 탭을 열지 못했어도 같은 사이트의 탭이 열려 원격 화면으로 로그인을 마치면 받은 값을 확인 안 됨으로 저장한다")
    void heldValuesAreSavedToSameSiteAfterTabOpensLater() {
        UUID key = firstSubmitWithoutTab("coupang.com");

        LoginCardState done = finishOnScreen(key);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("첫 제출에서 로그인 탭을 열지 못했어도 같은 사이트의 카드에서 비밀번호만 다시 내면 앞서 받은 아이디와 함께 저장한다")
    void heldUsernameJoinsPasswordOfSameSite() {
        UUID key = firstSubmitWithoutTab("coupang.com");
        Map<String, byte[]> typed = new HashMap<>();
        typed.put("password", "typed-pw".getBytes(StandardCharsets.UTF_8));

        CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, new LoginValues(typed).shownOn("coupang.com"), ORIGIN));

        assertThat(savedValues).containsExactly(USER + "/typed-pw");
    }


    @Test
    @DisplayName("첫 제출이 알린 사이트가 로그인 탭의 사이트와 다르면 기본 칸 카드의 사이트가 같아도 값을 넣거나 저장하지 않는다")
    void firstSubmitChecksSiteSentWithValues() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "username", "password"),
            LoginForm.Progress.FRESH));

        LoginCardState state = logins.submit(browser(OWNER), key, STUCK, values().shownOn("shop.example"), ORIGIN);

        assertThat(filled).isEmpty();
        assertThat(state.site()).isEqualTo("coupang.com");
        assertThat(state.step()).isNotEqualTo(LoginStep.WORKING);
        finishOnScreen(key);
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("다른 사이트의 카드에서 낸 값을 거절하는 사이 서버가 이어 가기 단추를 스스로 눌러도 로그인 정보를 확인했다는 줄로 접지 않는다")
    void refusedSubmitDoesNotFoldAfterAutoPress() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "shop.example");
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "안내", 1,
            List.of(new LoginScreenDigest.Text(0, "로그인 알림을 받으시겠어요")),
            List.of(new LoginScreenDigest.Element(2, "button", "button", "", "다음에 하기")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}");
        when(elements.attempt(any(), any(), any(), any())).thenReturn(PressOutcome.PRESSED);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(LOGIN), LoginForm.Progress.FRESH));
        logins.submit(browser(OWNER), key, STUCK, values().shownOn("shop.example"), ORIGIN);
        verify(elements, never()).attempt(any(), any(), any(), any());
        now = now.plusSeconds(1);

        LoginCardState refused = logins.submit(browser(OWNER), key, STUCK, values().shownOn("shop.example"), ORIGIN);

        verify(elements).attempt(any(), any(), any(), any());
        assertThat(refused.step()).isNotEqualTo(LoginStep.WORKING);
        assertThat(refused.working()).isNull();
        assertThat(filled).isEmpty();
        assertThat(refused.refusedReason()).as("사람이 누른 것이 아니라 까닭이 남는다").isEqualTo("site_changed");
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).refusedReason()).as("카드를 다시 읽어도").isEqualTo("site_changed");
    }


    @Test
    @DisplayName("값을 넣기 직전에 다른 사이트로 바뀌어 넣지 않으면 첫 제출이든 다음 제출이든 응답에 까닭이 있고, 다시 내서 넣으면 접히지 않은 카드에서도 까닭이 사라진다")
    void reasonFoundWhileFillingIsShownUntilFilled() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        Judged unsent = new Judged(LoginStep.CREDENTIALS, form(LOGIN, "username", "password"), LoginForm.Progress.FRESH);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(unsent);
        doAnswer(call -> {
            LoginEntry filling = call.getArgument(0);
            filling.refusedReason = LoginCardState.RefusedReason.SITE_CHANGED;
            return Optional.of(unsent);
        }).when(fill).fill(any(), any());

        assertThat(logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN).refusedReason()).as("첫 제출").isEqualTo("site_changed");
        assertThat(logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN).refusedReason()).as("다음 제출").isEqualTo("site_changed");
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.lock.lock();
        try {
            LoginCardState locked = CompletableFuture.supplyAsync(() -> logins.view(browser(OWNER), key, STUCK, ORIGIN)).join();
            assertThat(locked.refusedReason()).as("다른 요청이 처리 중인 사이의 읽기").isEqualTo("site_changed");
            assertThat(locked.fields()).containsExactly("username", "password");
        } finally {
            entry.lock.unlock();
        }

        doAnswer(call -> Optional.of(unsent)).when(fill).fill(any(), any());
        LoginCardState again = logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN);

        assertThat(again.step()).as("접히지 않은 카드").isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.refusedReason()).isNull();
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).refusedReason()).as("카드를 다시 읽어도").isNull();
    }


    @Test
    @DisplayName("값을 넣기 직전에 다른 사이트로 바뀐 화면이 칸 없는 사람 할 일이어도, 카드를 접지 않고 까닭을 돌려주며 까닭을 지운 뒤 처리 중인 사이의 읽기에 다시 나오지 않는다")
    void reasonFoundWhileFillingIsShownOnHumanStep() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set(CREDENTIALS_ANSWER);
        Judged human = new Judged(LoginStep.HUMAN, form(LOGIN), LoginForm.Progress.FRESH);
        doAnswer(call -> {
            LoginEntry filling = call.getArgument(0);
            filling.refusedReason = LoginCardState.RefusedReason.SITE_CHANGED;
            judge.answer.set("{\"login\": true, \"stage\": \"human\", \"method\": \"사람 확인\", \"message\": \"사람인지 확인해 주세요\"}");
            loginTabShows("사람 확인");
            return Optional.of(human);
        }).when(fill).fill(any(), any());

        LoginCardState refused = logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN);

        assertThat(refused.step()).isNotEqualTo(LoginStep.WORKING);
        assertThat(refused.refusedReason()).isEqualTo("site_changed");
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        assertThat(entry.folded).isNull();
        assertThat(entry.viewed.refusedReason()).as("기록에 둔 마지막 카드에는 까닭을 복사하지 않는다").isNull();
        entry.refusedReason = null;
        entry.lock.lock();
        try {
            assertThat(CompletableFuture.supplyAsync(() -> logins.view(browser(OWNER), key, STUCK, ORIGIN)).join().refusedReason()).isNull();
        } finally {
            entry.lock.unlock();
        }
    }


    @Test
    @DisplayName("판단이 실패하면 값을 넣지 않고 큰 화면 단추의 UNKNOWN 이다")
    void judgeFailureIsUnknown() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set(null);

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(filled).isEmpty();
        assertThat(savedValues).as("판단 실패는 접근 제한 화면과 달리 저장하지 않는다").isEmpty();
    }


    @Test
    @DisplayName("첫 제출 뒤 아이디와 비밀번호 칸 화면이면 받은 두 값을 함께 넣고 제출하며, 끝나면 저장한다")
    void credentialsAfterFirstSubmitFills() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}");

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(filled).containsExactly(Map.of("username", USER, "password", SECRET));
        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(savedStatuses).as("받은 값으로 로그인이 끝나 쓸 수 있음").containsExactly(SavedLoginStatus.READY);
        assertThat(judge.runs).as("첫 제출에서 화면 판단은 한 번이다").hasSize(1);
    }


    @Test
    @DisplayName("아이디 뒤 비밀번호 화면의 판단이 뒤에서 늦게 끝나도 그 판단을 기다려 받은 비밀번호를 넣고, 같은 화면을 다시 판단하지 않는다")
    void usernameFirstWaitsForBackgroundJudgment() {
        List<LoginJudgeRun> runs = new CopyOnWriteArrayList<>();
        LoginJudgeRuns slow = run -> {
            runs.add(run);
            if (runs.size() == 1) {
                return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"submit\": 3}");
            }
            // 아이디 뒤 화면의 판단은 카드가 판단 중을 본 뒤에 끝난다
            LockSupport.parkNanos(Duration.ofMillis(200).toNanos());
            return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1, \"submit\": 2}");
        };
        BackgroundTasks threads = new BackgroundTasks() {
            @Override
            public Thread start(String name, Runnable task) {
                return Thread.ofVirtual().start(task);
            }


            @Override
            public Thread unstarted(String name, Runnable task) {
                return Thread.ofVirtual().unstarted(task);
            }
        };
        LoginJudging judging = new LoginJudging(elements, JudgeDoubles.judge(slow), cards, threads, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), clock);
        logins = new BrowserLogins(driver, judging, fill, watcher, mock(LoginKeepRecords.class), cards, BrowserLoginsTest.passthroughSteps(), clock);
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        LoginForm.Progress afterUsername = new LoginForm.Progress("login.coupang.com", Optional.of(LoginStep.USERNAME), 1, Set.of("username"), false);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "password"), afterUsername));
        doAnswer(call -> {
            LoginValues values = call.getArgument(1);
            filled.add(Map.of("fields", String.join(",", new TreeSet<>(values.fields()))));
            if (filled.size() > 1) {
                return Optional.of(new Judged(LoginStep.DONE, form("https://www.coupang.com/"), afterUsername, true));
            }
            when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "", 2, List.of(new LoginScreenDigest.Text(0, "비밀번호")),
                List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호"), new LoginScreenDigest.Element(2, "button", "submit", "", "로그인")),
                List.of())));
            return Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, "password"), afterUsername, true));
        }).when(fill).fill(any(), any());

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(filled).containsExactly(Map.of("fields", "username"), Map.of("fields", "password"));
        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(runs).as("화면마다 판단은 한 번이다").hasSize(2);
    }


    @Test
    @DisplayName("아이디만 먼저 받는 화면이면 아이디만 넣고, 다음 화면에 비밀번호 칸이 보이면 받은 비밀번호를 넣는다")
    void usernameFirstThenPassword() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("로그인");
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"submit\": 3}");
        LoginForm.Progress afterUsername = new LoginForm.Progress("login.coupang.com", Optional.of(LoginStep.USERNAME), 1, Set.of("username"), false);
        doAnswer(call -> {
            LoginValues values = call.getArgument(1);
            filled.add(Map.of("fields", String.join(",", new TreeSet<>(values.fields()))));
            boolean first = filled.size() == 1;
            // 아이디를 넣은 뒤의 화면은 비밀번호 칸만 있고, 그 화면은 아직 판단하지 않아 판정 식 칸을 보인다
            when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.empty());
            return Optional.of(first ? new Judged(LoginStep.CREDENTIALS, form(LOGIN, "password"), afterUsername, true)
                : new Judged(LoginStep.DONE, form("https://www.coupang.com/"), afterUsername, true));
        }).when(fill).fill(any(), any());

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(filled).containsExactly(Map.of("fields", "username"), Map.of("fields", "password"));
        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(savedValues).containsExactly(USER + "/" + SECRET);
        assertThat(judge.runs).as("아이디 뒤 비밀번호 화면은 판정 식 칸으로 넣어 첫 판단 한 번뿐이다").hasSize(1);
    }


    @Test
    @DisplayName("간편 로그인 단추만 있는 화면이면 받은 값을 넣지 않고 그 화면의 선택지 카드로 바뀐다")
    void providersOnlyShowsChoices() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "", 1, List.of(),
            List.of(new LoginScreenDigest.Element(4, "a", "", "", "카카오로 시작하기")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"providers\": [{\"n\": 4, \"site\": \"kakao.com\"}]}");
        when(driver.judge(eq(browser(OWNER)), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN), LoginForm.Progress.FRESH));

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));

        assertThat(filled).isEmpty();
        assertThat(state.providers()).extracting(LoginCardState.Choice::name).containsExactly("카카오");
        assertThat(savedValues).isEmpty();
    }


    @Test
    @DisplayName("REQ7: 받은 아이디와 비밀번호는 판단 입력에 가려져 나가고, 카드 응답과 진행 기록의 글에 없으며, 카드를 닫으면 지운다")
    void heldValuesNeverLeave() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        loginTabShows("Access Denied");
        judge.answer.set("{\"login\": true, \"stage\": \"human\"}");

        LoginCardState state = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values(), ORIGIN));
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        byte[] held = entry.receivedToMask().getLast();

        assertThat(judge.runs.getFirst().input()).doesNotContain(USER).doesNotContain(SECRET).contains(LoginScreenDigest.MASK);
        assertThat(state.toString()).doesNotContain(SECRET).doesNotContain(USER);
        assertThat(ReflectionTestUtils.getField(logins, "entries").toString()).doesNotContain(SECRET);

        logins.end(key, false);

        assertThat(held).containsOnly((byte)0);
        assertThat(entry.receivedToMask()).isEmpty();
        assertThat(savedValues).as("DECISION121 의 확인 안 됨 저장 한 번뿐이고 카드를 닫을 때 다시 저장하지 않는다").hasSize(1);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("카드가 닫히면 판단 전 표시도 빠져, 늦게 온 조회가 기본 칸 카드를 다시 보이지 않는다")
    void closedCardDropsUnjudged() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, browser(OWNER), "coupang.com");
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.empty());

        logins.end(key, false);

        assertThat(logins.view(browser(OWNER), key, STUCK).fields()).isEmpty();
    }
}
