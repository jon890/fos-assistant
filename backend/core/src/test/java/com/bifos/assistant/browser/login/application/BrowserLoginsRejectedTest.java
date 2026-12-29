package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.testsupport.LogCapture;
import ch.qos.logback.classic.Level;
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
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 카드 값이 사이트 거부(REJECTED)를 만나거나 넣은 칸이 글 없이 다시 보일 때의 카드와 저장, 그 카드의 "다시 해 보기" 를 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR11 사이트 거부의 판단」, 「PR11 다시 해 보기」, 「PR11 확인 안 됨 저장」, 스펙 REQ38, REQ39).
 * 운전기, 판단, 저장은 대역이다.
 */
@DisplayName("사이트 거부와 글 없이 돌아온 로그인 카드")
class BrowserLoginsRejectedTest {

    private static final Long OWNER = 7L;
    private static final Long ORIGIN = 41L;
    private static final String STUCK = "STUCK";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Rj5";
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";
    private static final String SITE_TEXT = "잠시 후 다시 시도해 주세요";
    private static final String REJECTED = "{\"login\": true, \"stage\": \"rejected\", \"error\": 0}";
    private static final String CREDENTIALS = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2}";
    private static final String PASSWORD_ONLY = "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 2}";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final SavedLoginFill fill = mock(SavedLoginFill.class);
    private final ProviderSteps steps = BrowserLoginsTest.passthroughSteps();
    private final JudgeDoubles judge = new JudgeDoubles();
    private final AtomicReference<SaveOutcome> saveOutcome = new AtomicReference<>(SaveOutcome.SAVED);
    private final List<SavedLoginStatus> savedStatuses = new ArrayList<>();
    /** 운전기가 칸에 넣은 값이다. 값마다 "칸=값" 으로 둔다. */
    private final List<String> filled = new ArrayList<>();
    /** 판단이 고른 칸으로 넣은 값이다(판단을 보인 화면에 넣을 때). 부를 때마다 "칸=값" 묶음 하나다. */
    private final List<Set<String>> judgedFills = new ArrayList<>();
    /** 판단이 고른 칸에 넣을 때마다 부른다. 넣은 뒤의 화면을 바꿀 때 쓴다. */
    private final Runnable filledAgain = mock(Runnable.class);
    private Clock clock;
    private Instant now = Instant.parse("2026-12-12T00:00:00Z");
    private BrowserLogins logins;
    private LoginApprovals approvals;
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


    private static Set<String> kinds(LoginValues values) {
        Set<String> kinds = new TreeSet<>();
        for (String kind : List.of("username", "password")) {
            values.get(kind).ifPresent(value -> kinds.add(kind + "=" + new String(value, StandardCharsets.UTF_8)));
        }
        return kinds;
    }


    private static LoginForm.Progress submitted() {
        return new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
    }


    /** 아이디와 비밀번호 칸이 있는 로그인 화면 요약이다. {@code first} 가 있으면 맨 앞 글 덩어리(번호 0)이고 {@code dialog} 면 창 글이다. */
    private static LoginScreenDigest screen(double origin, String first, boolean dialog) {
        List<LoginScreenDigest.Text> texts = new ArrayList<>();
        texts.add(new LoginScreenDigest.Text(0, first == null ? "로그인" : first, -1, 0, dialog));
        return new LoginScreenDigest(LOGIN, "로그인", origin, texts,
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호")),
            List.of());
    }


    @BeforeEach
    void setUp() {
        clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, clock);
        LoginJudging judging = judge.judging(elements, cards, clock);
        LoginFill loginFill = new LoginFill(driver, judging, mock(LoginReads.class), mock(BrowserLoginLink.class)) {
            @Override
            Optional<Judged> fill(LoginEntry entry, LoginValues values) {
                if (entry.shown == null) {
                    return super.fill(entry, values);
                }
                judgedFills.add(kinds(values));
                filledAgain.run();
                return Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 20 + judgedFills.size(), "password"), submitted(), true));
            }
        };
        logins = new BrowserLogins(driver, judging, loginFill, mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class), cards, BrowserLoginsTest.passthroughSteps(), clock);
        approvals = new LoginApprovals(logins, elements, judging, driver, fill, steps, cards, JudgeDoubles.accountPicks(), clock);
        tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
        });
        when(driver.inspect(browser(OWNER), STUCK)).thenReturn(Optional.of(form(LOGIN, 1, "username", "password")));
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(browser(OWNER)), eq("nid.naver.com"), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(any(), anyString(), anySet())).thenReturn(true);
        when(driver.reopen(browser(OWNER), tab)).thenReturn(TabReopen.OPENED);
        when(driver.judge(eq(browser(OWNER)), eq(tab), any()))
            .thenAnswer(call -> new Judged(LoginStep.CREDENTIALS, form(LOGIN, 9, "username", "password"), call.getArgument(2)));
        when(driver.judge(eq(browser(OWNER)), eq(tab), eq(LoginForm.Progress.FRESH)))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 9, "username", "password"), LoginForm.Progress.FRESH));
        when(saved.savesFor(eq(OWNER), anyString())).thenReturn(true);
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            ((LoginCredentials)call.getArgument(3)).wipe();
            savedStatuses.add(call.getArgument(4));
            return saveOutcome.get();
        });
    }


    /** 아이디와 비밀번호를 넣고 제출한 뒤 바뀐 화면을 {@code answer} 로 판단해 펼친 카드다. */
    private LoginCardState submitted(UUID key, LoginScreenDigest after, String answer) {
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(after));
        judge.answer.set(answer);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), any(), any())).thenAnswer(call -> {
            LoginValues values = call.getArgument(3);
            for (String kind : List.of("username", "password")) {
                values.get(kind).ifPresent(value -> filled.add(kind + "=" + new String(value, StandardCharsets.UTF_8)));
            }
            return new Judged(LoginStep.CREDENTIALS, form(LOGIN, after.timeOrigin(), "username", "password"), submitted(), true);
        });
        return CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET), ORIGIN));
    }


    @Test
    @DisplayName("카드 값을 넣고 제출한 뒤 사이트가 거부하면 REJECTED 와 사이트 문구, 큰 화면 단추이고, 그 값은 카드가 닫힐 때 확인 안 됨으로 한 번만 저장한다")
    void rejectedSavesCardValuesUnverifiedOnClose() {
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginCardState again = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isEqualTo(SITE_TEXT);
        assertThat(card.saved()).isEqualTo(LoginCardMarks.UNVERIFIED);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(card.toString()).doesNotContain(SECRET).doesNotContain(USER);
        assertThat(again.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(savedStatuses).as("로그인 도중에는 저장하지 않는다").isEmpty();
        logins.end(key, false);
        logins.end(key, false);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("거부를 만난 값을 저장하지 않을 사이트(꺼진 스위치)면 saved 없이 REJECTED 이고 진행 기록이 든 아이디와 비밀번호를 지운다")
    void rejectedWithoutSaveWipesValues() {
        when(saved.savesFor(eq(OWNER), anyString())).thenReturn(false);
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, SITE_TEXT, false), REJECTED);

        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.saved()).isNull();
        assertThat(entry.current).isNull();
    }


    @Test
    @DisplayName("사이트 문구에 넣은 아이디가 되풀이되면(대소문자가 달라도) 문구 없이 REJECTED 다")
    void rejectedMessageWithEnteredValueIsDropped() {
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, USER.toUpperCase() + " 계정을 찾을 수 없습니다", false), REJECTED);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isNull();
    }


    /** 아이디와 비밀번호를 넣고 제출한 뒤 비밀번호 칸만 보인 카드(다시 넣기가 돌지 않는 화면)로 둔 진행 기록이다. 다음 판단은 두 칸이 다시 보인다고 답한다. */
    private LoginEntry passwordOnlyAfterSubmit(UUID key) {
        submitted(key, screen(5, null, false), PASSWORD_ONLY);
        assertThat(judgedFills).as("비밀번호 칸만 보인 화면은 다시 넣지 않는다").isEmpty();
        judge.answer.set(CREDENTIALS);
        return logins.entry(browser(OWNER), key).orElseThrow();
    }


    @Test
    @DisplayName("그림 답을 넣을 때 판단이 같은 화면에서 앞서 넣은 비밀번호 칸도 골랐으면 쥔 비밀번호를 같은 제출에 함께 넣고, 답을 낸 뒤라 칸이 다시 보여도 답 없이 다시 넣지 않고 판단이 고른 칸을 사람에게 묻는다")
    void captchaOnlySubmitKeepsFilledFieldsForRefill() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());

        entry.lock.lock();
        LoginCardState card;
        try {
            card = logins.fillAndApply(entry, browser(OWNER), values("captcha", "AB12"), now);
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills).as("그림 답과 비밀번호를 한 제출로 넣고, 답을 낸 진행은 답 없이 다시 넣지 않는다")
            .containsExactly(Set.of("password=" + SECRET));
        assertThat(card.step()).as("칸 없이 단추만 있는 돌아옴 카드가 아니라 다시 칠 칸의 카드다").isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
    }


    @Test
    @DisplayName("저장한 값으로 넣은 진행은 쥔 값이 없어 그림 답과 함께 넣을 비밀번호를 저장소에서 꺼내 시도로 세며, 꺼낸 값을 저장 후보로 쥐지 않는다")
    void savedProgressRefillsFromStoreAndCountsAttempt() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());
        entry.dropCurrent();
        entry.savedFilled = true;
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0, null)));
        when(saved.open(eq(OWNER), anyString(), anySet()))
            .thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))));

        entry.lock.lock();
        try {
            logins.fillAndApply(entry, browser(OWNER), values("captcha", "AB12"), now);
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills).containsExactly(Set.of("password=" + SECRET));
        verify(saved, times(1)).open(OWNER, entry.site, Set.of("password"));
        verify(saved, times(1)).markAttempt(eq(OWNER), anyString());
        assertThat(entry.current).as("저장소에서 꺼낸 값은 끝날 때 다시 저장할 후보가 아니다").isNull();
    }


    @Test
    @DisplayName("저장한 값으로 넣은 진행이라도 그 줄의 최근 1시간 시도가 상한(3번)이면 다시 꺼내지 않고, 답을 낸 진행이라 판단이 고른 칸을 사람에게 묻는다")
    void savedRefillStopsAtAttemptLimit() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());
        entry.dropCurrent();
        entry.savedFilled = true;
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", BrowserRelogin.MAX_ATTEMPTS, null)));

        entry.lock.lock();
        LoginCardState card;
        try {
            card = logins.fillAndApply(entry, browser(OWNER), values("captcha", "AB12"), now);
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills).containsExactly(Set.of());
        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(saved, never()).markAttempt(anyLong(), anyString());
    }


    /** 아이디, 비밀번호 칸과 보안문자 그림(3), 답 칸(4)이 함께 있는 로그인 화면 요약이다. */
    private static LoginScreenDigest captchaScreen(double origin) {
        return new LoginScreenDigest(LOGIN, "로그인", origin, List.of(new LoginScreenDigest.Text(0, "로그인", -1, 0, false)),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "img", "", "", "captcha.png"), new LoginScreenDigest.Element(4, "input", "text", "", "글자")),
            List.of());
    }


    private LoginCardState answer(LoginEntry entry, String captcha) {
        entry.lock.lock();
        try {
            return logins.fillAndApply(entry, browser(OWNER), values("captcha", captcha), now);
        } finally {
            entry.lock.unlock();
        }
    }


    @Test
    @DisplayName("보안문자 화면에서 판단이 답 칸만 골라 답만 넣었고 다음 화면이 아이디, 비밀번호와 보안문자를 함께 보이면, 쥔 값을 답 없이 다시 넣지 않고 카드는 보안문자만 묻고 답을 넣을 때 쥔 아이디, 비밀번호를 같은 제출로 넣는다")
    void captchaWithCredentialsAfterAnswerAsksOnlyAnswerAndJoins() {
        when(elements.capture(eq(browser(OWNER)), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        UUID key = UUID.randomUUID();
        LoginCardState asked = submitted(key, captchaScreen(5), "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 4}}");
        assertThat(asked.step()).isEqualTo(LoginStep.CAPTCHA);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"captcha\": {\"image\": 3, \"field\": 4}}");
        int before = judgedFills.size();

        LoginCardState again = answer(entry, "AB12");

        assertThat(judgedFills.subList(before, judgedFills.size())).as("판단이 답 칸만 골랐으면 답만 넣고 쥔 값을 따로 다시 넣지 않는다").containsExactly(Set.of());
        assertThat(again.step()).isEqualTo(LoginStep.CAPTCHA);
        assertThat(again.fields()).as("쥔 아이디, 비밀번호는 묻지 않는다").containsExactly("captcha");
        assertThat(again.captcha()).isNotNull();

        judge.answer.set(REJECTED);
        answer(entry, "CD34");

        assertThat(judgedFills.getLast()).as("답과 쥔 아이디, 비밀번호를 한 제출로 넣는다").isEqualTo(Set.of("username=" + USER, "password=" + SECRET));
    }


    @Test
    @DisplayName("아이디, 비밀번호와 보안문자가 함께 보인 화면이라도 이 진행이 쥔 값이 없으면 세 칸을 모두 묻는다")
    void captchaWithCredentialsWithoutHeldValuesAsksAll() {
        when(elements.capture(eq(browser(OWNER)), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        UUID key = UUID.randomUUID();
        submitted(key, captchaScreen(5), "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 4}}");
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.dropCurrent();
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"captcha\": {\"image\": 3, \"field\": 4}}");

        LoginCardState again = answer(entry, "AB12");

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.fields()).containsExactly("username", "password", "captcha");
    }


    @Test
    @DisplayName("저장 값으로 넣은 진행이라도 최근 1시간 시도가 상한(3번)이면 보안문자만 묻지 않고 아이디, 비밀번호, 답을 함께 묻는다. 답만 받으면 저장 값을 꺼내지 못해 같은 카드가 되풀이된다")
    void captchaWithCredentialsAtSavedLimitAsksAll() {
        when(elements.capture(eq(browser(OWNER)), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        UUID key = UUID.randomUUID();
        submitted(key, captchaScreen(5), "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 4}}");
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.dropCurrent();
        entry.savedFilled = true;
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", BrowserRelogin.MAX_ATTEMPTS, null)));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"captcha\": {\"image\": 3, \"field\": 4}}");

        LoginCardState again = answer(entry, "AB12");

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.fields()).containsExactly("username", "password", "captcha");
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("그림 답을 넣을 때 판단이 같은 화면에서 아이디나 비밀번호 칸을 고르지 않았으면 쥔 값을 함께 넣지 않는다")
    void captchaWithoutPickedCredentialsDoesNotJoin() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());
        LoginScreenDigest shown = entry.shown.digest();
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read(REJECTED, shown).orElseThrow(), shown, now, shown);

        entry.lock.lock();
        try {
            logins.fillAndApply(entry, browser(OWNER), values("captcha", "AB12"), now);
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills.getFirst()).as("그림 답만 넣는다").isEmpty();
    }


    @Test
    @DisplayName("아이디만 넣은 뒤 비밀번호 칸만 보이는 화면은 넣은 칸이 다시 있지 않아 글 없이 돌아옴이 아니다")
    void usernameThenPasswordIsNotReturned() {
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(5, null, false)));
        judge.answer.set(PASSWORD_ONLY);
        LoginValues entered = values("username", USER);
        when(driver.fill(eq(browser(OWNER)), eq(tab), any(), eq(entered), any()))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 5, "password"), submitted(), true));

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, logins.submit(browser(OWNER), key, STUCK, entered, ORIGIN));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("password");
    }


    @Test
    @DisplayName("사이트 거부 카드의 다시 해 보기는 로그인 탭을 처음 주소로 다시 열고 진행 기록이 쥔 값을 저장소를 거치지 않고 다시 넣으며, 카드가 닫힐 때 그 값을 한 번 저장한다")
    void rejectedRetryFillsHeldValues() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(9, null, false)), Optional.of(screen(21, SITE_TEXT, false)));
        judge.answer.set(CREDENTIALS);
        doAnswer(call -> {
            judge.answer.set(REJECTED);
            return null;
        }).when(filledAgain).run();

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));

        verify(driver).reopen(browser(OWNER), tab);
        verify(fill, never()).card(any(), any(), any(), anyBoolean());
        assertThat(judgedFills).containsExactly(Set.of("username=" + USER, "password=" + SECRET));
        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(savedStatuses).isEmpty();
        logins.end(key, false);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("다시 해 보기에 사이트가 응답하지 않으면 값을 넣지 않고 다시 해 보기를 남기며, 사이트가 살아난 뒤 다시 누르면 쥔 값을 넣는다")
    void unansweredRetryKeepsRetryAndValues() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        judge.answer.set(CREDENTIALS);
        when(driver.reopen(browser(OWNER), tab)).thenReturn(TabReopen.NO_RESPONSE);

        for (int i = 0; i < 3; i++) {
            LoginCardState card = approvals.retry(browser(OWNER), key, STUCK);
            assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
            assertThat(card.hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);
            LoginCardState read = logins.view(browser(OWNER), key, STUCK, ORIGIN);
            assertThat(read.step()).as("남은 이전 양식을 다시 판단하지 않는다").isEqualTo(LoginStep.REJECTED);
            assertThat(read.hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);
            assertThat(approvals.retry(browser(OWNER), key, STUCK).hint()).as("바로 다시 눌러도 안내가 거부 문구로 바뀌지 않는다")
                .isEqualTo(LoginCardMarks.NO_RESPONSE);
            now = now.plusSeconds(11);
        }
        verify(driver, times(3)).reopen(browser(OWNER), tab);
        assertThat(judgedFills).isEmpty();
        verify(fill, never()).card(any(), any(), any(), anyBoolean());

        when(driver.reopen(browser(OWNER), tab)).thenReturn(TabReopen.OPENED);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(9, null, false)), Optional.of(screen(21, null, false)));
        doAnswer(call -> {
            judge.answer.set("{\"login\": true, \"stage\": \"code\", \"code\": 1}");
            return null;
        }).when(filledAgain).run();
        LoginCardState card = CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));

        assertThat(judgedFills).containsExactly(Set.of("username=" + USER, "password=" + SECRET));
        assertThat(card.step()).isEqualTo(LoginStep.CODE);
        assertThat(card.hint()).isNull();
    }


    @Test
    @DisplayName("다시 해 보기에 브라우저가 꺼졌거나 탭이 사라졌으면 사이트가 응답하지 않는다고 하지 않고, 값을 넣지 않은 채 화면을 다시 본다")
    void failedRetryIsNotNoResponse() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        when(driver.reopen(browser(OWNER), tab)).thenReturn(TabReopen.FAILED);

        LoginCardState card = approvals.retry(browser(OWNER), key, STUCK);

        assertThat(card.step()).isEqualTo(LoginStep.WORKING);
        assertThat(card.hint()).isNull();
        assertThat(judgedFills).isEmpty();
    }


    @Test
    @DisplayName("사이트가 로그인을 막은 카드는 응답이 없을 때 다시 해 보기를 권하지 않는 안내를 단다")
    void unansweredBlockedSiteDoesNotSuggestRetry() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        logins.entry(browser(OWNER), key).orElseThrow().siteBlocked.set(true);
        when(driver.reopen(browser(OWNER), tab)).thenReturn(TabReopen.NO_RESPONSE);

        LoginCardState card = approvals.retry(browser(OWNER), key, STUCK);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.hint()).isEqualTo(LoginCardMarks.NO_RESPONSE_BLOCKED);
    }


    @Test
    @DisplayName("간편 로그인의 거부 카드에서 사이트가 응답하지 않으면 다시 해 보기를 남긴다")
    void unansweredProviderRetryKeepsRetry() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.provider = new ProviderStage(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com"), List.of(), 1, false);
        when(steps.again(entry)).thenAnswer(call -> {
            entry.provider.unanswered = true;
            return Optional.empty();
        });

        LoginCardState card = approvals.retry(browser(OWNER), key, STUCK);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.hint()).isEqualTo(LoginCardMarks.NO_RESPONSE);
        now = now.plusSeconds(11);
        approvals.retry(browser(OWNER), key, STUCK);
        verify(steps, times(2)).again(entry);
    }


    /** 거부된 값을 다시 넣은 뒤 화면을 {@code answer} 로 판단해 펼친 카드다. */
    private LoginCardState retried(UUID key, String answer) {
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(9, null, false)), Optional.of(screen(21, null, false)));
        judge.answer.set(CREDENTIALS);
        doAnswer(call -> {
            judge.answer.set(answer);
            return null;
        }).when(filledAgain).run();
        return CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));
    }


    @Test
    @DisplayName("다시 해 보기로 같은 값을 다시 넣은 뒤 사이트의 답을 받기 전에 카드가 닫혀도 그 값을 확인 안 됨으로 저장한다")
    void retriedValuesStayToBeSaved() {
        UUID key = UUID.randomUUID();
        LoginCardState card = retried(key, "{\"login\": true, \"stage\": \"code\", \"code\": 1}");

        assertThat(judgedFills).containsExactly(Set.of("username=" + USER, "password=" + SECRET));
        assertThat(card.step()).isEqualTo(LoginStep.CODE);
        logins.end(key, false);

        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2}", CREDENTIALS})
    @DisplayName("다시 넣은 값이 틀렸다고 나오거나 글 없이 낸 칸으로 돌아오면 그 값을 저장하지 않는다")
    void wrongRetryIsNotSaved(String answer) {
        UUID key = UUID.randomUUID();
        LoginCardState card = retried(key, answer);

        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.saved()).isNull();
        logins.end(key, false);

        assertThat(savedStatuses).isEmpty();
    }


    @Test
    @DisplayName("거부된 뒤 새로 낸 다른 값이 틀려도 앞서 거부된 값은 카드가 닫힐 때 저장한다")
    void otherWrongValuesKeepRejectedOnes() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        judge.answer.set("{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2}");
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(31, null, false)));
        logins.entry(browser(OWNER), key).orElseThrow().shown = null;
        LoginCardState card = CardFollows.unfold(logins, OWNER, key,
            logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", "other-secret"), ORIGIN));

        assertThat(card.step()).isEqualTo(LoginStep.WRONG);
        logins.end(key, false);

        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("쥔 값을 시간이 지나 지운 사이트 거부 카드의 다시 해 보기는 그 사이트 줄의 저장값을 사람의 다시 시도로 넣으며 시도에 세지 않고 접힌다")
    void rejectedRetryFillsSavedValues() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        logins.entry(browser(OWNER), key).orElseThrow().wipe();
        when(fill.card(any(), any(), eq(LoginStep.CREDENTIALS), eq(true)))
            .thenReturn(Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 10, "username", "password"), submitted(), true)));

        LoginCardState state = approvals.retry(browser(OWNER), key, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.WORKING);
        assertThat(state.working()).isEqualTo(LoginCardMarks.CREDENTIALS);
        verify(driver).reopen(browser(OWNER), tab);
        verify(fill).card(any(), any(), eq(LoginStep.CREDENTIALS), eq(true));
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        assertThat(entry.current).as("저장값으로 넣었으니 거부된 카드 값이 끝날 때 저장값을 덮지 않게 지운다").isNull();
    }


    @Test
    @DisplayName("간편 로그인의 계정 탭에서 만난 사이트 거부의 다시 해 보기는 원래 사이트 화면에 값을 넣지 않고 고른 간편 로그인 단추부터 다시 한다")
    void providerRetryRestartsProvider() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.provider = new ProviderStage(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com"), List.of(), 1, false);
        filled.clear();
        when(steps.again(entry)).thenReturn(Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 12, "username", "password"), LoginForm.Progress.FRESH)));

        approvals.retry(browser(OWNER), key, STUCK);

        verify(steps).again(entry);
        verify(driver, never()).reopen(browser(OWNER), tab);
        verify(fill, never()).card(any(), any(), any(), eq(true));
        assertThat(filled).isEmpty();
    }


    @Test
    @DisplayName("사이트 거부 카드에서 쥔 값도 저장값도 없으면 아이디와 비밀번호 칸을 보이고 거부 문구를 칸 위에 그대로 둔다")
    void rejectedRetryWithoutValuesKeepsMessage() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        logins.entry(browser(OWNER), key).orElseThrow().wipe();
        when(fill.card(any(), any(), any(), eq(true))).thenReturn(Optional.empty());
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(9, null, false)));
        judge.answer.set(CREDENTIALS);
        logins.entry(browser(OWNER), key).orElseThrow().refusedReason = LoginCardState.RefusedReason.SITE_CHANGED;

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.siteMessage()).isEqualTo(SITE_TEXT);
        assertThat(logins.entry(browser(OWNER), key).orElseThrow().refusedReason).as("사람이 다시 해 보기를 눌렀으면 앞 거절의 까닭은 사라진다").isNull();
    }


    /** 제출한 두 칸이 다시 보이고 판단이 {@code message} 를 까닭으로 옮긴 답이다. */
    private static String cameBack(String message) {
        return CREDENTIALS.replace("}", ", \"error\": 0, \"message\": \"" + message + "\"}");
    }


    @Test
    @DisplayName("제출한 칸으로 돌아온 화면에서 판단이 사이트 안내를 옮겼으면 카드가 그 까닭을 칸 위에 보인다")
    void cameBackShowsSiteReason() {
        LoginCardState card = submitted(UUID.randomUUID(), screen(5, SITE_TEXT, true), cameBack("잠시 뒤 다시 하래요"));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.siteMessage()).isEqualTo("잠시 뒤 다시 하래요");
        assertThat(card.hint()).isNull();
    }


    @Test
    @DisplayName("제출한 칸으로 돌아왔는데 사이트 안내가 없으면 카드가 사이트가 받지 않았다는 안내와 큰 화면 단추를 보인다")
    void cameBackWithoutReasonTellsNextStep() {
        LoginCardState card = submitted(UUID.randomUUID(), screen(5, null, false), CREDENTIALS);

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.siteMessage()).isNull();
        assertThat(card.hint()).isEqualTo(LoginCardMarks.NOT_ACCEPTED);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("판단이 옮긴 까닭에 넣은 비밀번호나 아이디가 들어 있으면 카드와 로그에 남기지 않고 까닭 없는 안내로 바꾼다")
    void cameBackReasonWithEnteredValueIsDropped() {
        try (LogCapture logs = LogCapture.of(LoginJudging.class, Level.DEBUG)) {
            LoginCardState card = submitted(UUID.randomUUID(), screen(5, SITE_TEXT, true), cameBack(SECRET + " 는 틀린 비밀번호예요"));

            assertThat(card.siteMessage()).isNull();
            assertThat(card.hint()).isEqualTo(LoginCardMarks.NOT_ACCEPTED);
            assertThat(card.toString()).doesNotContain(SECRET);
            assertThat(String.join("\n", logs.messages(Level.DEBUG))).doesNotContain(SECRET).doesNotContain(USER);
        }
    }


    @Test
    @DisplayName("승인 대기에서 다시 요청하면 저장값이나 앞서 거부된 값이 아니라 사람이 마지막에 낸 값을 다시 넣고, 받은 때는 바꾸지 않는다")
    void approvalRetryRefillsLastSubmittedValues() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        Instant received = now.plusSeconds(5);
        entry.submitted(JudgeDoubles.sent(entry.site, tab.loginHost(), USER, "last-secret", received));
        entry.step = LoginStep.HUMAN;
        entry.approvalSeen = true;
        now = now.plusSeconds(60);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(31, null, false)));
        judge.answer.set(CREDENTIALS);

        approvals.retry(browser(OWNER), key, STUCK);

        assertThat(judgedFills).containsExactly(Set.of("username=" + USER, "password=last-secret"));
        assertThat(entry.current.at()).isEqualTo(received);
        verify(fill, never()).card(any(), any(), any());
    }


    @Test
    @DisplayName("승인 대기에서 다시 요청했는데 이미 로그인된 화면이 열리면, 다시 넣지 못한 마지막 값은 그 값으로 끝났는지 알 수 없어 확인 안 됨으로 저장한다")
    void approvalRetryOnLoggedInScreenKeepsValuesUnverified() {
        StoredLogins stored = StoredLogins.behind(saved, clock);
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.submitted(JudgeDoubles.sent(entry.site, tab.loginHost(), USER, "last-secret", now.plusSeconds(5)));
        entry.step = LoginStep.HUMAN;
        entry.approvalSeen = true;
        now = now.plusSeconds(60);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(31, null, false)));
        judge.answer.set("{\"login\": true, \"stage\": \"done\"}");

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));

        assertThat(judgedFills).isEmpty();
        assertThat(card.step()).isEqualTo(LoginStep.DONE);
        assertThat(stored.password(entry.site)).isEqualTo("last-secret");
        assertThat(stored.row(entry.site).status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("거부된 뒤 다른 카드가 새 값을 저장했으면, 다른 값을 다시 내 틀려도 옛 값이 새 값을 덮지 않고, 같은 값을 다시 내 거부됐으면 나중에 낸 그 값을 저장한다")
    void lateSaveUsesTimeOfEachValue(boolean same) {
        StoredLogins stored = StoredLogins.behind(saved, clock);
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        Instant stolen = now.plusSeconds(2);
        now = stolen;
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        stored.savedElsewhere(OWNER, entry.site, tab.loginHost(), "newer-user", "newer-secret");
        now = now.plusSeconds(3);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(31, null, false)));
        judge.answer.set(same ? REJECTED : "{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2}");

        LoginCardState card = CardFollows.unfold(logins, OWNER, key,
            logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", same ? SECRET : "other-secret"), ORIGIN));

        assertThat(card.step()).isEqualTo(same ? LoginStep.REJECTED : LoginStep.WRONG);
        now = now.plusSeconds(1);
        logins.end(key, false);
        assertThat(stored.password(entry.site)).isEqualTo(same ? SECRET : "newer-secret");
        assertThat(stored.row(entry.site).status()).isEqualTo(same ? SavedLoginStatus.UNVERIFIED : SavedLoginStatus.READY);
        assertThat(stored.row(entry.site).savedAt()).isEqualTo(same ? now : stolen);
        assertThat(stored.method(entry.site)).isEqualTo(LoginMethod.Kind.SITE);
    }


    @ParameterizedTest
    @ValueSource(strings = {"opened", "wrong"})
    @DisplayName("거부된 뒤 원격 화면을 열기만 하고 로그인 칸으로 돌아오거나 화면에서 낸 다른 값이 틀려도, 앞서 거부된 값은 카드가 닫힐 때 저장한다")
    void screenKeepsRejectedValues(String screen) {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(31, null, false)));
        boolean wrong = "wrong".equals(screen);
        judge.answer.set(wrong ? "{\"login\": true, \"stage\": \"wrong\", \"username\": 1, \"passwordField\": 2}" : CREDENTIALS);
        if (wrong) {
            entry.watch = () -> {
            };
            entry.capture(values("username", USER, "password", "other-secret"), now, entry.site, tab.loginHost());
            logins.done(browser(OWNER), key);
            assertThat(entry.captured.get()).as("화면에서 낸 틀린 값은 버린다").isNull();
        } else {
            // 첫 읽기가 바뀐 화면의 판단을 부르고 다음 읽기가 그 결과를 보인다
            logins.view(browser(OWNER), key, STUCK, ORIGIN);
            now = now.plusSeconds(1);
            assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).fields()).containsExactly("username", "password");
        }

        assertThat(entry.unfinished()).singleElement()
            .satisfies(kept -> assertThat(new String(kept.password(), StandardCharsets.UTF_8)).isEqualTo(SECRET));
        logins.end(key, false);
        assertThat(savedStatuses).containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("제출한 칸으로 돌아온 뒤 원격 화면을 열었으면, 화면에서 아무것도 내지 않고 돌아와도 사이트가 받지 않았다는 안내를 달지 않는다")
    void cameBackAfterScreenHasNoRefusal() {
        UUID key = UUID.randomUUID();
        assertThat(submitted(key, screen(5, null, false), CREDENTIALS).hint()).isEqualTo(LoginCardMarks.NOT_ACCEPTED);

        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        LoginCardState card = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.hint()).isNull();
    }


    @Test
    @DisplayName("「다 했어요」 의 확인이 늦게 실패한 뒤 화면을 다시 읽는 동안은 로그인이 안 됐다고 하지 않고, 읽은 결과가 끝이 아닐 때 안내를 단다")
    void lateFailureWaitsForTheNextJudgment() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, true), cameBack("잠시 뒤 다시 하래요"));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        logins.markNotDone(browser(OWNER), key);
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(6, "새 화면", false)));

        LoginCardState reading = logins.view(browser(OWNER), key, STUCK, ORIGIN);
        now = now.plusSeconds(1);
        LoginCardState read = logins.view(browser(OWNER), key, STUCK, ORIGIN);

        assertThat(reading.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(reading.hint()).isNull();
        assertThat(read.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(read.hint()).isEqualTo(LoginCardMarks.NOT_DONE);
    }


    @Test
    @DisplayName("늦게 끝난 「다 했어요」 가 로그인의 끝이 아니면 카드 읽기마다 안내를 달고, 원격 화면을 다시 열거나 값을 다시 내면 지운다")
    void lateNotDoneStaysUntilTheNextAct() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, true), cameBack("잠시 뒤 다시 하래요"));
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);

        logins.markNotDone(browser(OWNER), key);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).hint()).isEqualTo(LoginCardMarks.NOT_DONE);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).hint()).as("다음 읽기에도 남는다").isEqualTo(LoginCardMarks.NOT_DONE);
        logins.screen(browser(OWNER), key, STUCK, ORIGIN);
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).hint()).isNull();

        logins.markNotDone(browser(OWNER), key);
        assertThat(submitted(key, screen(6, SITE_TEXT, true), cameBack("잠시 뒤 다시 하래요")).hint()).isNull();
        assertThat(logins.view(browser(OWNER), key, STUCK, ORIGIN).hint()).as("다시 낸 뒤의 카드 읽기").isNull();
    }


    @Test
    @DisplayName("다른 요청이 처리 중일 때 읽은 카드에도 「다 했어요」 가 끝나지 않았다는 안내와 값을 넣지 않은 까닭이 함께 붙는다")
    void lockedReadKeepsNotDoneAndRefusedReason() {
        UUID key = UUID.randomUUID();
        logins.view(browser(OWNER), key, STUCK, ORIGIN);
        LoginCardState refused = logins.submit(browser(OWNER), key, STUCK, values("username", USER, "password", SECRET).shownOn("example.com"), ORIGIN);
        assertThat(refused.refusedReason()).isEqualTo(LoginCardState.RefusedReason.SITE_CHANGED);
        assertThat(refused.hint()).isNull();
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        logins.markNotDone(browser(OWNER), key);

        LoginCardState read;
        entry.lock.lock();
        try {
            read = CompletableFuture.supplyAsync(() -> logins.view(browser(OWNER), key, STUCK, ORIGIN)).join();
        } finally {
            entry.lock.unlock();
        }

        assertThat(read.hint()).isEqualTo(LoginCardMarks.NOT_DONE);
        assertThat(read.refusedReason()).isEqualTo(LoginCardState.RefusedReason.SITE_CHANGED);
    }


    @Test
    @DisplayName("로그인 입구를 눌러 들어온 카드의 다시 해 보기는, 다시 연 첫 화면에서 입구를 눌러 로그인 화면까지 들어간 뒤 쥔 값을 넣는다")
    void rejectedRetryEntersAgainBeforeFilling() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        logins.entry(browser(OWNER), key).orElseThrow().entered = true;
        opensFormFromEntrance();

        CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));

        assertThat(judgedFills).containsExactly(Set.of("username=" + USER, "password=" + SECRET));
    }


    @Test
    @DisplayName("로그인 입구를 눌러 들어온 카드의 다시 해 보기에서 다시 넣을 값이 없으면, 로그인 화면까지 다시 들어간 뒤 빈 칸과 함께 사이트의 거부 문구를 보인다")
    void rejectedRetryKeepsMessageAfterEntering() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginEntry entry = logins.entry(browser(OWNER), key).orElseThrow();
        entry.entered = true;
        entry.wipe();
        when(fill.card(any(), any(), any(), eq(true))).thenReturn(Optional.empty());
        opensFormFromEntrance();

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, approvals.retry(browser(OWNER), key, STUCK));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.siteMessage()).isEqualTo(SITE_TEXT);
    }


    /** 로그인 단추만 있는 첫 화면이고, 그 단추를 누르면 로그인 칸이 나온다. */
    private void opensFormFromEntrance() {
        when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(new LoginScreenDigest("https://www.naver.com/", "첫 화면", 9,
            List.of(new LoginScreenDigest.Text(0, "로그인", 1)), List.of(new LoginScreenDigest.Element(1, "button", "", "", "로그인")), List.of())));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": 1, \"use\": \"continue\"}], \"service\": \"site\", \"auto\": 1}");
        doAnswer(call -> {
            when(elements.digest(browser(OWNER), "LOGIN1")).thenReturn(Optional.of(screen(10, null, false)));
            judge.answer.set(CREDENTIALS);
            return PressOutcome.PRESSED;
        }).when(elements).attempt(any(), any(), any(), any());
    }
}
