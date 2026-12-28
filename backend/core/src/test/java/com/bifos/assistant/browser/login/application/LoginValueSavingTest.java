package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static org.mockito.Mockito.doAnswer;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.user.infra.AppUserRepository;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import java.util.Set;
import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthMoved;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.IntStream;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("받은 로그인 값의 저장")
class LoginValueSavingTest {

    private static final Long OWNER = 7L;
    private static final Long ORIGIN = 11L;
    private static final String STUCK = "STUCK";
    private static final String SITE = "example.com";
    private static final String HOST = "login.example.com";
    private static final String LOGIN = "https://login.example.com/login";
    private static final String ACCOUNT = "example-id.com";
    private static final String ACCOUNT_HOST = "accounts.example-id.com";
    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");
    private static final BrowserKey BROWSER = browser(OWNER);

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final JudgeDoubles judge = new JudgeDoubles();
    private Instant now = NOW;
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now;
        }
    };
    private final LoginTab tab = new LoginTab("LOGIN1", HOST, () -> {
    }, LOGIN, STUCK, "https://www.example.com/work");
    private LoginCards cards;
    private BrowserLogins logins;
    /** 사람이 원격 화면에 마지막으로 입력한 시각이다. */
    private Optional<Instant> screenInput = Optional.empty();
    /** 뒤에서 돌 판단을 모아 둔다. null 이면 바로 돈다. */
    private List<Runnable> judgesLater;
    private final BackgroundTasks tasks = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            if (judgesLater == null) {
                return JudgeDoubles.NOW.start(name, task);
            }
            judgesLater.add(task);
            return Thread.currentThread();
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return JudgeDoubles.NOW.unstarted(name, task);
        }
    };
    /** 값을 낸 뒤 따라가는 동안 일어난 일이다. */
    private Consumer<LoginEntry> followed = entry -> {
    };


    @BeforeEach
    void setUp() {
        cards = new LoginCards(driver, saved, clock, mock(LoginCardBlocks.class));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(judge.port), cards, tasks, JudgeDoubles.accountPicks(), judge.keepDriver, clock);
        ProviderSteps steps = mock(ProviderSteps.class);
        when(steps.settle(any(), any())).thenAnswer(call -> call.getArgument(1));
        when(steps.screenInput(any())).thenAnswer(call -> screenInput);
        when(steps.afterFill(any(), any())).thenAnswer(call -> {
            followed.accept(call.getArgument(0));
            return call.getArgument(1);
        });
        logins = new BrowserLogins(driver, judging, judge.fill(driver, judging), watcher, mock(LoginKeepRecords.class), cards, steps, clock);
        when(saved.available()).thenReturn(true);
        when(saved.savesFor(OWNER, SITE)).thenReturn(true);
        when(saved.save(anyLong(), anyString(), anyString(), any(), any())).thenReturn(SaveOutcome.SAVED);
        JudgeDoubles.lateSaves(saved);
        when(driver.inspect(BROWSER, STUCK)).thenReturn(Optional.of(form()));
        when(driver.open(BROWSER, STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(BROWSER), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
        when(driver.resumeWork(any(), any())).thenReturn(true);
        when(watcher.watch(any(), any(), any())).thenReturn(() -> {
        });
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(new Judged(LoginStep.DONE, form(), LoginForm.Progress.FRESH));
        when(elements.digest(eq(BROWSER), anyString())).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "a", "", "", "내 정보")), List.of())));
    }


    private static LoginForm form() {
        return new LoginForm(LOGIN, 1, false, List.of(new LoginForm.Field(0, "username", true, false), new LoginForm.Field(1, "password", true, false)));
    }


    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }


    private static LoginValues values() {
        return new LoginValues(new HashMap<>(Map.of("username", bytes("test-user"), "password", bytes("test-secret"))));
    }


    /** 아이디와 비밀번호를 받아 넣은 진행 기록이다. */
    private LoginEntry entry() {
        LoginEntry entry = new LoginEntry(BROWSER, NOW);
        entry.screenInput = () -> screenInput;
        entry.site = SITE;
        entry.tab = tab;
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "test-secret", NOW));
        return entry;
    }


    private void verifyNotSaved() {
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any());
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("끝난 로그인의 값은 확인된 값으로, 사이트가 거부한 로그인의 값은 카드가 닫힐 때 확인 안 됨으로 저장한다")
    void savesFinishedAndRejected() {
        assertThat(cards.save(entry())).isEqualTo(SaveOutcome.SAVED);
        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));

        LoginEntry rejected = entry();
        cards.keepRejected(rejected);
        verify(saved, never()).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
        assertThat(rejected.current).isNotNull();
        cards.saveClosed(rejected);
        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("화면 열기로 마치면 저장할 값을 다시 묻고, 받은 값을 저장했다고 알린다")
    void screenLoginAsksValues() {
        judge.answer.set("{\"login\": false, \"done\": true}");
        UUID key = UUID.randomUUID();
        logins.screen(BROWSER, key, STUCK, ORIGIN);

        LoginCardState asked = logins.done(BROWSER, key);
        assertThat(asked.asksAgain()).isTrue();
        assertThat(logins.withSaving(OWNER, asked).savesLogin()).isTrue();

        LoginCardState done = logins.submit(BROWSER, key, STUCK, values());
        assertThat(done.notice()).isEqualTo("saved");
    }


    @Test
    @DisplayName("사용자가 저장 스위치를 끈 사이트에 화면 열기로 로그인하면 저장할 값을 묻지 않고 바로 끝난다")
    void switchedOffSiteDoesNotAskValues() {
        when(saved.savesFor(OWNER, SITE)).thenReturn(false);
        judge.answer.set("{\"login\": false, \"done\": true}");
        UUID key = UUID.randomUUID();
        logins.screen(BROWSER, key, STUCK, ORIGIN);

        LoginCardState done = logins.done(BROWSER, key);

        assertThat(done.asksAgain()).isFalse();
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(logins.entry(BROWSER, key).orElseThrow().unsaved).isTrue();
        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(strings = {"cert-field", ""})
    @DisplayName("사이트에 넣지 못한 카드의 아이디와 비밀번호를 쥔 채 원격 화면에서 인증서 암호를 내고 끝나면, 어느 것이 로그인 비밀번호인지 몰라 저장하지 않고 다시 묻는다")
    void certificatePasswordIsNotJoinedToHeldUsername(String field) {
        UUID key = submitted(BOT);
        logins.screen(BROWSER, key, STUCK, ORIGIN);
        logins.entry(BROWSER, key).orElseThrow().capture(
            new LoginValues(new HashMap<>(Map.of("password", bytes("cert-secret")))).fromPasswordField(field.isEmpty() ? null : field), NOW.plusSeconds(5), SITE,
            HOST);
        judge.answer.set("{\"login\": false, \"done\": true}");

        assertThat(logins.done(BROWSER, key).notice()).isEqualTo("reenter");
        verifyNotSaved();
    }


    @Test
    @DisplayName("사이트에 내지 않고 쥐기만 한 카드 값이 있어도, 원격 화면의 로그인 화면에서 아이디와 함께 낸 비밀번호를 첫 값으로 받아 저장한다")
    void screenValuesWinOverHeldValues() {
        UUID key = submitted(BOT);
        logins.screen(BROWSER, key, STUCK, ORIGIN);
        LoginEntry entry = logins.entry(BROWSER, key).orElseThrow();
        entry.capture(JudgeDoubles.onLoginPage(entry, new LoginValues(new HashMap<>(Map.of("username", bytes("test-user"), "password",
            bytes("new-secret")))).fromPasswordField("login-field"), NOW), NOW.plusSeconds(5), SITE, HOST);
        judge.answer.set("{\"login\": false, \"done\": true}");
        when(saved.save(anyLong(), anyString(), anyString(), any(), any())).thenReturn(SaveOutcome.SAVED);

        assertThat(logins.done(BROWSER, key).notice()).isEqualTo("saved");
        verify(saved).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.READY));
    }


    private static final String BOT = "{\"login\": true, \"stage\": \"human\"}";
    private static final String HOME = "{\"login\": false, \"done\": false}";


    /** 판단 전 카드에 값을 내 {@code answer} 로 판단된 화면을 만난다. */
    private UUID submitted(String answer) {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, BROWSER, SITE);
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(), LoginForm.Progress.FRESH));
        judge.answer.set(answer);
        logins.submit(BROWSER, key, STUCK, values(), ORIGIN);
        return key;
    }


    @ParameterizedTest
    @ValueSource(strings = {BOT, HOME})
    @DisplayName("첫 제출 뒤 봇 확인 화면이나 로그인하지 않은 홈을 만난 값은 카드가 닫힐 때 확인 안 됨으로 한 번 저장한다")
    void savesUnfinishedOnceOnClose(String screen) {
        UUID key = submitted(screen);
        verifyNotSaved();

        logins.end(key, false);

        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("카드를 다시 만져 기록이 남은 채 값의 수명이 다하면 지우기 전에 확인 안 됨으로 한 번 저장한다")
    void savesOnceWhenValuesExpire() {
        UUID key = submitted(BOT);
        LoginEntry entry = logins.entry(BROWSER, key).orElseThrow();
        ReceivedLogin old = entry.unfinished().iterator().next();
        entry.keepUnfinished(new ReceivedLogin(SITE, HOST, old.username().clone(), old.password().clone(), old.sent(), NOW.minus(Duration.ofMinutes(11)), old.state(),
            null));
        entry.keepUnfinished(JudgeDoubles.sent("later.example.org", "login.later.example.org", "later-user", "later-secret", NOW));

        logins.expire();

        assertThat(logins.entry(BROWSER, key)).as("카드를 다시 만져 기록은 남는다").contains(entry);
        assertThat(entry.unfinished()).as("10분은 받은 값마다 센다. 나중에 받은 다른 사이트의 값은 그대로 쥔다").extracting(ReceivedLogin::site)
            .containsExactly("later.example.org");
        entry.dropUnfinished("later.example.org");
        logins.expire();
        logins.end(key, false);
        verify(saved, times(1)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("늦게 닫힌 카드는 값을 받은 때를 저장소에 넘겨, 그 뒤에 바뀐 저장값을 저장소가 덮지 않게 한다")
    void lateClosePassesReceivedAt() {
        UUID key = submitted(BOT);

        logins.end(key, false);

        verify(saved).saveUnfinished(eq(OWNER), eq(SITE), eq(HOST), any(), eq(NOW));
    }


    @Test
    @DisplayName("거부 카드를 되풀이해 읽어도 저장할 수 있는지는 한 번만 본다")
    void keepsRejectedOnce() {
        LoginEntry entry = entry();

        cards.keepRejected(entry);
        ReceivedLogin kept = kept(entry);
        cards.keepRejected(entry);

        assertThat(kept(entry)).isSameAs(kept);
        verify(saved, times(1)).savesFor(OWNER, SITE);
    }


    private static ReceivedLogin kept(LoginEntry entry) {
        return entry.unfinished().stream().filter(login -> login.from(SITE)).findFirst().orElseThrow();
    }


    @Test
    @DisplayName("같은 값을 사람이 나중에 다시 내 거부되면 받은 때를 새로 적는다")
    void renewsReceivedAt() {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "test-secret", NOW.plusSeconds(5)));

        cards.keepRejected(entry);

        assertThat(kept(entry).at()).isEqualTo(NOW.plusSeconds(5));
    }


    @Test
    @DisplayName("거부된 뒤 다른 값을 내면 앞서 쥔 값의 받은 때는 그대로이고, 새 값이 틀리면 화면이 거부로 바뀌어도 앞서 쥔 값이 남는다")
    void otherValuesKeepFormerReceivedAt() {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "other-secret", NOW.plusSeconds(5)));
        assertThat(kept(entry).at()).isEqualTo(NOW);

        entry.wrong();
        cards.keepRejected(entry);

        assertThat(kept(entry).at()).isEqualTo(NOW);
        assertThat(kept(entry).password()).isEqualTo(bytes("test-secret"));
    }


    @Test
    @DisplayName("아이디를 먼저 받는 사이트에 다시 넣은 아이디가 틀리면 비밀번호를 아직 넣지 않았어도 같은 값으로 보고 저장하지 않는다")
    void wrongUsernameDropsRefilledValues() {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        assertThat(entry.reholdRejected()).isTrue();
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", null, entry.heldAt()));

        entry.wrong();

        StoredLogins stored = StoredLogins.behind(saved, Clock.fixed(NOW, ZoneOffset.UTC));
        cards.saveClosed(entry);
        assertThat(stored.row(SITE)).isNull();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("다시 요청하면 앞서 거부된 값이 아니라 마지막에 낸 값을 다시 넣고, 마지막 값이 틀렸다고 나왔으면 앞서 거부된 값을 넣는다")
    void refillsLastSubmittedValues(boolean wrong) {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "other-secret", NOW.plusSeconds(5)));

        if (wrong) {
            entry.wrong();
        }

        assertThat(refilled(entry)).isEqualTo(wrong ? "test-secret" : "other-secret");
        assertThat(entry.heldAt()).as("서버가 다시 넣은 것이라 받은 때는 그대로다").isEqualTo(wrong ? NOW : NOW.plusSeconds(5));
        StoredLogins stored = StoredLogins.behind(saved, Clock.fixed(NOW.plusSeconds(9), ZoneOffset.UTC));
        cards.saveClosed(entry);
        assertThat(stored.password(SITE)).isEqualTo(wrong ? "test-secret" : "other-secret");
        assertThat(stored.row(SITE).status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("승인 대기에서 다시 요청해 마지막에 낸 값으로 끝나면 그 값만 쓸 수 있음으로 저장한다")
    void retriedLoginStoresLastValues() {
        StoredLogins stored = StoredLogins.behind(saved, Clock.fixed(NOW.plusSeconds(9), ZoneOffset.UTC));
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "other-secret", NOW.plusSeconds(5)));
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", refilled(entry), entry.heldAt()));

        logins.finish(entry);

        assertThat(stored.password(SITE)).isEqualTo("other-secret");
        assertThat(stored.row(SITE).status()).isEqualTo(SavedLoginStatus.READY);
        assertThat(stored.method(SITE)).isEqualTo(LoginMethod.Kind.SITE);
        assertThat(stored.row(SITE).savedAt()).isEqualTo(NOW.plusSeconds(9));
    }


    private static String refilled(LoginEntry entry) {
        entry.keepForRetry();
        entry.startedOver();
        assertThat(entry.reholdRejected()).isTrue();
        return new String(entry.heldCopy(SITE, "password").orElseThrow().get("password").orElseThrow(), StandardCharsets.UTF_8);
    }


    @Test
    @DisplayName("새 비밀번호 화면의 값이 거부돼도 앞서 그 사이트에서 거부돼 쥔 값은 남아 닫힐 때 저장한다")
    void rejectedNewPasswordKeepsEarlierValues() {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        entry.submitted(JudgeDoubles.sent(SITE, HOST, null, "next-secret", NOW));
        entry.newPassword = true;

        cards.keepRejected(entry);

        assertThat(entry.current).isNull();
        assertThat(kept(entry).password()).isEqualTo(bytes("test-secret"));
    }


    @Test
    @DisplayName("다른 사이트의 값을 쥐고 있어도 봇 확인 화면을 만난 사이트의 값을 함께 쥔다")
    void keepsValuesOfEachSite() {
        LoginEntry entry = entry();
        entry.keepUnfinished(JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "a", "b", NOW));
        entry.hold(values(), SITE, NOW);

        entry.keepHeld();

        assertThat(entry.unfinished()).extracting(ReceivedLogin::site).containsExactlyInAnyOrder("example-id.com", SITE);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("거부된 값을 쥔 채 로그인이 끝나면, 그 값으로 끝났을 때는 확인된 값만 저장하고 다른 방법으로 끝났을 때는 확인 안 됨으로 저장한다")
    void rejectedValuesWhenLoginEnds(boolean sameValues) {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        if (!sameValues) {
            entry.forgetValues();
        }

        logins.finish(entry);

        verify(saved, times(1)).save(anyLong(), anyString(), anyString(), any(), any());
        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(sameValues ? SavedLoginStatus.READY : SavedLoginStatus.UNVERIFIED));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("계정 화면에 다시 들러 같은 값을 냈는데 틀렸다고 나왔으면, 다시 요청할 때 앞서 통과한 계정 값도 다시 넣거나 저장할 값으로 옮기지 않는다")
    void wrongAccountValuesAreNotKeptForRetry(boolean wrong) {
        LoginEntry entry = entry();
        LoginMethod.Option option = new LoginMethod.Option("예시", "예시로 로그인", "example-id.com");
        entry.choseProvider(new ProviderStage(option, List.of(option), 0, true));
        entry.provider.accountSite = "example-id.com";
        entry.provider.account = tab;
        entry.provider.receive(JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "a", "b", NOW), false);
        if (wrong) {
            entry.submitted(JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "a", "b", NOW.plusSeconds(5)));
            entry.wrong();
            assertThat(entry.current.state()).isEqualTo(ReceivedLogin.State.WRONG);
        }

        entry.keepForRetry();

        assertThat(entry.unfinished()).hasSize(wrong ? 0 : 1);
    }


    /** 계정 사이트에서 값을 받아 통과한 간편 로그인의 진행 기록이다. */
    private LoginEntry accountPassed() {
        LoginEntry entry = entry();
        LoginMethod.Option option = new LoginMethod.Option("예시", "예시로 로그인", ACCOUNT);
        entry.choseProvider(new ProviderStage(option, List.of(option), 0, true));
        entry.provider.accountSite = ACCOUNT;
        entry.provider.account = new LoginTab("ACCOUNT1", ACCOUNT_HOST, () -> {
        }, null);
        entry.provider.receive(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "first-secret", NOW), false);
        return entry;
    }


    private static List<String> keptPasswords(LoginEntry entry) {
        return entry.unfinished().stream().map(kept -> new String(kept.password(), StandardCharsets.UTF_8)).sorted().toList();
    }


    @ParameterizedTest
    @CsvSource({"a, first-secret, false", ", first-secret, false", "a, other-secret, true", ", other-secret, true", "other, first-secret, true", "other, , true"})
    @DisplayName("다시 들른 계정 화면이 틀렸다고 한 값이 앞서 통과한 값과 같으면 비밀번호만 냈어도 다시 요청에 남기지 않고, 다르면 통과한 값을 남긴다")
    void otherWrongAccountValuesKeepPassedOnes(String username, String password, boolean kept) {
        LoginEntry entry = accountPassed();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, username, password, NOW.plusSeconds(5)));
        entry.wrong();

        entry.keepForRetry();

        assertThat(keptPasswords(entry)).isEqualTo(kept ? List.of("first-secret") : List.of());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("로그인하지 못해 쥔 값과 같은 비밀번호만 다시 내 틀렸다고 나오면 쥔 값을 버리고, 다른 비밀번호면 닫힐 때 확인 안 됨으로 저장한다")
    void wrongPasswordAloneDropsKeptValues(boolean same) {
        LoginEntry entry = entry();
        cards.keepRejected(entry);
        entry.startedOver();
        entry.submitted(JudgeDoubles.sent(SITE, HOST, null, same ? "test-secret" : "other-secret", NOW.plusSeconds(5)));
        entry.wrong();

        cards.saveClosed(entry);

        verify(saved, times(same ? 0 : 1)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("한 계정 사이트의 값이 틀렸다고 나온 뒤 다른 계정 사이트의 값을 원격 화면에서 받아도, 앞 사이트에서는 통과한 값과 다를 때만 통과한 값을 남긴다")
    void accountSitesDoNotMixOnRetry(boolean same) {
        LoginEntry entry = accountPassed();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, null, same ? "first-secret" : "other-secret", NOW.plusSeconds(5)));
        entry.wrong();
        entry.provider.row("example-sso.com");
        entry.provider.accountSite = "example-sso.com";
        entry.provider.account = new LoginTab("ACCOUNT2", "login.example-sso.com", () -> {
        }, null);
        entry.capture(JudgeDoubles.onLoginPage(entry, new LoginValues(Map.of("username", bytes("c"), "password", bytes("second-secret"))), NOW), NOW.plusSeconds(9), "example-sso.com",
            "login.example-sso.com");

        entry.keepForRetry();

        assertThat(keptPasswords(entry)).isEqualTo(same ? List.of("second-secret") : List.of("first-secret", "second-secret"));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("다시 들른 계정 화면에 글 없이 그대로 보인 값의 결과를 모른 채 다시 요청하면, 앞서 통과한 값과 다를 때만 통과한 값을 남긴다")
    void returnedAccountValuesKeepOtherPassedOnes(boolean same) {
        LoginEntry entry = accountPassed();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", same ? "first-secret" : "other-secret", NOW.plusSeconds(5)));
        entry.returnedInPlace();

        entry.keepForRetry();

        assertThat(keptPasswords(entry)).isEqualTo(same ? List.of() : List.of("first-secret"));
    }


    @Test
    @DisplayName("앞서 통과한 계정 값을 다시 내 틀렸다고 나왔으면, 뒤에 다른 값이 또 틀려도 앞 값을 다시 요청에 남기지 않는다")
    void refusedPassedValuesStayRefused() {
        LoginEntry entry = accountPassed();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "first-secret", NOW.plusSeconds(5)));
        entry.wrong();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "other-secret", NOW.plusSeconds(9)));
        entry.wrong();

        entry.keepForRetry();

        assertThat(entry.unfinished()).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("저장값을 넣은 뒤 사람이 같은 아이디만 다시 내고 비밀번호 없이 끝나면 저장값을 확인됨으로 적지 않고, 아무것도 내지 않고 끝나면 적는다")
    void savedValuesAreConfirmedOnlyWithoutNewInput(boolean usernameAgain) {
        LoginEntry entry = new LoginEntry(BROWSER, NOW);
        entry.site = SITE;
        entry.tab = tab;
        entry.savedUsername = bytes("test-user");
        entry.savedValuesSite = SITE;
        if (usernameAgain) {
            entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", null, NOW));
        }

        cards.save(entry);

        verify(saved, times(usernameAgain ? 0 : 1)).recordValuesUsed(OWNER, SITE);
        verifyNotSaved();
    }


    /** 카드로 낸 값 뒤에 그 칸이 글 없이 다시 보이거나 틀렸다고 나온 화면을 판단한다. {@code reopened} 면 제출한 문서가 아니라 새로 연 문서다. */
    private LoginEntry judgedAfterSubmit(String stage, boolean reopened) {
        LoginEntry entry = entry();
        entry.judgeOrigin = ORIGIN;
        entry.credentialsSite = SITE;
        entry.progress = new LoginForm.Progress(HOST, Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "로그인", reopened ? 2 : 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"" + stage + "\", \"username\": 1, \"passwordField\": 2}");
        logins.applied(entry, new Judged(LoginStep.CREDENTIALS, form(), entry.progress));
        return entry;
    }


    @ParameterizedTest
    @CsvSource({"credentials, false, true", "credentials, true, false", "wrong, false, false", "wrong, true, false"})
    @DisplayName("제출한 문서에 칸이 그대로 보였을 뿐인 느린 로그인이 끝나면 확인된 값으로 저장하고, 새로 연 화면이 다시 묻거나 틀렸다고 나온 값은 끝나도 저장하지 않는다")
    void slowAnswerIsNotWrong(String stage, boolean reopened, boolean stores) {
        LoginEntry entry = judgedAfterSubmit(stage, reopened);

        logins.finish(entry);

        verify(saved, times(stores ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("글 없이 그대로 보인 화면을 되풀이해 읽는 동안 틀렸다는 글이 나온 값은 뒤에 글이 사라져도 끝났을 때 저장하지 않는다")
    void wrongAnswerIsNotLowered() {
        LoginEntry entry = judgedAfterSubmit("wrong", false);

        entry.returnedInPlace();
        logins.finish(entry);

        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("글 없이 그대로 보인 채 로그인이 끝나지 않으면 카드가 닫혀도 다시 요청해도 저장하지 않고, 사이트가 거부한 화면으로 바뀌면 확인 안 됨으로 저장한다")
    void returnedValuesWithoutEnd(boolean rejected) {
        LoginEntry entry = judgedAfterSubmit("credentials", false);
        if (rejected) {
            cards.keepRejected(entry);
        }

        entry.keepForRetry();
        cards.saveClosed(entry);

        verify(saved, times(rejected ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.READY));
    }


    @Test
    @DisplayName("새 비밀번호 화면의 값은 글 없이 그대로 보였다가 로그인이 끝나도 저장하지 않는다")
    void slowAnswerNeverStoresNewPassword() {
        LoginEntry changed = judgedAfterSubmit("credentials", false);
        changed.newPassword = true;
        logins.finish(changed);

        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("계정 화면에 글 없이 그대로 보인 값은 원래 사이트로 돌아오면 저장하고, 틀렸다고 나온 값은 돌아와도 저장하지 않는다")
    void accountReturnConfirmsSlowValues(boolean wrong) {
        when(saved.savesFor(OWNER, ACCOUNT)).thenReturn(true);
        LoginEntry entry = accountPassed();
        entry.provider.wipeValues();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "b", NOW));
        entry.returnedInPlace();
        if (wrong) {
            entry.wrong();
        }

        entry.providerReturned(tab, LoginForm.Progress.FRESH);
        cards.save(entry);

        verify(saved, times(wrong ? 0 : 1)).save(eq(OWNER), eq(ACCOUNT), eq(ACCOUNT_HOST), any(), eq(SavedLoginStatus.READY));
    }


    @Test
    @DisplayName("끝난 카드를 읽은 뒤 응답을 내기 전에 카드가 닫혀도, 저장했다는 안내가 그대로 나가고 진행 기록은 남지 않는다")
    void endedNoticeSurvivesCloseAfterView() {
        UUID key = submitted(BOT);
        logins.finish(logins.entry(BROWSER, key).orElseThrow());

        LoginCardState done = logins.view(BROWSER, key, STUCK, ORIGIN);
        logins.end(key, true);

        assertThat(displays().decorate(OWNER, key, done).notice()).isEqualTo("saved");
        assertThat(logins.entry(BROWSER, key)).isEmpty();
    }


    @Test
    @DisplayName("끝을 본 제출이 끝났다고 적는 사이 카드가 닫혀도 저장했다고 알린다")
    void endedNoticeSurvivesCloseAfterFollowed() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, BROWSER, SITE);
        judge.answer.set("{\"login\": false, \"done\": true}");
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(key);
        when(action.userId()).thenReturn(OWNER);
        when(action.conversationId()).thenReturn(30L);
        when(action.originExecutionId()).thenReturn(ORIGIN);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, STUCK, NOW));
        ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
        when(actions.findByPublicId(key)).thenReturn(Optional.of(action));
        ReloginGate gate = mock(ReloginGate.class);
        when(gate.enterCard(OWNER)).thenReturn(true);
        HandoffLoginTurns turns = mock(HandoffLoginTurns.class);
        when(turns.touched(action)).thenReturn(true);
        doAnswer(call -> {
            logins.end(key, true);
            return null;
        }).when(turns).confirmed(action);
        HandoffLoginDisplays displays = displays();
        HandoffLogins api = new HandoffLogins(actions, logins, gate, mock(HandoffRelogins.class), mock(LoginApprovals.class), mock(ProviderLogins.class), turns,
            mock(SimpleAuths.class), mock(LoginCardFollow.class), mock(HandoffButtons.class), mock(HandoffOpenings.class), mock(ConversationNotices.class),
            mock(AppUserRepository.class), mock(TransactionTemplate.class), mock(BackgroundTasks.class), cardKeys(), displays);

        LoginCardState done = api.submit(new CurrentUser(OWNER, "owner@example.com", "주인", 1L, UserRole.MEMBER), 30L, key, values());

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        verify(turns).confirmed(action);
        assertThat(displays.decorate(OWNER, key, done).notice()).isEqualTo("saved");
    }


    @ParameterizedTest
    @CsvSource({"-1, true", "0, false", "5, false", ", true"})
    @DisplayName("글 없이 돌아온 값을 낸 뒤 사람이 원격 화면에 입력하고 로그인이 끝나면 그 값을 저장하지 않고, 입력이 없거나 값을 내기 전이면 저장한다")
    void screenInputAfterReturnedValues(Integer secondsAfter, boolean stores) {
        LoginEntry entry = judgedAfterSubmit("credentials", false);
        screenInput = Optional.ofNullable(secondsAfter).map(NOW::plusSeconds);

        logins.finish(entry);

        verify(saved, times(stores ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("원격 화면의 입력 시각을 알 수 없으면 글 없이 돌아온 값을 저장하지 않는다")
    void unknownScreenInputIsNotSaved() {
        LoginEntry entry = judgedAfterSubmit("credentials", false);
        entry.screenInput = null;

        logins.finish(entry);

        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("계정 사이트의 값이 글 없이 돌아온 뒤 사람이 원격 화면에 입력해 원래 사이트로 돌아오면 그 값을 저장하지 않고, 입력이 없었으면 저장한다")
    void screenInputBeforeAccountReturn(boolean typed) {
        when(saved.savesFor(OWNER, ACCOUNT)).thenReturn(true);
        LoginEntry entry = accountPassed();
        entry.provider.wipeValues();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "b", NOW));
        entry.returnedInPlace();
        screenInput = typed ? Optional.of(NOW.plusSeconds(5)) : Optional.empty();

        entry.providerReturned(tab, LoginForm.Progress.FRESH);
        cards.save(entry);

        verify(saved, times(typed ? 0 : 1)).save(eq(OWNER), eq(ACCOUNT), eq(ACCOUNT_HOST), any(), eq(SavedLoginStatus.READY));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("한 계정 사이트의 값이 글 없이 돌아온 채 화면 열기로 다른 계정 사이트에 로그인하면 뒤 사이트의 값만 저장하고, 앞 값이 통과했으면 둘 다 저장한다")
    void screenOpenedOnOtherAccountSite(boolean returned) {
        String other = "example-sso.com";
        String otherHost = "login.example-sso.com";
        when(saved.savesFor(OWNER, ACCOUNT)).thenReturn(true);
        when(saved.savesFor(OWNER, other)).thenReturn(true);
        LoginEntry entry = accountPassed();
        entry.provider.wipeValues();
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "b", NOW));
        if (returned) {
            entry.returnedInPlace();
        }
        entry.screenOpened();
        entry.provider.row(other);
        entry.provider.accountSite = other;
        entry.provider.account = new LoginTab("ACCOUNT2", otherHost, () -> {
        }, null);
        entry.capture(JudgeDoubles.onLoginPage(entry, new LoginValues(Map.of("username", bytes("c"), "password", bytes("d"))), NOW), NOW.plusSeconds(9), other, otherHost);

        entry.providerReturned(tab, LoginForm.Progress.FRESH);
        cards.save(entry);

        verify(saved, times(returned ? 0 : 1)).save(eq(OWNER), eq(ACCOUNT), eq(ACCOUNT_HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved).save(eq(OWNER), eq(other), eq(otherHost), any(), eq(SavedLoginStatus.READY));
    }


    @Test
    @DisplayName("저장 결과를 정하는 동안 잠금 없이 읽은 카드는 끝났다고 하지 않고, 정한 뒤에는 저장했다는 안내를 실어 끝났다고 한다")
    void endIsShownOnlyWithNotice() {
        LoginEntry entry = entry();
        entry.step = LoginStep.UNKNOWN;
        List<LoginStep> seen = new ArrayList<>();
        when(saved.save(anyLong(), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            seen.add(LoginCards.lastKnown(entry).step());
            return SaveOutcome.SAVED;
        });

        logins.finish(entry);

        assertThat(seen).isNotEmpty().containsOnly(LoginStep.UNKNOWN);
        LoginCardState done = LoginCards.lastKnown(entry);
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.notice()).isEqualTo("saved");
    }


    @Test
    @DisplayName("로그인 탭 없이 보던 멈춘 탭이 승인 뒤 로그인됐다고 나오면, 받은 값이 없으므로 저장하거나 저장했다고 하지 않고 끝낸다")
    void stuckTabEndsWithoutSaving() {
        LoginEntry entry = logins.lockedLoginEntry(BROWSER, UUID.randomUUID());
        entry.lock.unlock();
        LoginScreenDigest digest = new LoginScreenDigest(LOGIN, "로그인", 1, List.of(), List.of(), List.of());
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read("{\"login\": false, \"done\": true}", digest).orElseThrow(), digest, NOW);
        LoginCardState waiting = new LoginCardState(SITE, "예시", LoginStep.HUMAN, List.of(), null, STUCK);
        assertThat(cards.watched(entry, waiting)).as("승인 화면을 보지 않았으면 끝이 아니다").isEqualTo(waiting);
        entry.approvalSeen = true;

        LoginCardState done = cards.watched(entry, waiting);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.notice()).isNull();
        assertThat(entry.finished).isTrue();
        verifyNotSaved();
    }


    @Test
    @DisplayName("사용자가 저장 스위치를 끈 사이트는 거부된 값을 쥐지 않고, 카드도 저장한다거나 닫힐 때 저장한다고 하지 않는다")
    void switchedOffSiteIsNotSaved() {
        when(saved.savesFor(OWNER, SITE)).thenReturn(false);
        LoginEntry entry = entry();
        byte[] password = entry.current.password();

        cards.keepRejected(entry);

        assertThat(entry.keepsUnverified()).isFalse();
        assertThat(entry.current).isNull();
        assertThat(password).containsOnly((byte)0);
        LoginCardState card = new LoginCardState(SITE, "예시", LoginStep.HUMAN, List.of(), null, null).withSite(null, "unverified");
        assertThat(logins.withSaving(OWNER, card).savesLogin()).isFalse();
        assertThat(logins.withSaving(OWNER, card).saved()).isNull();
        cards.saveClosed(entry);
        verifyNotSaved();
    }


    @Test
    @DisplayName("간편 로그인의 계정 화면 카드는 원래 사이트가 아니라 그 계정 사이트의 저장 스위치를 따른다")
    void accountCardFollowsAccountSwitch() {
        when(saved.savesFor(OWNER, ACCOUNT)).thenReturn(false);
        LoginCardState card = new LoginCardState(SITE, "예시", LoginStep.CREDENTIALS, List.of("username", "password"), null, null, null, List.of(),
            new LoginCardState.Provider(ACCOUNT, "예시 계정", "예시 계정"), null);

        assertThat(logins.withSaving(OWNER, card).savesLogin()).isFalse();
        assertThat(logins.withSaving(OWNER, new LoginCardState(SITE, "예시", LoginStep.CREDENTIALS, List.of("username", "password"), null, null)).savesLogin())
            .isTrue();
    }


    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    @DisplayName("카드 제출로 만든 기록과 다시 로그인에서 이어받은 기록 모두, 글 없이 돌아온 값은 원격 화면의 입력 없이 끝나면 저장하고 입력이 있었으면 저장하지 않는다")
    void cardRecordsKnowScreenInput(boolean adopted, boolean typed) {
        UUID key = UUID.randomUUID();
        if (adopted) {
            logins.adopt(key, BROWSER, new Relogin(ReloginOutcome.FAILED, null, false, SITE, LoginStep.CREDENTIALS, LoginForm.Progress.FRESH, tab));
        }
        LoginForm.Progress sent = new LoginForm.Progress(HOST, Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        Judged same = new Judged(LoginStep.CREDENTIALS, form(), sent, true);
        when(driver.fill(eq(BROWSER), eq(tab), any(), any(), any())).thenReturn(same);
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(same);
        when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2}");

        logins.submit(BROWSER, key, STUCK, values(), ORIGIN);
        LoginEntry entry = logins.entry(BROWSER, key).orElseThrow();
        entry.judgeOrigin = ORIGIN;
        logins.followTab(entry, BROWSER);
        assertThat(entry.awaitsAnswer()).as("글 없이 돌아와 결과를 모른다").isTrue();
        screenInput = typed ? Optional.of(NOW.plusSeconds(5)) : Optional.empty();
        logins.finish(entry);

        verify(saved, times(typed ? 0 : 1)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    /** 글 없이 돌아온 값의 화면이 {@code stage} 단계로 바뀌어 다시 판단한 진행 기록이다. */
    private LoginEntry movedOnAfterReturn(String stage, boolean typed) {
        LoginEntry entry = judgedAfterSubmit("credentials", false);
        assertThat(entry.awaitsAnswer()).isTrue();
        screenInput = typed ? Optional.of(NOW.plusSeconds(5)) : Optional.empty();
        when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "확인", 2, List.of(),
            List.of("account".equals(stage) ? new LoginScreenDigest.Element(1, "div", "", "link", "홍길동") : new LoginScreenDigest.Element(1, "input", "text", "", "번호")),
            List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"" + stage + "\", " + ("account".equals(stage) ? "\"accounts\": [1]" : "\"code\": 1") + "}");
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(), entry.progress));
        logins.followTab(entry, BROWSER);
        assertThat(entry.step).isEqualTo("code".equals(stage) ? LoginStep.CODE : "account".equals(stage) ? LoginStep.ACCOUNT : LoginStep.HUMAN);
        return entry;
    }


    @ParameterizedTest
    @CsvSource({"approval, false, true", "code, false, true", "approval, true, false", "code, true, false", "human, false, false",
        "account, false, false"})
    @DisplayName("글 없이 돌아온 값이 승인이나 인증번호 단계로 넘어간 뒤 다시 요청하면 그 값을 다시 넣게 남기고, 사람이 원격 화면에 입력했거나 받아들인 단계가 아니면 남기지 않는다")
    void acceptedValuesSurviveRetry(String stage, boolean typed, boolean kept) {
        LoginEntry entry = movedOnAfterReturn(stage, typed);

        entry.keepForRetry();

        assertThat(keptPasswords(entry)).isEqualTo(kept ? List.of("test-secret") : List.of());
    }


    @ParameterizedTest
    @CsvSource({"approval, false, true", "code, false, true", "approval, true, false", "code, true, false", "human, false, false",
        "account, false, false"})
    @DisplayName("글 없이 돌아온 값이 승인이나 인증번호 단계로 넘어간 뒤 화면을 열어 마치면 그 값을 저장하고, 사람이 원격 화면에 입력했거나 받아들인 단계가 아니면 저장하지 않는다")
    void acceptedValuesSurviveOpeningScreen(String stage, boolean typed, boolean stores) {
        LoginEntry entry = movedOnAfterReturn(stage, typed);

        entry.screenOpened();
        entry.dropDoubted();
        logins.finish(entry);

        verify(saved, times(stores ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("글 없이 돌아온 값이 계정 고르기 화면으로 넘어간 것만으로는 결과를 정하지 않고, 로그인이 끝날 때 다른 입력이 없었으면 저장하고 있었으면 저장하지 않는다")
    void accountChoiceLeavesValuesUnknown(boolean typed) {
        LoginEntry entry = movedOnAfterReturn("account", false);
        assertThat(entry.awaitsAnswer()).isTrue();

        screenInput = typed ? Optional.of(NOW.plusSeconds(5)) : Optional.empty();
        logins.finish(entry);

        verifyConfirmed(typed ? 0 : 1, SITE);
    }


    private void verifyConfirmed(int times, String site) {
        verify(saved, times(times)).save(eq(OWNER), eq(site), anyString(), any(), eq(SavedLoginStatus.READY));
    }


    /** 카드로 아이디와 비밀번호를 사이트에 내고 {@code answer} 로 판단된 화면을 보는 진행 기록이다. */
    private LoginEntry sentByCard(UUID key, String answer) {
        return sentByCard(key, answer, null, NOW);
    }


    /** {@code only} 가 있으면 그 칸만 {@code at} 에 낸다. */
    private LoginEntry sentByCard(UUID key, String answer, String only, Instant at) {
        now = at;
        LoginValues sending = only == null ? values()
            : new LoginValues(new HashMap<>(Map.of(only, bytes("username".equals(only) ? "a" : "first-secret"))));
        LoginForm.Progress sent = new LoginForm.Progress(HOST, Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        when(driver.fill(eq(BROWSER), eq(tab), any(), any(), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(), sent, true));
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(), sent));
        when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "확인", 2, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "번호")), List.of())));
        judge.answer.set(answer);
        LoginEntry entry = logins.lockedLoginEntry(BROWSER, key);
        try {
            entry.judgeOrigin = ORIGIN;
            entry.site = SITE;
            entry.tab = tab;
            // 앞 제출 뒤의 판단에는 넣을 칸이 없다. 새 화면으로 보고 넣게 한다
            entry.shown = null;
            logins.fillAndApply(entry, BROWSER, sending, at);
        } finally {
            entry.lock.unlock();
            now = NOW;
        }
        assertThat(entry.current.state()).isEqualTo(ReceivedLogin.State.SUBMITTED);
        return entry;
    }


    private static final String CODE = "{\"login\": true, \"stage\": \"code\", \"code\": 1}";


    @ParameterizedTest
    @CsvSource({"-1, true", "0, false", "5, false", ", true"})
    @DisplayName("카드로 낸 값의 결과를 보기 전에 사람이 원격 화면에 입력하고 로그인이 끝나면 그 값을 확인된 값으로 저장하지 않고, 입력이 없거나 내기 전이면 저장한다")
    void screenInputBeforeAnswer(Integer secondsAfter, boolean stores) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        screenInput = Optional.ofNullable(secondsAfter).map(NOW::plusSeconds);

        logins.finish(entry);

        verifyConfirmed(stores ? 1 : 0, SITE);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("사이트가 카드 값을 받아들인 단계를 본 뒤의 입력은 남은 인증이라 저장하고, 입력이 그 단계보다 먼저였으면 저장하지 않는다")
    void inputAfterAcceptedStepKeepsValues(boolean before) {
        if (before) {
            screenInput = Optional.of(NOW.plusSeconds(5));
        }
        LoginEntry entry = sentByCard(UUID.randomUUID(), CODE);
        assertThat(entry.step).isEqualTo(LoginStep.CODE);
        screenInput = Optional.of(NOW.plusSeconds(5));

        logins.finish(entry);

        verifyConfirmed(before ? 0 : 1, SITE);
    }


    @ParameterizedTest
    @CsvSource({"example.com, 0, false, false", "example.com, 0, true, false", "other.example.org, 0, false, false", "example.com, -1, false, true"})
    @DisplayName("카드 값의 결과를 보기 전에 다른 대화의 카드가 어느 사이트든 로그인을 끝내면 그 카드가 닫혔어도 저장하지 않고, 값을 내기 전에 끝난 로그인이면 저장한다")
    void otherCardFinishedFirst(String site, int secondsAfter, boolean closed, boolean stores) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        UUID otherKey = UUID.randomUUID();
        LoginEntry other = logins.lockedLoginEntry(BROWSER, otherKey);
        other.lock.unlock();
        other.site = site;
        other.tab = tab;
        now = NOW.plusSeconds(secondsAfter);
        logins.finish(other);
        now = NOW;
        if (closed) {
            logins.end(otherKey, true);
        }

        logins.finish(entry);

        verifyConfirmed(stores ? 1 : 0, SITE);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("같은 사이트의 다른 카드가 휴대폰 승인을 기다리는 동안 로그인이 끝나면 어느 값으로 끝났는지 몰라 저장하지 않고, 기다리는 카드가 없으면 저장한다")
    void otherCardWaitsForApproval(boolean waiting) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        LoginEntry other = logins.lockedLoginEntry(BROWSER, UUID.randomUUID());
        other.lock.unlock();
        other.site = SITE;
        other.tab = tab;
        other.step = LoginStep.HUMAN;
        other.approvalSeen = waiting;

        logins.finish(entry);

        verifyConfirmed(waiting ? 0 : 1, SITE);
    }


    @ParameterizedTest
    @CsvSource({"CODE, -5, false", "UNKNOWN, -5, false", "CREDENTIALS, -5, true", "CREDENTIALS, 0, false", "WRONG, -5, true", "REJECTED, -5, true", "REJECTED, 0, false", "REJECTED, 5, false"})
    @DisplayName("값을 낸 다른 카드가 번호를 기다리거나 결과를 모르는 채 열려 있으면 저장하지 않고, 앞서 내고 비밀번호를 다시 묻거나 사이트가 거부한 화면에 머물면 저장한다")
    void otherCardStillGoing(LoginStep step, int filledAfter, boolean stores) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        LoginEntry other = logins.lockedLoginEntry(BROWSER, UUID.randomUUID());
        other.lock.unlock();
        other.site = "other.example.org";
        other.tab = tab;
        other.step = step;
        other.filledAt = NOW.plusSeconds(filledAfter);

        logins.finish(entry);

        verifyConfirmed(stores ? 1 : 0, SITE);
    }


    @ParameterizedTest
    @EnumSource(value = LoginStep.class, names = {"REJECTED", "CREDENTIALS", "WRONG"})
    @DisplayName("거부되거나 다시 묻는 카드에서 값을 다시 내면, 넣는 동안과 새 화면을 판단하는 동안 다른 카드는 끝날 수 있는 로그인으로 보고, 다시 거부되면 세지 않는다")
    void refillingCardMayFinishUntilJudged(LoginStep before) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        entry.step = before;
        // 앞 제출 뒤의 판단에는 넣을 칸이 없다. 새 화면으로 보고 넣게 한다
        entry.shown = null;
        Instant later = NOW.plusSeconds(1);
        assertThat(entry.mayFinish(later)).as("다시 내기 전").isFalse();
        List<Boolean> seen = new ArrayList<>();
        followed = each -> {
            assertThat(each.step).as("넣는 동안 남은 앞 단계").isEqualTo(before);
            seen.add(each.mayFinish(later));
        };
        LoginForm.Progress sent = entry.progress;
        when(driver.fill(eq(BROWSER), eq(tab), any(), any(), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form(), sent, true));
        judge.answer.set("{\"login\": true, \"stage\": \"rejected\"}");
        judgesLater = new ArrayList<>();

        LoginCardState state = logins.fillAndApply(entry, BROWSER, values(), NOW);

        assertThat(entry.submits).as("값을 두 번 냈다").isEqualTo(2);
        assertThat(seen).containsOnly(true).isNotEmpty();
        assertThat(state.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(entry.mayFinish(later)).as("판정 식이 로그인 칸으로 봤어도 판단이 끝나지 않았다").isTrue();

        judgesLater.forEach(Runnable::run);
        logins.followTab(entry, BROWSER);

        assertThat(entry.step).isEqualTo(LoginStep.REJECTED);
        assertThat(entry.mayFinish(later)).as("다시 거부됐다").isFalse();
    }


    @ParameterizedTest
    @EnumSource(value = LoginStep.class, names = {"CREDENTIALS", "WRONG"})
    @DisplayName("값을 다시 낸 뒤 화면을 읽지 못해 판단하지 못했으면 다른 카드는 끝날 수 있는 로그인으로 보고, 다시 읽어 거부로 판단하면 세지 않는다")
    void refilledCardMayFinishWhenScreenIsUnread(LoginStep formStep) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        entry.step = LoginStep.REJECTED;
        // 앞 제출 뒤의 판단에는 넣을 칸이 없다. 새 화면으로 보고 넣게 한다
        entry.shown = null;
        Instant later = NOW.plusSeconds(1);
        LoginScreenDigest screen = elements.digest(BROWSER, "LOGIN1").orElseThrow();
        followed = each -> when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.empty());
        LoginForm.Progress sent = entry.progress;
        when(driver.fill(eq(BROWSER), eq(tab), any(), any(), any())).thenReturn(new Judged(formStep, form(), sent, true));
        judge.answer.set("{\"login\": true, \"stage\": \"rejected\"}");

        logins.fillAndApply(entry, BROWSER, values(), NOW);

        assertThat(entry.submits).as("값을 두 번 냈다").isEqualTo(2);
        assertThat(entry.step).as("판정 식의 단계만 있다").isEqualTo(formStep);
        assertThat(entry.mayFinish(later)).isTrue();

        when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.of(screen));
        logins.followTab(entry, BROWSER);

        assertThat(entry.step).isEqualTo(LoginStep.REJECTED);
        assertThat(entry.mayFinish(later)).as("다시 거부됐다").isFalse();
    }


    @Test
    @DisplayName("값을 넣은 뒤 화면을 따라가는 동안에도 다른 카드는 이 카드가 값을 낸 것을 안다")
    void fillingIsSeenWhileFollowing() {
        List<Boolean> seen = new ArrayList<>();
        followed = each -> seen.add(each.mayFinish(NOW));

        sentByCard(UUID.randomUUID(), BOT);

        assertThat(seen).containsOnly(true).isNotEmpty();
    }


    @ParameterizedTest
    @CsvSource({"waiting, false", "ended, false", "handedBack, false", "before, true"})
    @DisplayName("값을 낸 뒤 다른 대화의 간편인증이 승인을 기다리거나 끝났거나 비서가 이어서 마칠 수 있으면 저장하지 않고, 값을 내기 전에 끝났으면 저장한다")
    void simpleAuthMovedFirst(String when, boolean stores) {
        now = NOW.minusSeconds(5);
        logins.simpleAuthMoved(new SimpleAuthMoved(OWNER, "other.example.org", true));
        if ("before".equals(when)) {
            logins.simpleAuthMoved(new SimpleAuthMoved(OWNER, "other.example.org", false));
        }
        if ("handedBack".equals(when)) {
            logins.simpleAuthMoved(new SimpleAuthMoved(OWNER, "other.example.org", false, NOW.plusSeconds(600)));
        }
        now = NOW;
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        if ("ended".equals(when)) {
            logins.simpleAuthMoved(new SimpleAuthMoved(OWNER, "other.example.org", false));
        }

        logins.finish(entry);

        verifyConfirmed(stores ? 1 : 0, SITE);
    }


    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    @DisplayName("아이디를 먼저 낸 로그인에서 비밀번호를 내기 전에 사람이 원격 화면에 입력했으면 두 값이 한 쌍인지 몰라 저장하지 않고, 입력이 없었으면 저장한다")
    void typedBetweenNameAndPassword(boolean typed, boolean stores) {
        UUID key = UUID.randomUUID();
        sentByCard(key, BOT, "username", NOW.minusSeconds(10));
        screenInput = typed ? Optional.of(NOW.minusSeconds(5)) : Optional.empty();
        LoginEntry entry = sentByCard(key, BOT, "password", NOW);
        assertThat(entry.submits).as("아이디와 비밀번호를 따로 넣었다").isEqualTo(2);
        assertThat(entry.current.whole()).isTrue();

        logins.finish(entry);

        verifyConfirmed(stores ? 1 : 0, SITE);
    }


    @Test
    @DisplayName("사이트가 받아들인 앞 값을 지우고 새로 시작한 뒤 저장한 값을 넣고 다른 방법으로 인증하면, 앞 값을 받아들였다는 기록이 남지 않아 저장한 값을 확인된 값으로 적지 않는다")
    void startingOverForgetsAcceptance() {
        LoginEntry entry = sentByCard(UUID.randomUUID(), CODE);
        entry.startedOver();
        entry.step = LoginStep.HUMAN;
        entry.savedFilledOn(SITE);

        entry.choseOtherWay();
        logins.finish(entry);

        verify(saved, never()).recordValuesUsed(anyLong(), anyString());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("카드 값의 결과를 보기 전에 저장한 로그인의 자동 로그인이 끝났으면 카드 값을 확인된 값으로 저장하지 않고, 없었으면 저장한다")
    void savedLoginFinishedFirst(boolean used) {
        LoginEntry entry = sentByCard(UUID.randomUUID(), BOT);
        when(saved.usedSince(OWNER, NOW)).thenReturn(used);

        logins.finish(entry);

        verifyConfirmed(used ? 0 : 1, SITE);
    }


    @ParameterizedTest
    @CsvSource({"true, false, true", "false, false, false", "true, true, false"})
    @DisplayName("값을 내고 따라가는 동안 원래 사이트로 돌아왔다가 같은 계정 화면이 다시 떠 다른 값이 틀려도 앞 값은 통과한 값으로 남고, 돌아온 적이 없거나 사람이 입력했으면 남지 않는다")
    void returnedWhileFollowingPassesValues(boolean returned, boolean typed, boolean kept) {
        LoginEntry entry = accountPassed();
        entry.provider.wipeValues();
        LoginTab account = new LoginTab("ACCOUNT1", ACCOUNT_HOST, () -> {
        }, "https://accounts.example-id.com/login");
        entry.provider.account = account;
        entry.provider.fresh = true;
        LoginForm.Progress sent = new LoginForm.Progress(ACCOUNT_HOST, Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        LoginForm accountForm = new LoginForm("https://accounts.example-id.com/login", 1, false, form().fields());
        when(driver.fill(eq(BROWSER), eq(account), any(), any(), any())).thenReturn(new Judged(LoginStep.UNKNOWN, accountForm, sent, true));
        followed = each -> {
            if (typed) {
                screenInput = Optional.of(NOW.plusSeconds(5));
            }
            if (returned) {
                each.providerReturned(tab, LoginForm.Progress.FRESH);
                each.provider.returned = null;
            }
        };
        entry.screenInput = () -> screenInput;
        judge.answer.set(BOT);
        logins.fillAndApply(entry, BROWSER, new LoginValues(new HashMap<>(Map.of("username", bytes("a"), "password", bytes("first-secret")))), NOW);
        assertThat(entry.submits).as("카드 값을 실제로 넣었다").isEqualTo(1);
        assertThat(entry.finished).isFalse();
        followed = each -> {
        };
        if (!returned) {
            entry.wrong();
        }
        entry.submitted(JudgeDoubles.sent(ACCOUNT, ACCOUNT_HOST, "a", "other-secret", NOW.plusSeconds(9)));
        entry.wrong();

        entry.keepForRetry();

        assertThat(keptPasswords(entry)).isEqualTo(kept ? List.of("first-secret") : List.of());
    }


    private HandoffLoginDisplays displays() {
        LoginSiteDisplays names = mock(LoginSiteDisplays.class);
        when(names.forSite(anyString(), any())).thenReturn(new LoginSiteDisplay("예시", null));
        when(names.name(anyString(), any())).thenReturn("예시");
        return new HandoffLoginDisplays(mock(ConnectorActionRepository.class), names, mock(TransactionTemplate.class), logins, clock, mock(BrowserLeftTabs.class),
            cardKeys());
    }


    @Test
    @DisplayName("로그인을 처음부터 다시 시작하면 카드로 냈거나 원격 화면에서 받은 앞선 값도, 앞서 넣은 저장값도 이번 로그인을 끝낸 값이 아니다")
    void startedOverLeavesNoFinishedValues() {
        LoginEntry entry = entry();
        entry.wipeCurrent();
        entry.capture(JudgeDoubles.onLoginPage(entry, new LoginValues(Map.of("username", bytes("test-user"), "password", bytes("screen-secret"))), NOW), NOW, SITE, HOST);
        assertThat(entry.captured.get()).isNotNull();
        entry.savedValuesSite = SITE;

        entry.startedOver();

        assertThat(entry.captured.get()).isNull();
        assertThat(entry.finishedWith()).isEmpty();
        assertThat(cards.save(entry)).isEqualTo(SaveOutcome.SKIPPED);
        verify(saved, never()).recordValuesUsed(any(), any());
    }


    @Test
    @DisplayName("원격 화면에서 받아 아직 거두지 않은 값도 카드 글과 판단 입력에서 가린다")
    void masksCapturedValues() {
        LoginEntry entry = entry();
        entry.wipeCurrent();
        entry.capture(JudgeDoubles.onLoginPage(entry, new LoginValues(Map.of("username", bytes("test-user"), "password", bytes("screen-secret"))), NOW), NOW, SITE, HOST);

        assertThat(LoginJudging.held(entry)).contains("test-user", "screen-secret");
    }


    @Test
    @DisplayName("10분이 지난 값을 보는 점검은 그사이 계정 사이트의 자리가 늘어도 멈추지 않는다")
    void outlivedCheckSurvivesNewAccountRows() throws Exception {
        LoginEntry entry = entry();
        LoginMethod.Option option = new LoginMethod.Option("예시", "예시로 로그인", "example-id.com");
        ProviderStage stage = new ProviderStage(option, List.of(option), 0, true);
        entry.provider = stage;
        CompletableFuture<Void> adding = CompletableFuture.runAsync(() -> IntStream.range(0, 20_000)
            .forEach(n -> stage.receive(JudgeDoubles.sent("example" + n + ".com", "www.example" + n + ".com", "a", "b", NOW), false)));

        while (!adding.isDone()) {
            assertThat(entry.valuesOutlived(NOW)).isFalse();
        }
        adding.get();
    }

}
