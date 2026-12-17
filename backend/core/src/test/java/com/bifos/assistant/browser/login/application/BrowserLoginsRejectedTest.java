package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 카드 값이 사이트 거부(REJECTED)를 만나거나 넣은 칸이 글 없이 다시 보일 때(RETURNED)의 카드와 저장, 그 카드의 "다시 해 보기" 를 본다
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
    private static final String CREDENTIALS = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2}";
    private static final String PASSWORD_ONLY = "{\"login\": true, \"stage\": \"credentials\", \"password\": 2}";

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final LoginScreens elements = mock(LoginScreens.class);
    private final SavedLoginFill fill = mock(SavedLoginFill.class);
    private final BrowserRelogin relogin = mock(BrowserRelogin.class);
    private final ProviderSteps steps = BrowserLoginsTest.passthroughSteps();
    private final JudgeDoubles judge = new JudgeDoubles();
    private final AtomicReference<SaveOutcome> saveOutcome = new AtomicReference<>(SaveOutcome.SAVED);
    private final List<SavedLoginStatus> savedStatuses = new ArrayList<>();
    /** 운전기가 칸에 넣은 값이다. 값마다 "칸=값" 으로 둔다. */
    private final List<String> filled = new ArrayList<>();
    /** 판단이 고른 칸으로 넣은 값이다(판단을 보인 화면에 넣을 때). 부를 때마다 "칸=값" 묶음 하나다. */
    private final List<Set<String>> judgedFills = new ArrayList<>();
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
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = BrowserLoginsTest.cards(driver, saved, new LoginWaits(driver, clock));
        LoginJudging judging = judge.judging(elements, cards, clock);
        LoginFill loginFill = new LoginFill(driver, judging, mock(LoginReads.class), mock(BrowserLoginLink.class)) {
            @Override
            Optional<Judged> fill(LoginEntry entry, LoginValues values) {
                if (entry.shown == null) {
                    return super.fill(entry, values);
                }
                judgedFills.add(kinds(values));
                return Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 20 + judgedFills.size(), "password"), submitted(), true));
            }
        };
        logins = new BrowserLogins(driver, judging, loginFill, mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class), cards, BrowserLoginsTest.passthroughSteps(), clock);
        approvals = new LoginApprovals(logins, elements, judging, driver, fill, steps, cards, JudgeDoubles.accountPicks(),
            relogin, clock);
        tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
        });
        when(driver.inspect(OWNER, STUCK)).thenReturn(Optional.of(form(LOGIN, 1, "username", "password")));
        when(driver.open(OWNER, STUCK)).thenReturn(Optional.of(tab));
        when(driver.progress(eq(OWNER), eq("nid.naver.com"), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.close(anyLong(), anyString(), anySet())).thenReturn(true);
        when(driver.reopen(OWNER, tab)).thenReturn(true);
        when(driver.judge(eq(OWNER), eq(tab), any()))
            .thenAnswer(call -> new Judged(LoginStep.CREDENTIALS, form(LOGIN, 9, "username", "password"), call.getArgument(2)));
        when(driver.judge(eq(OWNER), eq(tab), eq(LoginForm.Progress.FRESH)))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 9, "username", "password"), LoginForm.Progress.FRESH));
        when(saved.save(eq(OWNER), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            ((LoginCredentials)call.getArgument(3)).wipe();
            savedStatuses.add(call.getArgument(4));
            return saveOutcome.get();
        });
    }


    /** 아이디와 비밀번호를 넣고 제출한 뒤 바뀐 화면을 {@code answer} 로 판단해 펼친 카드다. */
    private LoginCardState submitted(UUID key, LoginScreenDigest after, String answer) {
        logins.view(OWNER, key, STUCK, ORIGIN);
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(after));
        judge.answer.set(answer);
        when(driver.fill(eq(OWNER), eq(tab), any(), any())).thenAnswer(call -> {
            LoginValues values = call.getArgument(3);
            for (String kind : List.of("username", "password")) {
                values.get(kind).ifPresent(value -> filled.add(kind + "=" + new String(value, StandardCharsets.UTF_8)));
            }
            return new Judged(LoginStep.CREDENTIALS, form(LOGIN, after.timeOrigin(), "username", "password"), submitted(), true);
        });
        return CardFollows.unfold(logins, OWNER, key, logins.submit(OWNER, key, STUCK, values("username", USER, "password", SECRET), ORIGIN));
    }


    @Test
    @DisplayName("카드 값을 넣고 제출한 뒤 사이트가 거부하면 REJECTED 와 사이트 문구, 큰 화면 단추이고 그 값을 확인 안 됨으로 한 번 저장해 saved 가 unverified 다")
    void rejectedSavesCardValuesUnverified() {
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginCardState again = logins.view(OWNER, key, STUCK, ORIGIN);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isEqualTo(SITE_TEXT);
        assertThat(card.saved()).isEqualTo(LoginCardMarks.UNVERIFIED);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(card.toString()).doesNotContain(SECRET).doesNotContain(USER);
        assertThat(again.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(savedStatuses).as("같은 값은 카드를 다시 읽어도 한 번만 저장한다").containsExactly(SavedLoginStatus.UNVERIFIED);
    }


    @Test
    @DisplayName("거부를 만난 값을 저장하지 않으면(막는 사이트, 꺼진 스위치) saved 없이 REJECTED 이고 진행 기록이 든 아이디와 비밀번호를 지운다")
    void rejectedWithoutSaveWipesValues() {
        saveOutcome.set(SaveOutcome.BLOCKED);
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, SITE_TEXT, false), REJECTED);

        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.saved()).isNull();
        assertThat(entry.username).isNull();
        assertThat(entry.password).isNull();
    }


    @Test
    @DisplayName("사이트 문구에 넣은 아이디가 되풀이되면(대소문자가 달라도) 문구 없이 REJECTED 다")
    void rejectedMessageWithEnteredValueIsDropped() {
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, USER.toUpperCase() + " 계정을 찾을 수 없습니다", false), REJECTED);

        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isNull();
    }


    @Test
    @DisplayName("넣고 제출한 아이디와 비밀번호 칸이 글 없이 다시 보이면 RETURNED 이고 값은 저장하지 않으며, 창 글이 있었으면 그 글을 문구로 보인다")
    void sameFieldsBackAreReturned() {
        UUID plain = UUID.randomUUID();
        LoginCardState card = submitted(plain, screen(5, null, false), CREDENTIALS);

        UUID withDialog = UUID.randomUUID();
        LoginCardState dialogCard = submitted(withDialog, screen(6, SITE_TEXT, true), CREDENTIALS);

        assertThat(card.step()).isEqualTo(LoginStep.RETURNED);
        assertThat(card.fields()).isEmpty();
        assertThat(card.siteMessage()).isNull();
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(dialogCard.step()).isEqualTo(LoginStep.RETURNED);
        assertThat(dialogCard.siteMessage()).isEqualTo(SITE_TEXT);
        assertThat(savedStatuses).isEmpty();
    }


    @Test
    @DisplayName("제출 뒤 넣은 칸이 다시 보이면(값을 다시 넣어야 하는 화면) 서버가 쥔 값으로 그 자리에서 한 번만 다시 넣고, 그래도 같으면 RETURNED 카드이며 저장하지 않는다")
    void sameFieldsBackAreRefilledOnce() {
        UUID key = UUID.randomUUID();

        LoginCardState card = submitted(key, screen(5, null, false), CREDENTIALS);

        assertThat(judgedFills).as("한 번만 다시 넣는다").containsExactly(Set.of("username=" + USER, "password=" + SECRET));
        assertThat(card.step()).isEqualTo(LoginStep.RETURNED);
        assertThat(savedStatuses).isEmpty();
    }


    /** 아이디와 비밀번호를 넣고 제출한 뒤 비밀번호 칸만 보인 카드(다시 넣기가 돌지 않는 화면)로 둔 진행 기록이다. 다음 판단은 두 칸이 다시 보인다고 답한다. */
    private LoginEntry passwordOnlyAfterSubmit(UUID key) {
        submitted(key, screen(5, null, false), PASSWORD_ONLY);
        assertThat(judgedFills).as("비밀번호 칸만 보인 화면은 다시 넣지 않는다").isEmpty();
        judge.answer.set(CREDENTIALS);
        return logins.entry(OWNER, key).orElseThrow();
    }


    @Test
    @DisplayName("그림 답을 넣을 때 판단이 같은 화면에서 앞서 넣은 비밀번호 칸도 골랐으면 쥔 비밀번호를 같은 제출에 함께 넣고, 답을 낸 뒤라 칸이 다시 보여도 답 없이 다시 넣지 않고 판단이 고른 칸을 사람에게 묻는다")
    void captchaOnlySubmitKeepsFilledFieldsForRefill() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());

        entry.lock.lock();
        LoginCardState card;
        try {
            card = logins.fillAndApply(entry, OWNER, values("captcha", "AB12"));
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
        entry.username = null;
        entry.password = null;
        entry.savedFilled = true;
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0, null)));
        when(saved.open(eq(OWNER), anyString(), anySet()))
            .thenAnswer(call -> Optional.of(new LoginCredentials(USER.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))));

        entry.lock.lock();
        try {
            logins.fillAndApply(entry, OWNER, values("captcha", "AB12"));
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills).containsExactly(Set.of("password=" + SECRET));
        verify(saved, times(1)).open(OWNER, entry.site, Set.of("password"));
        verify(saved, times(1)).markAttempt(eq(OWNER), anyString());
        assertThat(entry.username).as("저장소에서 꺼낸 값은 끝날 때 다시 저장할 후보가 아니다").isNull();
        assertThat(entry.password).isNull();
    }


    @Test
    @DisplayName("저장한 값으로 넣은 진행이라도 그 줄의 최근 1시간 시도가 상한(3번)이면 다시 꺼내지 않고, 답을 낸 진행이라 판단이 고른 칸을 사람에게 묻는다")
    void savedRefillStopsAtAttemptLimit() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());
        entry.username = null;
        entry.password = null;
        entry.savedFilled = true;
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", BrowserRelogin.MAX_ATTEMPTS, null)));

        entry.lock.lock();
        LoginCardState card;
        try {
            card = logins.fillAndApply(entry, OWNER, values("captcha", "AB12"));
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
            return logins.fillAndApply(entry, OWNER, values("captcha", captcha));
        } finally {
            entry.lock.unlock();
        }
    }


    @Test
    @DisplayName("보안문자 화면에서 판단이 답 칸만 골라 답만 넣었고 다음 화면이 아이디, 비밀번호와 보안문자를 함께 보이면, 쥔 값을 답 없이 다시 넣지 않고 카드는 보안문자만 묻고 답을 넣을 때 쥔 아이디, 비밀번호를 같은 제출로 넣는다")
    void captchaWithCredentialsAfterAnswerAsksOnlyAnswerAndJoins() {
        when(elements.capture(eq(OWNER), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        UUID key = UUID.randomUUID();
        LoginCardState asked = submitted(key, captchaScreen(5), "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 4}}");
        assertThat(asked.step()).isEqualTo(LoginStep.CAPTCHA);
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"captcha\": {\"image\": 3, \"field\": 4}}");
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
        when(elements.capture(eq(OWNER), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        UUID key = UUID.randomUUID();
        submitted(key, captchaScreen(5), "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 4}}");
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        entry.username = null;
        entry.password = null;
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"captcha\": {\"image\": 3, \"field\": 4}}");

        LoginCardState again = answer(entry, "AB12");

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.fields()).containsExactly("username", "password", "captcha");
    }


    @Test
    @DisplayName("저장 값으로 넣은 진행이라도 최근 1시간 시도가 상한(3번)이면 보안문자만 묻지 않고 아이디, 비밀번호, 답을 함께 묻는다. 답만 받으면 저장 값을 꺼내지 못해 같은 카드가 되풀이된다")
    void captchaWithCredentialsAtSavedLimitAsksAll() {
        when(elements.capture(eq(OWNER), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        UUID key = UUID.randomUUID();
        submitted(key, captchaScreen(5), "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 3, \"field\": 4}}");
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        entry.username = null;
        entry.password = null;
        entry.savedFilled = true;
        when(saved.available()).thenReturn(true);
        when(saved.target(eq(OWNER), anyString())).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", BrowserRelogin.MAX_ATTEMPTS, null)));
        judge.answer.set("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"password\": 2, \"captcha\": {\"image\": 3, \"field\": 4}}");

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
            logins.fillAndApply(entry, OWNER, values("captcha", "AB12"));
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills.getFirst()).as("그림 답만 넣는다").isEmpty();
    }


    @Test
    @DisplayName("판단이 늦어 접힌 카드를 뒤 따라가기가 카드 읽기 길로 정할 때도 넣은 칸이 다시 보이면 쥔 값으로 한 번만 다시 넣는다")
    void followedViewRefillsOnce() {
        LoginEntry entry = passwordOnlyAfterSubmit(UUID.randomUUID());
        // 판단이 끝난 뒤의 화면이다. 앞서 본 화면과 달라 카드 읽기가 새로 판단한다
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(screen(6, null, false)));

        entry.lock.lock();
        LoginCardState card;
        LoginCardState again;
        try {
            // 카드 읽기는 화면이 잠시 그대로일 때만 판단한다. 처음 읽기는 판단 중이고, 시간이 지난 다음 읽기가 판단을 받는다
            assertThat(logins.viewTab(entry, OWNER).step()).isEqualTo(LoginStep.JUDGING);
            now = now.plusSeconds(10);
            card = logins.viewTab(entry, OWNER);
            again = logins.viewTab(entry, OWNER);
        } finally {
            entry.lock.unlock();
        }

        assertThat(judgedFills).as("두 번 읽어도 한 번만 다시 넣는다").containsExactly(Set.of("username=" + USER, "password=" + SECRET));
        assertThat(card.step()).isEqualTo(LoginStep.RETURNED);
        assertThat(again.step()).isEqualTo(LoginStep.RETURNED);
    }


    @Test
    @DisplayName("아이디만 넣은 뒤 비밀번호 칸만 보이는 화면은 넣은 칸이 다시 있지 않아 글 없이 돌아옴이 아니다")
    void usernameThenPasswordIsNotReturned() {
        UUID key = UUID.randomUUID();
        logins.view(OWNER, key, STUCK, ORIGIN);
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(screen(5, null, false)));
        judge.answer.set(PASSWORD_ONLY);
        LoginValues entered = values("username", USER);
        when(driver.fill(eq(OWNER), eq(tab), any(), eq(entered)))
            .thenReturn(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 5, "password"), submitted(), true));

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, logins.submit(OWNER, key, STUCK, entered, ORIGIN));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("password");
    }


    @Test
    @DisplayName("사이트 거부 카드의 다시 해 보기는 로그인 탭을 처음 주소로 다시 열고 그 사이트 줄의 저장값을 사람의 다시 시도로 넣으며 시도에 세지 않고 접힌다")
    void rejectedRetryFillsSavedValues() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        when(fill.card(any(), any(), eq(LoginStep.CREDENTIALS), eq(true)))
            .thenReturn(Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 10, "username", "password"), submitted(), true)));

        LoginCardState state = approvals.retry(OWNER, key, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.WORKING);
        assertThat(state.working()).isEqualTo(LoginCardMarks.CREDENTIALS);
        verify(driver).reopen(OWNER, tab);
        verify(fill).card(any(), any(), eq(LoginStep.CREDENTIALS), eq(true));
        verify(relogin, never()).countRetry(anyLong(), anyString());
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        assertThat(entry.username).as("저장값으로 넣었으니 거부된 카드 값이 끝날 때 저장값을 덮지 않게 지운다").isNull();
        assertThat(entry.password).isNull();
    }


    @Test
    @DisplayName("간편 로그인의 계정 탭에서 만난 사이트 거부의 다시 해 보기는 원래 사이트 화면에 값을 넣지 않고 고른 간편 로그인 단추부터 다시 한다")
    void providerRetryRestartsProvider() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        LoginEntry entry = logins.entry(OWNER, key).orElseThrow();
        entry.provider = new ProviderStage(new LoginMethod.Option("네이버", "네이버로 로그인", "naver.com"), List.of(), 1, false);
        filled.clear();
        when(steps.again(entry)).thenReturn(Optional.of(new Judged(LoginStep.CREDENTIALS, form(LOGIN, 12, "username", "password"), LoginForm.Progress.FRESH)));

        approvals.retry(OWNER, key, STUCK);

        verify(steps).again(entry);
        verify(driver, never()).reopen(OWNER, tab);
        verify(fill, never()).card(any(), any(), any(), eq(true));
        assertThat(filled).isEmpty();
    }


    @Test
    @DisplayName("아이디를 먼저 받는 사이트에서 글 없이 돌아온 카드의 다시 해 보기는 아이디만 넣고, 다음 화면의 비밀번호 칸에 비밀번호를 따로 넣는다")
    void returnedRetryFillsUsernameThenPassword() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, null, false), CREDENTIALS);
        // 제출 뒤 같은 칸이 다시 보여 서버가 한 번 다시 넣은 기록은 이 테스트가 보는 다시 해 보기와 따로다
        judgedFills.clear();
        when(relogin.countRetry(OWNER, "naver.com")).thenReturn(true);
        when(driver.judge(eq(OWNER), eq(tab), eq(LoginForm.Progress.FRESH)))
            .thenReturn(new Judged(LoginStep.USERNAME, form(LOGIN, 9, "username"), LoginForm.Progress.FRESH));
        List<Set<String>> calls = new ArrayList<>();
        when(driver.fill(eq(OWNER), eq(tab), any(), any())).thenAnswer(call -> {
            calls.add(kinds(call.getArgument(3)));
            return new Judged(LoginStep.CREDENTIALS, form(LOGIN, 13 + calls.size(), "password"), submitted(), true);
        });
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(screen(13, null, false)));
        judge.answer.set(PASSWORD_ONLY);

        approvals.retry(OWNER, key, STUCK);

        assertThat(calls).as("다시 연 첫 화면에는 아이디 칸만 있어 아이디만 넣는다").containsExactly(Set.of("username=" + USER));
        assertThat(judgedFills).as("다음 화면의 비밀번호 칸에는 판단이 고른 칸으로 비밀번호를 넣는다").containsExactly(Set.of("password=" + SECRET));
    }


    @Test
    @DisplayName("사이트 거부 카드에서 넣을 저장값이 없으면 아이디와 비밀번호 칸을 보이고 거부 문구를 칸 위에 그대로 둔다")
    void rejectedRetryWithoutValuesKeepsMessage() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, SITE_TEXT, false), REJECTED);
        when(fill.card(any(), any(), any(), eq(true))).thenReturn(Optional.empty());
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(screen(9, null, false)));
        judge.answer.set(CREDENTIALS);

        LoginCardState card = CardFollows.unfold(logins, OWNER, key, approvals.retry(OWNER, key, STUCK));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(card.siteMessage()).isEqualTo(SITE_TEXT);
    }


    @Test
    @DisplayName("글 없이 돌아온 카드의 다시 해 보기는 진행 기록이 든 카드 값을 다시 넣고 1시간 3번에 세며, 상한이면 넣지 않고 칸을 보인다")
    void returnedRetryRefillsHeldValuesUnderLimit() {
        UUID key = UUID.randomUUID();
        submitted(key, screen(5, null, false), CREDENTIALS);
        when(relogin.countRetry(OWNER, "naver.com")).thenReturn(true);

        LoginCardState state = approvals.retry(OWNER, key, STUCK);

        assertThat(state.step()).isEqualTo(LoginStep.WORKING);
        verify(driver).reopen(OWNER, tab);
        assertThat(filled).containsExactly("username=" + USER, "password=" + SECRET, "username=" + USER, "password=" + SECRET);
        filled.clear();

        UUID limited = UUID.randomUUID();
        submitted(limited, screen(6, null, false), CREDENTIALS);
        when(relogin.countRetry(OWNER, "naver.com")).thenReturn(false);
        when(elements.digest(OWNER, "LOGIN1")).thenReturn(Optional.of(screen(11, null, false)));

        LoginCardState card = CardFollows.unfold(logins, OWNER, limited, approvals.retry(OWNER, limited, STUCK));

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password");
        assertThat(filled).as("상한이면 처음 제출한 값 말고는 넣지 않는다").containsExactly("username=" + USER, "password=" + SECRET);
    }
}
