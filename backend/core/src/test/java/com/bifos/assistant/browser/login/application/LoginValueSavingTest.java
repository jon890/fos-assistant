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
import static org.mockito.Mockito.CALLS_REAL_METHODS;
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
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.application.dto.ValueSavingState;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.browser.login.application.port.LoginValueRules;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginJudgment.ValueSaving;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginValueAnswers;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.IntStream;
import java.util.concurrent.CompletableFuture;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("로그인 값을 저장해도 되는지의 검사")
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
    private final LoginValueRules rules = mock(LoginValueRules.class);
    private final LoginSubmitWatch watcher = mock(LoginSubmitWatch.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final JudgeDoubles judge = new JudgeDoubles();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final LoginTab tab = new LoginTab("LOGIN1", HOST, () -> {
    }, LOGIN, STUCK, "https://www.example.com/work");
    private final LoginValueSaving saving = new LoginValueSaving(saved, rules);
    private LoginCards cards;
    private BrowserLogins logins;
    /** 사람이 원격 화면에 마지막으로 입력한 시각이다. */
    private Optional<Instant> screenInput = Optional.empty();


    @BeforeEach
    void setUp() {
        cards = new LoginCards(driver, saved, saving, clock, mock(LoginCardBlocks.class));
        // 판단의 답을 고치지 않는 판단기다. 저장해도 되는지의 칸은 테스트가 정한 그대로다
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(judge.port), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), judge.keepDriver, clock);
        ProviderSteps steps = mock(ProviderSteps.class);
        when(steps.settle(any(), any())).thenAnswer(call -> call.getArgument(1));
        when(steps.screenInput(OWNER)).thenAnswer(call -> screenInput);
        when(steps.afterFill(any(), any())).thenAnswer(call -> call.getArgument(1));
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
    private LoginEntry entry(ValueSaving answer) {
        LoginEntry entry = new LoginEntry(BROWSER, NOW);
        entry.screenInput = () -> screenInput;
        entry.site = SITE;
        entry.tab = tab;
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "test-secret", NOW));
        entry.noteValueSaving(HOST, LoginJudgment.notLogin().withValueSaving(answer));
        return entry;
    }


    /** 끝난 카드에 실리는 저장하지 않은 까닭이다. */
    private String reasonOf(LoginEntry entry) {
        entry.finished = true;
        return saving.state(OWNER, entry.saving, entry, new LoginCardState(SITE, "예시", LoginStep.DONE, List.of(), null, null)).reason();
    }


    private void verifyNotSaved() {
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any());
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("저장해도 된다는 답이면 끝난 로그인과 사이트가 거부한 로그인의 값을 저장한다")
    void savesWhenAllowed() {
        assertThat(cards.save(entry(ValueSaving.ALLOWED))).isEqualTo(SaveOutcome.SAVED);
        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));

        LoginEntry rejected = entry(ValueSaving.ALLOWED);
        cards.keepRejected(rejected);
        verify(saved, never()).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
        assertThat(rejected.current).isNotNull();
        cards.saveClosed(rejected);
        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("저장하지 말라는 답이거나 답이 없으면 끝난 로그인도 사이트가 거부한 로그인도 저장하지 않고 받은 값을 지운다")
    void doesNotSaveWithoutPermission(boolean never) {
        ValueSaving answer = never ? ValueSaving.NEVER : null;
        LoginEntry done = entry(answer);
        byte[] password = done.current.password();

        assertThat(cards.save(done)).isEqualTo(SaveOutcome.WITHHELD);
        done.wipe();
        assertThat(password).containsOnly((byte)0);
        assertThat(reasonOf(done)).isEqualTo(never ? ValueSavingState.Reason.FINANCIAL : ValueSavingState.Reason.UNJUDGED);

        LoginEntry rejected = entry(answer);
        cards.keepRejected(rejected);
        assertThat(rejected.current).isNull();
        verifyNotSaved();
    }


    @Test
    @DisplayName("작업 지식의 표시는 저장해도 된다는 판단보다 앞서고, 작업 지식을 읽지 못해도 저장하지 않는다")
    void rulesBeatJudgment() {
        when(rules.never(SITE)).thenReturn(true);
        LoginEntry marked = entry(ValueSaving.ALLOWED);
        assertThat(cards.save(marked)).isEqualTo(SaveOutcome.WITHHELD);
        assertThat(reasonOf(marked)).isEqualTo(ValueSavingState.Reason.FINANCIAL);

        LoginValueRules broken = mock(LoginValueRules.class);
        when(broken.never(anyString())).thenThrow(new IllegalStateException("읽기 실패"));
        LoginEntry unread = entry(ValueSaving.ALLOWED);
        SaveOutcome outcome = new LoginValueSaving(saved, broken).save(unread, JudgeDoubles.sent(SITE, HOST, "a", "b", NOW));
        assertThat(outcome).isEqualTo(SaveOutcome.WITHHELD);
        assertThat(unread.withheldSites).containsExactly(SITE);
        assertThat(unread.saving.answer(SITE)).as("표시를 읽지 못하면 답이 없는 것이다").isNull();
        verifyNotSaved();
    }


    @Test
    @DisplayName("한 번이라도 저장하지 말라는 답이 나오면 뒤에 저장해도 된다는 답이 와도 끝까지 저장하지 않는다")
    void neverSticks() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        entry.noteValueSaving(HOST, LoginJudgment.notLogin().withValueSaving(ValueSaving.NEVER));
        entry.noteValueSaving(HOST, LoginJudgment.notLogin().withValueSaving(ValueSaving.ALLOWED));

        assertThat(cards.save(entry)).isEqualTo(SaveOutcome.WITHHELD);
        verifyNotSaved();
    }


    @Test
    @DisplayName("로그인 주소와 도메인이 다른 서비스 화면의 저장하지 말라는 답은 원래 사이트에도 걸리고, 제공자 화면의 답은 제공자에만 걸린다")
    void neverOfServiceScreenReachesLoginSite() {
        LoginEntry moved = entry(ValueSaving.ALLOWED);
        moved.noteValueSaving("www.example-service.com", LoginJudgment.notLogin().withValueSaving(ValueSaving.NEVER));
        assertThat(moved.saving.allowed(SITE)).isFalse();

        LoginEntry provider = entry(ValueSaving.ALLOWED);
        provider.noteValueSaving("accounts.example-id.com", LoginJudgment.notLogin(new LoginJudgment.Flow(false, LoginJudgment.Service.PROVIDER, false, null), null, null)
            .withValueSaving(ValueSaving.NEVER));
        assertThat(provider.saving.allowed(SITE)).isTrue();
        assertThat(provider.saving.allowed("example-id.com")).isFalse();
    }


    @Test
    @DisplayName("저장해도 된다는 답은 다른 사이트로 넓히지 않는다")
    void allowedStaysOnItsSite() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);

        assertThat(saving.allowed(entry, "example-id.com")).isFalse();
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"login\": false, \"done\": true, \"value_saving\": \"never\"}", "{\"login\": false, \"done\": true}",
        "{\"login\": false, \"done\": true, \"value_saving\": \"maybe\"}"})
    @DisplayName("저장하지 않는 사이트를 화면 열기로 마치면 값을 다시 묻지 않고 저장 없이 끝내고 하던 일로 돌아간다")
    void screenLoginEndsWithoutReenter(String answer) {
        judge.answer.set(answer);
        UUID key = UUID.randomUUID();
        logins.screen(BROWSER, key, STUCK, ORIGIN);

        LoginCardState done = logins.done(BROWSER, key);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.asksAgain()).isFalse();
        assertThat(done.fields()).isEmpty();
        assertThat(logins.withSaving(OWNER, key, done).valueSaving()).isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED,
            answer.contains("never") ? ValueSavingState.Reason.FINANCIAL : ValueSavingState.Reason.UNJUDGED, false));
        logins.end(key, true);
        verify(driver).resumeWork(BROWSER, tab);
        verifyNotSaved();
    }


    @Test
    @DisplayName("저장하는 사이트를 화면 열기로 마치면 지금처럼 값을 다시 묻고, 받은 값을 저장했다고 알린다")
    void screenLoginStillAsksWhenAllowed() {
        judge.answer.set("{\"login\": false, \"done\": true, \"value_saving\": \"allowed\"}");
        UUID key = UUID.randomUUID();
        logins.screen(BROWSER, key, STUCK, ORIGIN);

        LoginCardState asked = logins.done(BROWSER, key);
        assertThat(asked.asksAgain()).isTrue();
        assertThat(logins.withSaving(OWNER, key, asked).valueSaving().state()).isEqualTo(ValueSavingState.SAVED);

        LoginCardState done = logins.submit(BROWSER, key, STUCK, values());
        assertThat(done.notice()).isEqualTo("saved");
        assertThat(logins.withSaving(OWNER, key, done).valueSaving()).isEqualTo(new ValueSavingState(ValueSavingState.SAVED, null, false));
    }


    @Test
    @DisplayName("화면을 판단하기 전 카드는 아직 모름이고, 작업 지식의 표시가 있거나 스위치가 꺼졌으면 저장하지 않음이다")
    void stateBeforeJudgment() {
        LoginCardState card = new LoginCardState(SITE, "예시", LoginStep.CREDENTIALS, List.of("username", "password"), null, null);
        assertThat(saving.state(OWNER, new LoginValueAnswers(), null, card)).isEqualTo(new ValueSavingState(ValueSavingState.UNKNOWN, null, false));

        when(saved.savesFor(OWNER, SITE)).thenReturn(false);
        assertThat(saving.state(OWNER, new LoginValueAnswers(), null, card)).isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED, null, false));

        when(saved.savesFor(OWNER, SITE)).thenReturn(true);
        when(rules.never(SITE)).thenReturn(true);
        assertThat(saving.state(OWNER, new LoginValueAnswers(), null, card)).isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false));
    }


    @Test
    @DisplayName("전에 저장한 값이 있는 금융 사이트의 카드는 그 값을 넣지 않았다고 알리고 저장한 줄은 건드리지 않는다")
    void tellsStoredValuesAreUnused() {
        when(saved.target(OWNER, SITE)).thenReturn(Optional.of(new SavedLoginTarget(HOST, 0, null)));
        LoginEntry entry = entry(ValueSaving.NEVER);
        entry.savedFilled = true;
        LoginCardState card = new LoginCardState(SITE, "예시", LoginStep.CREDENTIALS, List.of("username", "password"), null, null);

        assertThat(saving.state(OWNER, entry.saving, entry, card)).isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, true));
        assertThat(cards.savedRefillable(entry)).isFalse();
        assertThat(cards.savedRefill(entry, List.of("password"))).isEmpty();
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(saved, never()).markAttempt(anyLong(), anyString());
    }


    private static final String BOT = "{\"login\": true, \"stage\": \"human\", \"value_saving\": \"allowed\"}";
    private static final String HOME = "{\"login\": false, \"done\": false, \"value_saving\": \"allowed\"}";


    /** 판단 전 카드에 값을 내 {@code answer} 로 판단된 화면을 만난다. */
    private UUID submitted(String answer, Relogin before) {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, BROWSER, SITE, before);
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(), LoginForm.Progress.FRESH));
        judge.answer.set(answer);
        logins.submit(BROWSER, key, STUCK, values(), ORIGIN);
        return key;
    }


    @ParameterizedTest
    @ValueSource(strings = {BOT, HOME})
    @DisplayName("첫 제출 뒤 봇 확인 화면이나 로그인하지 않은 홈을 만난 값은 카드가 닫힐 때 확인 안 됨으로 한 번 저장한다")
    void savesUnfinishedOnceOnClose(String screen) {
        UUID key = submitted(screen, Relogin.skipped(SITE));
        verifyNotSaved();

        logins.end(key, false);

        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @ParameterizedTest
    @ValueSource(strings = {BOT, HOME})
    @DisplayName("봇 확인 화면이나 로그인하지 않은 홈 뒤에 저장하지 말라는 답이 오면 끝나도, 그냥 닫혀도 저장소를 건드리지 않는다")
    void lateNeverLeavesNothing(String screen) {
        for (boolean finished : new boolean[] {true, false}) {
            UUID key = submitted(screen, Relogin.skipped(SITE));
            LoginEntry entry = logins.entry(BROWSER, key).orElseThrow();
            assertThat(entry.keepsUnverified()).isTrue();
            entry.noteValueSaving("www.example-service.com", LoginJudgment.notLogin().withValueSaving(ValueSaving.NEVER));

            LoginCardState card = new LoginCardState(SITE, "예시", LoginStep.HUMAN, List.of(), null, null).withSite(null, entry.savedMark());
            assertThat(logins.withSaving(OWNER, key, card).saved()).as("저장하지 않을 값은 저장한다고 알리지 않는다").isNull();
            if (finished) {
                logins.finish(entry);
                assertThat(logins.withSaving(OWNER, key, new LoginCardState(SITE, "예시", LoginStep.DONE, List.of(), null, null)).valueSaving())
                    .isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false));
            }
            logins.end(key, finished);
        }
        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(strings = {"allowed", "never", "none"})
    @DisplayName("카드를 다시 만져 기록이 남은 채 값의 수명이 다하면 지우기 전에 그때까지의 답으로 한 번 저장하고, 저장하지 말라는 답이 있었거나 답이 없으면 저장하지 않는다")
    void savesOnceWhenValuesExpire(String answer) {
        UUID key = submitted("none".equals(answer) ? BOT.replace(", \"value_saving\": \"allowed\"", "") : BOT, Relogin.skipped(SITE));
        LoginEntry entry = logins.entry(BROWSER, key).orElseThrow();
        if ("never".equals(answer)) {
            entry.noteValueSaving(HOST, LoginJudgment.notLogin().withValueSaving(ValueSaving.NEVER));
        }
        ReceivedLogin old = entry.unfinished().iterator().next();
        entry.keepUnfinished(new ReceivedLogin(SITE, HOST, old.username().clone(), old.password().clone(), old.sent(), NOW.minus(Duration.ofMinutes(11)), old.state()));
        entry.keepUnfinished(JudgeDoubles.sent("later.example.org", "login.later.example.org", "later-user", "later-secret", NOW));

        logins.expire();

        assertThat(logins.entry(BROWSER, key)).as("카드를 다시 만져 기록은 남는다").contains(entry);
        assertThat(entry.unfinished()).as("10분은 받은 값마다 센다. 나중에 받은 다른 사이트의 값은 그대로 쥔다").extracting(ReceivedLogin::site)
            .containsExactly("later.example.org");
        entry.dropUnfinished("later.example.org");
        logins.expire();
        logins.end(key, false);
        verify(saved, times("allowed".equals(answer) ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("늦게 닫힌 카드는 값을 받은 때를 저장소에 넘겨, 그 뒤에 바뀐 저장값을 저장소가 덮지 않게 한다")
    void lateClosePassesReceivedAt() {
        UUID key = submitted(BOT, Relogin.skipped(SITE));

        logins.end(key, false);

        verify(saved).saveUnfinished(eq(OWNER), eq(SITE), eq(HOST), any(), eq(NOW));
    }


    @Test
    @DisplayName("거부 카드를 되풀이해 읽어도 저장할 수 있는지는 한 번만 보고, 그사이 저장하지 말라는 답이 나오면 쥔 값을 지운다")
    void keepsRejectedOnce() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);

        cards.keepRejected(entry);
        ReceivedLogin kept = kept(entry);
        cards.keepRejected(entry);

        assertThat(kept(entry)).isSameAs(kept);
        verify(saved, times(1)).savesFor(OWNER, SITE);
        entry.noteValueSaving(HOST, LoginJudgment.notLogin().withValueSaving(ValueSaving.NEVER));
        cards.keepRejected(entry);
        assertThat(entry.keepsUnverified()).isFalse();
        assertThat(entry.current).isNull();
    }


    private static ReceivedLogin kept(LoginEntry entry) {
        return entry.unfinished().stream().filter(login -> login.from(SITE)).findFirst().orElseThrow();
    }


    @Test
    @DisplayName("같은 값을 사람이 나중에 다시 내 거부되면 받은 때를 새로 적는다")
    void renewsReceivedAt() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        cards.keepRejected(entry);
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "test-secret", NOW.plusSeconds(5)));

        cards.keepRejected(entry);

        assertThat(kept(entry).at()).isEqualTo(NOW.plusSeconds(5));
    }


    @Test
    @DisplayName("거부된 뒤 다른 값을 내면 앞서 쥔 값의 받은 때는 그대로이고, 새 값이 틀리면 화면이 거부로 바뀌어도 앞서 쥔 값이 남는다")
    void otherValuesKeepFormerReceivedAt() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        entry.keepUnfinished(JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "a", "b", NOW));
        entry.hold(values(), SITE, NOW);

        entry.keepHeld();

        assertThat(entry.unfinished()).extracting(ReceivedLogin::site).containsExactlyInAnyOrder("example-id.com", SITE);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("거부된 값을 쥔 채 로그인이 끝나면, 그 값으로 끝났을 때는 확인된 값만 저장하고 다른 방법으로 끝났을 때는 확인 안 됨으로 저장한다")
    void rejectedValuesWhenLoginEnds(boolean sameValues) {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        cards.keepRejected(entry);
        if (!sameValues) {
            entry.forgetValues();
        }

        logins.finish(entry);

        verify(saved, times(1)).save(anyLong(), anyString(), anyString(), any(), any());
        verify(saved).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(sameValues ? SavedLoginStatus.READY : SavedLoginStatus.UNVERIFIED));
    }


    @ParameterizedTest
    @ValueSource(strings = {BOT, HOME})
    @DisplayName("봇 확인 화면이나 로그인하지 않은 홈의 판단에 저장 답이 없으면 카드가 닫혀도 저장하지 않는다")
    void unansweredScreensAreNotSaved(String screen) {
        UUID key = submitted(screen.replace(", \"value_saving\": \"allowed\"", ""), Relogin.skipped(SITE));

        logins.end(key, false);

        verifyNotSaved();
    }


    @Test
    @DisplayName("카드를 띄우기 전의 다시 로그인이 받은 저장하지 말라는 답은 판단 전 카드와 그 제출이 이어받아, 뒤 화면이 저장해도 된다고 해도 저장하지 않는다")
    void neverBeforeCardIsInherited() {
        LoginValueAnswers before = new LoginValueAnswers();
        before.never(SITE);
        UUID key = UUID.randomUUID();
        logins.unjudged(key, BROWSER, SITE, Relogin.skipped(SITE).withSaving(before));
        assertThat(logins.withSaving(OWNER, key, logins.view(BROWSER, key, STUCK, ORIGIN)).valueSaving())
            .isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false));

        judge.answer.set("{\"login\": false, \"done\": true, \"value_saving\": \"allowed\"}");
        LoginCardState done = logins.submit(BROWSER, key, STUCK, values(), ORIGIN);

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(logins.withSaving(OWNER, key, done).valueSaving().reason()).isEqualTo(ValueSavingState.Reason.FINANCIAL);
        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("다시 로그인의 결과를 이어받은 카드는 로그인 탭이 있든 없든 앞서 받은 저장하지 말라는 답을 쓴다")
    void neverBeforeAdoptedCardIsInherited(boolean withTab) {
        LoginValueAnswers before = new LoginValueAnswers();
        before.never(SITE);
        UUID key = UUID.randomUUID();
        logins.adopt(key, BROWSER, new Relogin(ReloginOutcome.FAILED, null, false, SITE, LoginStep.CREDENTIALS, LoginForm.Progress.FRESH, withTab ? tab : null)
            .withSaving(before));

        LoginEntry entry = logins.lockedLoginEntry(BROWSER, key);
        entry.lock.unlock();
        entry.noteValueSaving(HOST, LoginJudgment.notLogin().withValueSaving(ValueSaving.ALLOWED));

        assertThat(entry.saving.answer(SITE)).isEqualTo(ValueSaving.NEVER);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("간편 로그인 계정의 값은 저장하고 원래 사이트의 값은 저장하지 않았으면 응답은 저장함이고, 저장하지 않은 사이트가 금융 사이트일 때만 그 까닭을 함께 알린다")
    void savedAnswerTellsFinancialSite(boolean financial) {
        when(saved.savesFor(OWNER, "example-id.com")).thenReturn(true);
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        entry.saving = new LoginValueAnswers();
        entry.saving.allow("example-id.com");
        if (financial) {
            entry.saving.never(SITE);
        }
        assertThat(saving.save(entry, JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "a", "b", NOW))).isEqualTo(SaveOutcome.SAVED);
        assertThat(cards.save(entry)).isEqualTo(SaveOutcome.WITHHELD);
        entry.finished = true;

        assertThat(saving.state(OWNER, entry.saving, entry, new LoginCardState(SITE, "예시", LoginStep.DONE, List.of(), null, null)))
            .isEqualTo(new ValueSavingState(ValueSavingState.SAVED, financial ? ValueSavingState.Reason.FINANCIAL : null, false));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("계정 화면에 다시 들러 같은 값을 냈는데 틀렸다고 나왔으면, 다시 요청할 때 앞서 통과한 계정 값도 다시 넣거나 저장할 값으로 옮기지 않는다")
    void wrongAccountValuesAreNotKeptForRetry(boolean wrong) {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        LoginMethod.Option option = new LoginMethod.Option("예시", "예시로 로그인", ACCOUNT);
        entry.choseProvider(new ProviderStage(option, List.of(option), 0, true));
        entry.saving.allow(ACCOUNT);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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
        entry.capture(new LoginValues(Map.of("username", bytes("c"), "password", bytes("second-secret"))), NOW.plusSeconds(9), "example-sso.com",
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
    private LoginEntry judgedAfterSubmit(ValueSaving saving, String stage, boolean reopened) {
        LoginEntry entry = entry(saving);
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
        LoginEntry entry = judgedAfterSubmit(ValueSaving.ALLOWED, stage, reopened);

        logins.finish(entry);

        verify(saved, times(stores ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("글 없이 그대로 보인 화면을 되풀이해 읽는 동안 틀렸다는 글이 나온 값은 뒤에 글이 사라져도 끝났을 때 저장하지 않는다")
    void wrongAnswerIsNotLowered() {
        LoginEntry entry = judgedAfterSubmit(ValueSaving.ALLOWED, "wrong", false);

        entry.returnedInPlace();
        logins.finish(entry);

        verifyNotSaved();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("글 없이 그대로 보인 채 로그인이 끝나지 않으면 카드가 닫혀도 다시 요청해도 저장하지 않고, 사이트가 거부한 화면으로 바뀌면 확인 안 됨으로 저장한다")
    void returnedValuesWithoutEnd(boolean rejected) {
        LoginEntry entry = judgedAfterSubmit(ValueSaving.ALLOWED, "credentials", false);
        if (rejected) {
            cards.keepRejected(entry);
        }

        entry.keepForRetry();
        cards.saveClosed(entry);

        verify(saved, times(rejected ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.UNVERIFIED));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.READY));
    }


    @Test
    @DisplayName("금융 사이트나 새 비밀번호 화면의 값은 글 없이 그대로 보였다가 로그인이 끝나도 저장하지 않는다")
    void slowAnswerNeverStoresForbiddenValues() {
        logins.finish(judgedAfterSubmit(ValueSaving.NEVER, "credentials", false));

        LoginEntry changed = judgedAfterSubmit(ValueSaving.ALLOWED, "credentials", false);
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


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("끝난 카드를 읽은 뒤 응답을 내기 전에 카드가 닫혀도, 끝난 순간의 저장 안내가 그대로 나가고 진행 기록은 남지 않는다")
    void endedSavingSurvivesCloseAfterView(boolean financial) {
        UUID key = submitted(financial ? BOT.replace("allowed", "never") : BOT, Relogin.skipped(SITE));
        logins.finish(logins.entry(BROWSER, key).orElseThrow());

        LoginCardState done = logins.view(BROWSER, key, STUCK, ORIGIN);
        logins.end(key, true);

        assertThat(displays().decorate(OWNER, key, done).valueSaving()).isEqualTo(financial
            ? new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false) : new ValueSavingState(ValueSavingState.SAVED, null, false));
        assertThat(logins.entry(BROWSER, key)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("끝을 본 제출이 끝났다고 적는 사이 카드가 닫혀도, 저장했으면 저장함으로, 금융 사이트면 그 까닭과 함께 저장하지 않음으로 알린다")
    void endedSavingSurvivesCloseAfterFollowed(boolean financial) {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, BROWSER, SITE, Relogin.skipped(SITE));
        judge.answer.set("{\"login\": false, \"done\": true, \"value_saving\": \"" + (financial ? "never" : "allowed") + "\"}");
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
        }).when(turns).confirmed(key, OWNER);
        HandoffLoginDisplays displays = displays();
        HandoffLogins api = new HandoffLogins(actions, logins, gate, mock(HandoffRelogins.class), mock(LoginApprovals.class), mock(ProviderLogins.class), turns,
            mock(SimpleAuths.class), mock(LoginCardFollow.class), mock(HandoffButtons.class), mock(HandoffOpenings.class), mock(ConversationNotices.class),
            mock(AppUserRepository.class), mock(TransactionTemplate.class), mock(BackgroundTasks.class), cardKeys(), displays);

        LoginCardState done = api.submit(new CurrentUser(OWNER, "owner@example.com", "주인", 1L, UserRole.MEMBER), 30L, key, values());

        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        verify(turns).confirmed(key, OWNER);
        assertThat(displays.decorate(OWNER, key, done).valueSaving()).isEqualTo(financial
            ? new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false) : new ValueSavingState(ValueSavingState.SAVED, null, false));
    }


    @ParameterizedTest
    @CsvSource({"-1, true", "0, false", "5, false", ", true"})
    @DisplayName("글 없이 돌아온 값을 낸 뒤 사람이 원격 화면에 입력하고 로그인이 끝나면 그 값을 저장하지 않고, 입력이 없거나 값을 내기 전이면 저장한다")
    void screenInputAfterReturnedValues(Integer secondsAfter, boolean stores) {
        LoginEntry entry = judgedAfterSubmit(ValueSaving.ALLOWED, "credentials", false);
        screenInput = Optional.ofNullable(secondsAfter).map(NOW::plusSeconds);

        logins.finish(entry);

        verify(saved, times(stores ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("원격 화면의 입력 시각을 알 수 없으면 글 없이 돌아온 값을 저장하지 않는다")
    void unknownScreenInputIsNotSaved() {
        LoginEntry entry = judgedAfterSubmit(ValueSaving.ALLOWED, "credentials", false);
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
        entry.saving.allow(other);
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
        entry.capture(new LoginValues(Map.of("username", bytes("c"), "password", bytes("d"))), NOW.plusSeconds(9), other, otherHost);

        entry.providerReturned(tab, LoginForm.Progress.FRESH);
        cards.save(entry);

        verify(saved, times(returned ? 0 : 1)).save(eq(OWNER), eq(ACCOUNT), eq(ACCOUNT_HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved).save(eq(OWNER), eq(other), eq(otherHost), any(), eq(SavedLoginStatus.READY));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("저장 결과를 정하는 동안 잠금 없이 읽은 카드는 끝났다고 하지 않고, 정한 뒤에는 금융 사이트의 까닭까지 실어 끝났다고 한다")
    void endIsShownOnlyWithSaving(boolean financial) {
        LoginEntry entry = entry(financial ? ValueSaving.NEVER : ValueSaving.ALLOWED);
        entry.step = LoginStep.UNKNOWN;
        List<LoginStep> seen = new ArrayList<>();
        if (financial) {
            when(saved.target(OWNER, SITE)).thenAnswer(call -> {
                seen.add(LoginCards.lastKnown(entry).step());
                return Optional.empty();
            });
        } else {
            when(saved.save(anyLong(), anyString(), anyString(), any(), any())).thenAnswer(call -> {
                seen.add(LoginCards.lastKnown(entry).step());
                return SaveOutcome.SAVED;
            });
        }

        logins.finish(entry);

        assertThat(seen).isNotEmpty().containsOnly(LoginStep.UNKNOWN);
        LoginCardState done = LoginCards.lastKnown(entry);
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.valueSaving()).isEqualTo(financial
            ? new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false) : new ValueSavingState(ValueSavingState.SAVED, null, false));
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
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"value_saving\": \"allowed\"}");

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
        LoginEntry entry = judgedAfterSubmit(ValueSaving.ALLOWED, "credentials", false);
        assertThat(entry.awaitsAnswer()).isTrue();
        screenInput = typed ? Optional.of(NOW.plusSeconds(5)) : Optional.empty();
        when(elements.digest(BROWSER, "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest(LOGIN, "확인", 2, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "번호")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"" + stage + "\", \"code\": 1, \"value_saving\": \"allowed\"}");
        when(driver.judge(eq(BROWSER), eq(tab), any())).thenReturn(new Judged(LoginStep.UNKNOWN, form(), entry.progress));
        logins.followTab(entry, BROWSER);
        assertThat(entry.step).isEqualTo("code".equals(stage) ? LoginStep.CODE : LoginStep.HUMAN);
        return entry;
    }


    @ParameterizedTest
    @CsvSource({"approval, false, true", "code, false, true", "approval, true, false", "code, true, false", "human, false, false"})
    @DisplayName("글 없이 돌아온 값이 승인이나 인증번호 단계로 넘어간 뒤 다시 요청하면 그 값을 다시 넣게 남기고, 사람이 원격 화면에 입력했거나 받아들인 단계가 아니면 남기지 않는다")
    void acceptedValuesSurviveRetry(String stage, boolean typed, boolean kept) {
        LoginEntry entry = movedOnAfterReturn(stage, typed);

        entry.keepForRetry();

        assertThat(keptPasswords(entry)).isEqualTo(kept ? List.of("test-secret") : List.of());
    }


    @ParameterizedTest
    @CsvSource({"approval, false, true", "code, false, true", "approval, true, false", "code, true, false", "human, false, false"})
    @DisplayName("글 없이 돌아온 값이 승인이나 인증번호 단계로 넘어간 뒤 화면을 열어 마치면 그 값을 저장하고, 사람이 원격 화면에 입력했거나 받아들인 단계가 아니면 저장하지 않는다")
    void acceptedValuesSurviveOpeningScreen(String stage, boolean typed, boolean stores) {
        LoginEntry entry = movedOnAfterReturn(stage, typed);

        entry.screenOpened();
        entry.dropDoubted();
        logins.finish(entry);

        verify(saved, times(stores ? 1 : 0)).save(eq(OWNER), eq(SITE), eq(HOST), any(), eq(SavedLoginStatus.READY));
        verify(saved, never()).save(anyLong(), anyString(), anyString(), any(), eq(SavedLoginStatus.UNVERIFIED));
    }


    @Test
    @DisplayName("멈춘 탭에서 본 끝도 저장 상태를 정하는 동안 잠금 없이 읽은 카드는 끝났다고 하지 않고, 정한 뒤에 끝났다고 한다")
    void stuckTabEndIsShownOnlyWithSaving() {
        UUID key = UUID.randomUUID();
        LoginEntry entry = logins.lockedLoginEntry(BROWSER, key);
        entry.lock.unlock();
        entry.approvalSeen = true;
        LoginScreenDigest digest = new LoginScreenDigest(LOGIN, "로그인", 1, List.of(), List.of(), List.of());
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read("{\"login\": false, \"done\": true}", digest).orElseThrow(), digest, NOW);
        entry.saving.never(SITE);
        List<Boolean> ended = new ArrayList<>();
        when(saved.target(OWNER, SITE)).thenAnswer(call -> {
            LoginCardState seen = LoginCards.lastKnown(entry);
            ended.add(entry.finished || seen != null && seen.step() == LoginStep.DONE);
            return Optional.empty();
        });

        LoginCardState done = cards.watched(entry, new LoginCardState(SITE, "예시", LoginStep.HUMAN, List.of(), null, STUCK));

        assertThat(ended).isNotEmpty().containsOnly(false);
        assertThat(done.step()).isEqualTo(LoginStep.DONE);
        assertThat(done.valueSaving()).isEqualTo(new ValueSavingState(ValueSavingState.NOT_SAVED, ValueSavingState.Reason.FINANCIAL, false));
    }


    private HandoffLoginDisplays displays() {
        LoginSiteDisplays names = mock(LoginSiteDisplays.class);
        when(names.forSite(anyString(), any())).thenReturn(new LoginSiteDisplay("예시", null));
        when(names.name(anyString(), any())).thenReturn("예시");
        return new HandoffLoginDisplays(mock(ConnectorActionRepository.class), names, mock(TransactionTemplate.class), logins, clock, mock(BrowserLeftTabs.class),
            cardKeys());
    }


    @Test
    @DisplayName("금융 서비스로 판단된 간편 로그인 계정을 쓴 뒤 일반 사이트의 값으로 마쳐도 응답은 저장함과 금융 사이트의 까닭을 함께 알린다")
    void savedAnswerTellsFinancialAccount() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        LoginMethod.Option option = new LoginMethod.Option("예시", "예시로 로그인", "example-id.com");
        entry.choseProvider(new ProviderStage(option, List.of(option), 0, true));
        entry.provider.receive(JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "a", "b", NOW), false);
        entry.provider.returned = tab;
        entry.saving.never("example-id.com");
        entry.submitted(JudgeDoubles.sent(SITE, HOST, "test-user", "test-secret", NOW.plusSeconds(1)));
        assertThat(cards.save(entry)).isEqualTo(SaveOutcome.SAVED);
        entry.finished = true;

        assertThat(saving.state(OWNER, entry.saving, entry, new LoginCardState(SITE, "예시", LoginStep.DONE, List.of(), null, null)))
            .isEqualTo(new ValueSavingState(ValueSavingState.SAVED, ValueSavingState.Reason.FINANCIAL, false));
    }


    @Test
    @DisplayName("로그인을 처음부터 다시 시작하면 카드로 냈거나 원격 화면에서 받은 앞선 값도, 앞서 넣은 저장값도 이번 로그인을 끝낸 값이 아니다")
    void startedOverLeavesNoFinishedValues() {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        entry.capture(new LoginValues(Map.of("username", bytes("screen-user"), "password", bytes("screen-secret"))), NOW, SITE, HOST);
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
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        entry.capture(new LoginValues(Map.of("username", bytes("screen-user"), "password", bytes("screen-secret"))), NOW, SITE, HOST);

        assertThat(LoginJudging.held(entry)).contains("screen-user", "screen-secret");
    }


    @Test
    @DisplayName("10분이 지난 값을 보는 점검은 그사이 계정 사이트의 자리가 늘어도 멈추지 않는다")
    void outlivedCheckSurvivesNewAccountRows() throws Exception {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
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


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("간편 로그인의 계정 줄은 제공자의 답이 저장하지 말라거나 없으면 저장하지 않고, 원래 사이트의 답을 빌리지 않는다")
    void accountRowNeedsItsOwnAnswer(boolean never) {
        LoginEntry entry = entry(ValueSaving.ALLOWED);
        LoginMethod.Option option = new LoginMethod.Option("예시", "예시로 로그인", "example-id.com");
        entry.choseProvider(new ProviderStage(option, List.of(option), 0, true));
        entry.provider.returned = tab;
        entry.provider.receive(JudgeDoubles.sent("example-id.com", "accounts.example-id.com", "test-user", "test-secret", NOW), false);
        if (never) {
            entry.saving.never("example-id.com");
        }

        assertThat(cards.save(entry)).isEqualTo(SaveOutcome.WITHHELD);

        verifyNotSaved();
        assertThat(reasonOf(entry)).isEqualTo(never ? ValueSavingState.Reason.FINANCIAL : ValueSavingState.Reason.UNJUDGED);
    }


    @Test
    @DisplayName("판단 전 카드를 되풀이해 읽어도 작업 지식은 처음 한 번만 해석하고, 저장할 때 다시 읽는다")
    void readsRulesOnceForUnjudgedCard() {
        UUID key = UUID.randomUUID();
        logins.unjudged(key, BROWSER, SITE, Relogin.skipped(SITE));
        for (int i = 0; i < 3; i++) {
            logins.withSaving(OWNER, key, logins.view(BROWSER, key, STUCK, ORIGIN));
        }
        verify(rules, times(1)).never(SITE);

        when(rules.never(SITE)).thenReturn(true);
        judge.answer.set("{\"login\": false, \"done\": true, \"value_saving\": \"allowed\"}");
        logins.submit(BROWSER, key, STUCK, values(), ORIGIN);
        verifyNotSaved();
    }


    @Test
    @DisplayName("저장하지 않는 사이트에서는 로그인 유지 선택과 유지 질문의 단추를 누르지 않는다")
    void doesNotTurnOnKeep() {
        // 막지 않으면 연결이 없는 대역이 화면을 읽으려다 던진다
        BrowserLoginDriver real = mock(BrowserLoginDriver.class, CALLS_REAL_METHODS);

        assertThat(real.keep(entry(ValueSaving.NEVER), null, false)).isEqualTo(KeepPress.NONE);
        assertThat(real.keep(entry(null), null, true)).isEqualTo(KeepPress.NONE);
    }
}
