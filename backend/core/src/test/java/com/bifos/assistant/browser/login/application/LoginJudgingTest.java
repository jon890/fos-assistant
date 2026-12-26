package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * 카드 상태를 판단으로 바꾸는 흐름을 본다. 판단을 띄우지 못한 때(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」), 2단계 인증 요청
 * 단추(「PR8 2단계 인증 요청」), 보안 질문과 그림 글자(「PR8b 카드가 받는 단계 넓히기」)다.
 */
@DisplayName("카드 상태의 판단")
class LoginJudgingTest {

    private static final LoginScreenDigest SCREEN = new LoginScreenDigest("https://login.example.com/login", "로그인", 1, List.of(),
        List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());


    @Test
    @DisplayName("판단을 뒤에서 띄우지 못하면 그 화면을 판단 실패로 끝내 진행 중으로 남기지 않고 큰 화면 단추 카드를 보인다")
    void launchFailureEndsTheSlot() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));
        BackgroundTasks refused = new BackgroundTasks() {
            @Override
            public Thread start(String name, Runnable task) {
                throw new IllegalStateException("refused");
            }


            @Override
            public Thread unstarted(String name, Runnable task) {
                throw new IllegalStateException("refused");
            }
        };
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.empty()), mock(LoginCards.class), refused, JudgeDoubles.accountPicks(),
            mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = new LoginEntry(browser(7L), Instant.parse("2026-12-06T00:00:00Z"));
        entry.judgeOrigin = 11L;
        LoginCardState form = new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of("password"), null, "T1");

        LoginCardState card = judging.card(entry, "T1", form, true);

        assertThat(card.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(entry.judges.result(SCREEN.fingerprint())).isPresent();
    }


    @Test
    @DisplayName("한 진행 기록의 판단이 상한(20번)에 닿으면 새 화면은 판단하지 않고 큰 화면 단추의 UNKNOWN 카드다")
    void callLimitShowsUnknown() {
        LoginScreens elements = JudgeDoubles.screens();
        LoginCards cards = mock(LoginCards.class);
        // 선택지 붙이기는 이 검사의 대상이 아니라 받은 카드를 그대로 돌려준다
        when(cards.offer(any(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
        int[] calls = {0};
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            calls[0]++;
            return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}");
        }), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = new LoginEntry(browser(7L), Instant.parse("2026-12-06T00:00:00Z"));
        entry.judgeOrigin = 11L;
        LoginCardState form = new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of("password"), null, "T1");

        for (int i = 0; i < JudgeSlot.MAX_CALLS; i++) {
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen(i)));
            assertThat(judging.card(entry, "T1", form, true).step()).isEqualTo(LoginStep.CREDENTIALS);
        }
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen(JudgeSlot.MAX_CALLS)));
        LoginCardState limited = judging.card(entry, "T1", form, true);

        assertThat(calls[0]).isEqualTo(JudgeSlot.MAX_CALLS);
        assertThat(limited.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(limited.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    /** 2단계 인증 화면이다. 요청 단추 2번과 3번, 글자 칸 1번이 있다. {@code withField} 가 거짓이면 글자 칸 대신 체크 상자다. */
    private static LoginScreenDigest codeScreen(boolean withField) {
        return codeScreen(withField, "https://login.example.com/verify", 5);
    }


    private static LoginScreenDigest codeScreen(boolean withField, String url, double origin) {
        LoginScreenDigest.Element field = withField ? new LoginScreenDigest.Element(1, "input", "text", "", "인증번호")
            : new LoginScreenDigest.Element(1, "input", "checkbox", "", "동의");
        return new LoginScreenDigest(url, "인증", origin, List.of(new LoginScreenDigest.Text(0, "인증번호를 받을 곳을 고르세요")),
            List.of(field, new LoginScreenDigest.Element(2, "button", "", "", "문자로 받기"), new LoginScreenDigest.Element(3, "button", "", "", "메일로 받기")),
            List.of());
    }


    /** 판단 답을 그대로 돌려주는 판단과 받은 카드를 그대로 돌려주는 카드 붙이기로 만든 판단 연결이다. */
    private static LoginJudging judging(LoginScreens elements, String answer) {
        LoginCards cards = mock(LoginCards.class);
        when(cards.offer(any(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.progress(any(), any(), any(), anyDouble(), any())).thenReturn(LoginForm.Progress.FRESH);
        return new LoginJudging(elements, new LoginJudge(run -> Optional.of(answer)), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(),
            driver, Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
    }


    /** 승인 화면의 기기 기억 체크 1번과 유지 질문 단추 2번이 있는 화면이다. */
    private static LoginScreenDigest keepScreen() {
        return new LoginScreenDigest("https://login.example.com/verify", "인증", 5, List.of(new LoginScreenDigest.Text(0, "앱에서 승인해 주세요")),
            List.of(new LoginScreenDigest.Element(1, "input", "checkbox", "", "이 기기 기억하기"), new LoginScreenDigest.Element(2, "button", "", "", "유지하기")),
            List.of());
    }


    /** 그 판단 답과 운전기로 유지 화면을 판단하는 판단 연결이다. */
    private static LoginJudging keepJudging(LoginScreens elements, String answer, BrowserLoginDriver driver) {
        LoginCards cards = mock(LoginCards.class);
        when(cards.offer(any(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(keepScreen()));
        return new LoginJudging(elements, new LoginJudge(run -> Optional.of(answer)), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(),
            driver, Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
    }


    private static LoginEntry keepEntry(boolean submitted) {
        LoginEntry entry = entry(submitted);
        entry.site = "example.com";
        return entry;
    }


    @Test
    @DisplayName("제출 뒤 승인 화면은 카드를 보이기 전에 기기 기억을 켜고, 서버가 켰으면 켠 사이트에 더한다. 제출 전 승인 화면은 켜지 않는다")
    void approvalTurnsOnRemember() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.PRESSED);
        String answer = "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"keep\": 1}";
        LoginEntry entry = keepEntry(true);

        LoginCardState card = keepJudging(JudgeDoubles.screens(), answer, driver).card(entry, "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.HUMAN);
        assertThat(entry.keptSites).containsExactly("example.com");

        BrowserLoginDriver unused = mock(BrowserLoginDriver.class);
        LoginEntry before = keepEntry(false);
        keepJudging(JudgeDoubles.screens(), answer, unused).card(before, "T1", form(), true);
        verify(unused, never()).keep(any(), any(), anyBoolean());
        assertThat(before.keptSites).isEmpty();
    }


    @Test
    @DisplayName("이미 켜져 있던 기기 기억은 켠 사이트에 더하지 않는다")
    void alreadyOnRememberIsNotKept() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.ALREADY);
        LoginEntry entry = keepEntry(true);

        keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"keep\": 1}", driver)
            .card(entry, "T1", form(), true);

        assertThat(entry.keptSites).isEmpty();
    }


    @Test
    @DisplayName("유지 질문 단추를 누르면 누르기 차례를 올려 새 화면을 판단하는 동안 판단 중이고, 켠 사이트에 더한다")
    void keepAskIsPressedAndJudgedAgain() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.PRESSED,
            KeepPress.TRIED);
        LoginEntry entry = keepEntry(true);

        LoginCardState card = keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2, \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}", driver)
            .card(entry, "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(entry.presses).isEqualTo(1);
        assertThat(entry.keptSites).containsExactly("example.com");
    }


    @Test
    @DisplayName("동의 낱말이나 경계로 누르지 못한 원래 사이트의 유지 질문은 로그인을 마친 화면으로 보고 끝이다")
    void unpressedKeepAskGoesToEnd() {
        String answer = "{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2, \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}";
        BrowserLoginDriver refused = mock(BrowserLoginDriver.class);
        when(refused.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.NONE);
        LoginEntry entry = keepEntry(true);
        assertThat(keepJudging(JudgeDoubles.screens(), answer, refused).card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.DONE);
        assertThat(entry.keptSites).isEmpty();

        BrowserLoginDriver tried = mock(BrowserLoginDriver.class);
        when(tried.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.TRIED);
        LoginEntry pressed = keepEntry(true);
        assertThat(keepJudging(JudgeDoubles.screens(), answer, tried).card(pressed, "T1", form(), true).step()).isEqualTo(LoginStep.DONE);
    }


    @Test
    @DisplayName("비서가 다시 로그인하는 사이 사람이 카드의 화면을 열었으면 승인 화면의 기기 기억을 켜지 않는다")
    void openedScreenDoesNotTurnOnRemember() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        LoginEntry entry = keepEntry(true);
        entry.taken = () -> true;

        keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"keep\": 1}", driver)
            .card(entry, "T1", form(), true);

        verify(driver, never()).keep(any(), any(), anyBoolean());
        assertThat(entry.keptSites).isEmpty();
    }


    @Test
    @DisplayName("사람이 원격 화면을 쥔 동안에는 우리가 제출한 뒤라도 승인 화면의 기기 기억과 유지 질문을 누르지 않는다")
    void screenHeldPressesNothing() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        LoginEntry approval = keepEntry(true);
        approval.screenHeld = true;
        LoginEntry ask = keepEntry(true);
        ask.screenHeld = true;

        keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"approval\", \"guide\": [0], \"keep\": 1}", driver)
            .card(approval, "T1", form(), true);
        keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2, \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}", driver).card(ask, "T1", form(), true);

        verify(driver, never()).keep(any(), any(), anyBoolean());
        assertThat(approval.keptSites).isEmpty();
        assertThat(ask.keptSites).isEmpty();

        // 사람이 카드로 돌아와 단추를 누르면 다시 스스로 누른다
        when(driver.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.PRESSED);
        ask.pressed();
        keepJudging(JudgeDoubles.screens(),
            "{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2, \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}", driver).card(ask, "T1", form(), true);
        assertThat(ask.keptSites).containsExactly("example.com");
    }


    @Test
    @DisplayName("「다 했어요」 뒤 유지 질문이면 우리가 제출하지 않았어도 유지 단추를 누르고 화면을 기다리며, 유지 질문이 아니면 누르지 않는다")
    void keepAskAfterScreenPressesOnlyKeepAsk() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.keep(any(), any(), anyBoolean())).thenReturn(KeepPress.PRESSED);
        LoginEntry entry = keepEntry(false);
        entry.watch = () -> {
        };

        keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2, \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}", driver).autoAfterScreen(entry);

        assertThat(entry.keptSites).containsExactly("example.com");
        verify(driver).settle(browser(7L), "T1");

        BrowserLoginDriver unused = mock(BrowserLoginDriver.class);
        LoginEntry done = keepEntry(false);
        keepJudging(JudgeDoubles.screens(), "{\"login\": true, \"stage\": \"done\"}", unused).autoAfterScreen(done);
        verify(unused, never()).keep(any(), any(), anyBoolean());
        assertThat(done.keptSites).isEmpty();
    }


    /** 로그인 탭 T1 을 연 진행 기록이다. {@code submitted} 면 그 흐름에서 우리가 값을 제출했다. */
    private static LoginEntry entry(boolean submitted) {
        LoginEntry entry = new LoginEntry(browser(7L), Instant.parse("2026-12-06T00:00:00Z"));
        entry.judgeOrigin = 11L;
        entry.tab = new LoginTab("T1", "login.example.com", null);
        if (submitted) {
            entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
            entry.submits = 1;
        }
        return entry;
    }


    private static LoginCardState form() {
        return new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of(), null, "T1");
    }


    @Test
    @DisplayName("판단이 인증번호 요청 단추를 스스로 누를 단추로 고르면 제출 뒤 한 번만 누르고, 그 뒤 카드는 그 단추를 다시 보내기로 남긴다")
    void pressesAutoCodeRequestOnce() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        LoginJudging judging = judging(elements,
            "{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [2], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}");
        LoginEntry entry = entry(true);

        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.JUDGING);
        LoginCardState card = judging.card(entry, "T1", form(), true);

        verify(elements, times(1)).attempt(eq(browser(7L)), any(), eq(new LoginScreenDigest.Doc(null, 5.0)), argThat(element -> element.n() == 2));
        assertThat(card.step()).isEqualTo(LoginStep.CODE);
        assertThat(card.fields()).containsExactly("code");
        assertThat(card.codeRequests()).singleElement().satisfies(request -> {
            assertThat(request.label()).isEqualTo("문자로 받기");
            assertThat(request.resend()).isTrue();
            assertThat(entry.actions).containsKey(request.id());
        });
    }


    @Test
    @DisplayName("판단이 스스로 누를 단추를 고르지 않으면 요청 단추가 하나여도 서버가 누르지 않고 사람이 고르게 보인다")
    void singleCodeRequestWithoutAutoIsNotPressed() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));

        LoginCardState card = judging(elements, "{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [2]}").card(entry(true), "T1", form(), true);

        verify(elements, never()).attempt(any(), any(), any(), any());
        assertThat(card.codeRequests()).singleElement().satisfies(request -> assertThat(request.resend()).isFalse());
    }


    @Test
    @DisplayName("인증번호 요청은 누른 뒤 새 문서가 열려도 다시 제출하기 전에는 스스로 누르지 않고, 제출하기 전에도 누르지 않는다")
    void codeRequestIsPressedOncePerSubmit() {
        String answer = "{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [2], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}";
        LoginScreens elements = JudgeDoubles.screens();
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        LoginJudging judging = judging(elements, answer);
        LoginEntry entry = entry(true);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
        judging.card(entry, "T1", form(), true);
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true, "https://login.example.com/verify2", 9)));
        LoginCardState next = judging.card(entry, "T1", form(), true);

        verify(elements, times(1)).attempt(any(), any(), any(), any());
        assertThat(next.codeRequests()).singleElement().satisfies(request -> assertThat(request.resend()).isTrue());

        LoginScreens before = JudgeDoubles.screens();
        when(before.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
        judging(before, answer).card(entry(false), "T1", form(), true);
        verify(before, never()).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("비서의 다시 로그인 중 사람이 카드의 화면을 열었거나, 사람이 원격 화면을 쥐었거나, 쓸 수 없는 단추이거나, 다른 호스트로 가는 링크면 판단이 골라도 누르지 않는다")
    void autoPressBoundaries() {
        String answer = "{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}";
        LoginEntry screen = entry(true);
        screen.screenHeld = true;
        LoginEntry opened = entry(true);
        opened.taken = () -> true;
        for (LoginEntry entry : List.of(screen, opened)) {
            LoginScreens held = JudgeDoubles.screens();
            when(held.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
            judging(held, answer).card(entry, "T1", form(), true);
            verify(held, never()).attempt(any(), any(), any(), any());
        }
        LoginScreenDigest.Element disabled = new LoginScreenDigest.Element(2, "button", "", "", "계속", "", "", "", -1, "", true, 0);
        LoginScreenDigest.Element away = new LoginScreenDigest.Element(2, "a", "", "", "계속", "", "", "", -1, "ads.other.net", false, 0);
        for (LoginScreenDigest.Element element : List.of(disabled, away)) {
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(new LoginScreenDigest("https://login.example.com/next", "확인", 5, List.of(),
                List.of(element), List.of())));
            judging(elements, answer).card(entry(true), "T1", form(), true);
            verify(elements, never()).attempt(any(), any(), any(), any());
        }
    }


    @Test
    @DisplayName("판단이 동의 화면을 인증번호나 사람 할 일로 잘못 보고 허용 단추를 이어 가기로 골라도 동의 낱말이 든 단추는 누르지 않는다")
    void misjudgedConsentIsNotPressed() {
        LoginScreenDigest.Element field = new LoginScreenDigest.Element(1, "input", "text", "", "인증번호");
        LoginScreenDigest labeled = new LoginScreenDigest("https://login.example.com/consent", "확인", 5, List.of(),
            List.of(field, new LoginScreenDigest.Element(2, "button", "", "", "동의하고 계속")), List.of());
        LoginScreenDigest inside = new LoginScreenDigest("https://login.example.com/consent", "확인", 5,
            List.of(new LoginScreenDigest.Text(0, "이용약관에 동의합니다", 2)), List.of(field, new LoginScreenDigest.Element(2, "button", "", "", "계속")), List.of());
        for (LoginScreenDigest digest : List.of(labeled, inside)) {
            for (String stage : List.of("\"stage\": \"code\", \"code\": 1, \"codeRequests\": [2]", "\"stage\": \"human\"")) {
                LoginScreens elements = JudgeDoubles.screens();
                when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(digest));

                judging(elements, "{\"login\": true, " + stage + ", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}")
                    .card(entry(true), "T1", form(), true);

                verify(elements, never()).attempt(any(), any(), any(), any());
            }
        }
    }


    @Test
    @DisplayName("동의 화면을 계정 고르기로 잘못 보면 전에 고른 계정이 든 단추라도 동의 낱말이 있으면 누르지 않고, 같은 화면에 동의 낱말이 없으면 누른다")
    void rememberedAccountWithConsentIsNotPressed() {
        for (String line : List.of("이용약관에 동의합니다", "최근 사용한 계정")) {
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "ACC1")).thenReturn(Optional.of(new LoginScreenDigest("https://accounts.idp-example.com/choose", "확인", 9,
                List.of(new LoginScreenDigest.Text(0, "김철수", 2), new LoginScreenDigest.Text(1, line, 2)),
                List.of(new LoginScreenDigest.Element(2, "button", "", "", "계속")), List.of())));
            doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
            List<String> inputs = new ArrayList<>();

            rememberingJudging(elements, inputs, "{\"login\": true, \"stage\": \"account\", \"service\": \"provider\", "
                + "\"accounts\": [2], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}").card(providerEntry(), "ACC1", form(), true);

            assertThat(inputs).singleElement().satisfies(input -> assertThat(input).as("전에 고른 계정과 맞는 단추다").contains("\"rememberedAccount\":2"));
            verify(elements, times(line.contains("동의") ? 0 : 1)).attempt(any(), any(), any(), any());
        }
    }


    @Test
    @DisplayName("기억한 계정을 누르기 전에 화면이 바뀌면 지나간 계정 카드를 열지 않고 다시 판단한다")
    void accountChangedBeforeAutoPress() {
        LoginScreens elements = JudgeDoubles.screens();
        LoginScreenDigest before = new LoginScreenDigest("https://accounts.idp-example.com/choose", "확인", 9,
            List.of(new LoginScreenDigest.Text(0, "김철수", 2)), List.of(new LoginScreenDigest.Element(2, "button", "", "", "계속")), List.of());
        when(elements.digest(browser(7L), "ACC1")).thenReturn(Optional.of(before), Optional.of(codeScreen(true)));
        LoginCardState card = rememberingJudging(elements, new ArrayList<>(), "{\"login\": true, \"stage\": \"account\", \"service\": \"provider\", "
            + "\"accounts\": [2], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}").card(providerEntry(), "ACC1", form(), true);
        assertThat(card.step()).isEqualTo(LoginStep.JUDGING);
        verify(elements, never()).attempt(any(), any(), any(), any());
    }


    /** shop-example.com 에 IdP 로 로그인하며 김철수 계정을 고른 적이 있는 사용자의 판단이다. 받은 판단 입력을 {@code inputs} 에 더한다. */
    private static LoginJudging rememberingJudging(LoginScreens elements, List<String> inputs, String answer) {
        // 기억한 계정을 만드는 길도 대역을 쓰므로 아래 when 보다 먼저 만든다
        List<String> remembered = rememberedAccount();
        SavedLogins saved = mock(SavedLogins.class);
        when(saved.method(7L, "shop-example.com"))
            .thenReturn(Optional.of(LoginMethod.provider("IdP 로 계속", "IdP", "idp-example.com", List.of()).withAccount(remembered)));
        return new LoginJudging(elements, new LoginJudge(run -> {
            inputs.add(run.input());
            return Optional.of(answer);
        }), mock(LoginCards.class), JudgeDoubles.NOW, new AccountPicks(JudgeDoubles.userMacs(), saved, elements), mock(BrowserLoginDriver.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
    }


    private static List<String> rememberedAccount() {
        return JudgeDoubles.accountPicks().macs(7L, List.of("김철수")).orElseThrow();
    }


    @Test
    @DisplayName("간편 로그인이 원래 사이트의 서비스 도메인(wanted.jobs 의 wanted.co.kr)으로 돌아온 화면의 \"계속\" 은 제공자 화면으로 보지 않고 누른다")
    void serviceDomainIsOriginalSite() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(new LoginScreenDigest("https://www.wanted.co.kr/welcome", "확인", 5, List.of(),
            List.of(new LoginScreenDigest.Element(2, "button", "", "", "계속")), List.of())));
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        LoginEntry returned = providerEntry();
        returned.site = "wanted.jobs";
        returned.provider.returned = returned.tab;

        judging(elements, "{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2, \"service\": \"site\"}")
            .card(returned, "T1", form(), true);

        verify(elements).attempt(eq(browser(7L)), any(), any(), argThat(element -> element.n() == 2));
    }


    @Test
    @DisplayName("새로 열지 않은 계정 화면의 요약을 읽지 못하면, 판정 식이 찾은 값 칸 대신 화면 열기만 보인다")
    void unreadKeptAccountScreenHidesFields() {
        LoginEntry entry = providerEntry();
        entry.provider.fresh = false;
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "ACC1")).thenReturn(Optional.empty());

        LoginCardState state = judging(elements, "{}").card(entry, "ACC1", new LoginCardState("idp-example.com", "accounts.idp-example.com",
            LoginStep.CREDENTIALS, List.of("username", "password"), null, "ACC1"), true);

        assertThat(state.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(state.fields()).isEmpty();
    }


    @Test
    @DisplayName("확인된 제공자에서 원래 사이트가 함께 쓰는 다른 도메인의 로그인 화면으로 돌아오면, 주소 확인 없이 돌아온 화면으로 보고 그 도메인에 값을 받는다")
    void returnToOtherServiceDomainAsksNoConfirm() {
        LoginEntry entry = providerEntry();
        entry.site = "wanted.jobs";
        LoginScreenDigest digest = new LoginScreenDigest("https://www.wanted.co.kr/login", "로그인", 5, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호"), new LoginScreenDigest.Element(2, "button", "", "", "로그인")), List.of());
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(digest));
        LoginJudging judging = judging(elements,
            "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1, \"submit\": 2, \"service\": \"site\"}");

        judging.card(entry, "T1", form(), true);
        LoginCardState state = judging.card(entry, "T1", form(), true);

        assertThat(entry.provider.backOnSite()).isTrue();
        assertThat(entry.workingSite()).isEqualTo("wanted.co.kr");
        assertThat(entry.takesValues("www.wanted.co.kr")).as("돌아온 도메인에 값을 받는다").isTrue();
        assertThat(state.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(LoginCards.state(entry, null).provider()).as("원래 사이트의 카드라 제공자와 주소 확인이 없다").isNull();
    }


    @Test
    @DisplayName("제공자 화면의 \"계속\" 은 판단이 골라도 누르지 않고 카드로 묻는다. 판단이 원래 사이트 화면이라고 잘못 답해도 도메인이 다르면 같고, 원래 사이트의 \"계속\" 은 누른다")
    void providerContinueIsAsked() {
        String human = "{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2, \"service\": ";
        LoginScreenDigest provider = new LoginScreenDigest("https://accounts.idp-example.com/share", "확인", 5,
            List.of(new LoginScreenDigest.Text(0, "이름과 이메일을 shop-example.com 과 공유합니다")), List.of(new LoginScreenDigest.Element(2, "button", "", "", "계속")), List.of());
        LoginScreenDigest site = new LoginScreenDigest("https://www.shop-example.com/welcome", "확인", 5, List.of(),
            List.of(new LoginScreenDigest.Element(2, "button", "", "", "계속")), List.of());
        for (String service : List.of("\"provider\"", "\"site\"", "null")) {
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "ACC1")).thenReturn(Optional.of(provider));
            LoginEntry entry = providerEntry();

            judging(elements, human + service + "}").card(entry, "ACC1", form(), true);

            verify(elements, never()).attempt(any(), any(), any(), any());
        }

        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(site));
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        LoginEntry returned = providerEntry();
        returned.provider.returned = returned.tab;
        judging(elements, human + "\"site\"}").card(returned, "T1", form(), true);
        verify(elements).attempt(eq(browser(7L)), any(), any(), argThat(element -> element.n() == 2));
    }


    /** 계정 로그인 탭 ACC1 을 거치는 간편 로그인 진행이다. */
    private static LoginEntry providerEntry() {
        LoginEntry entry = entry(true);
        entry.site = "shop-example.com";
        entry.provider = new ProviderStage(new LoginMethod.Option("IdP", "IdP 로 계속", "idp-example.com"), List.of(), 1, false);
        entry.provider.account = new LoginTab("ACC1", "accounts.idp-example.com", null);
        entry.provider.accountSite = "idp-example.com";
        return entry;
    }


    @Test
    @DisplayName("제공자에만 제출한 뒤 원래 사이트의 인증번호 요청은 누르지 않고 그 사이트에 제출한 뒤에만 누른다")
    void requestAfterReturnRequiresSiteSubmit() {
        for (String submitted : List.of("idp-example.com", "example.com")) {
            LoginEntry entry = providerEntry();
            entry.site = "example.com";
            entry.provider.returned = entry.tab;
            entry.credentialsSite = submitted;
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
            doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
            judging(elements, "{\"login\":true,\"stage\":\"code\",\"code\":1,\"codeRequests\":[2],"
                + "\"buttons\":[{\"n\":2,\"use\":\"continue\"}],\"auto\":2}").card(entry, "T1", form(), true);
            verify(elements, times(submitted.equals(entry.site) ? 1 : 0)).attempt(any(), any(), any(), any());
        }
    }


    @Test
    @DisplayName("인증번호 화면의 이어 가기 단추는 판단이 요청으로 적지 않았어도 요청으로 보아, 같은 문서에 글자 칸이 없거나 다른 사이트 화면이면 누르지 않는다")
    void codeAutoNeedsFieldAndSameSite() {
        String answer = "{\"login\": true, \"stage\": \"code\", \"codeRequests\": [3], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}";
        for (LoginScreenDigest digest : List.of(codeScreen(false), codeScreen(true, "https://verify.other.net/code", 5))) {
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(digest));
            judging(elements, answer).card(entry(true), "T1", form(), true);
            verify(elements, never()).attempt(any(), any(), any(), any());
        }

        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        LoginEntry entry = entry(true);
        judging(elements, answer).card(entry, "T1", form(), true);
        assertThat(entry.requestedAt).as("요청으로 세어 같은 제출에서 다시 누르지 않는다").isEqualTo(entry.submits);
    }


    @Test
    @DisplayName("전에 고른 계정이 아니면 판단이 스스로 누를 단추로 골라도 누르지 않고 카드에서 고르게 한다")
    void unknownAccountIsAsked() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(accountScreen()));

        LoginCardState card = judging(elements,
            "{\"login\": true, \"stage\": \"account\", \"accounts\": [1, 2], \"buttons\": [{\"n\": 1, \"use\": \"continue\"}], \"auto\": 1}").card(entry(true),
                "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.ACCOUNT);
        verify(elements, never()).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("우리가 값을 제출하지 않은 흐름의 유지 질문은 판단이 골라도 누르지 않는다")
    void keepAskNeedsOurSubmit() {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);

        keepJudging(JudgeDoubles.screens(),
            "{\"login\": true, \"stage\": \"keep_ask\", \"keep\": 2, \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}", driver)
                .card(keepEntry(false), "T1", form(), true);

        verify(driver, never()).keep(any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("동의 화면이나 동의 안내가 함께 있는 계정 고르기는 판단이 스스로 누를 단추로 골라도 누르지 않고 사람에게 보인다")
    void consentIsNeverAutoPressed() {
        for (String stage : List.of("\"stage\": \"consent\"", "\"stage\": \"account\", \"accounts\": [2]")) {
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
            String answer = "{\"login\": true, " + stage + ", \"consent\": {\"items\": [0], \"allow\": 3}, "
                + "\"buttons\": [{\"n\": 2, \"use\": \"continue\"}, {\"n\": 3, \"use\": \"continue\"}], \"auto\": 2}";

            assertThat(judging(elements, answer).card(entry(true), "T1", form(), true).step()).isIn(LoginStep.CONSENT, LoginStep.ACCOUNT);

            verify(elements, never()).attempt(any(), any(), any(), any());
        }
    }


    @Test
    @DisplayName("로그인 화면이 아니라는 답의 카드는 판단이 쓴 한 줄을 보인다")
    void notLoginShowsJudgmentMessage() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));

        LoginCardState card = judging(elements, "{\"login\": false, \"done\": false, \"message\": \"화면에서 로그인됐는지 확인해 주세요\"}").card(entry(true), "T1",
            form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.NOT_LOGIN);
        assertThat(card.siteMessage()).isEqualTo("화면에서 로그인됐는지 확인해 주세요");
    }


    @Test
    @DisplayName("고를 단추의 화면 글에 넣은 아이디가 들었으면 그 자리를 가려 보인다")
    void choiceLabelHidesHeldValue() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(new LoginScreenDigest("https://login.example.com/link", "연결", 5, List.of(),
            List.of(new LoginScreenDigest.Element(2, "button", "", "", "me@example.com 계정으로 로그인")), List.of())));
        LoginEntry entry = entry(true);
        entry.current = JudgeDoubles.sent("example.com", "login.example.com", "me@example.com", null, Instant.EPOCH);

        LoginCardState card = judging(elements, "{\"login\": true, \"stage\": \"human\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}]}").card(entry, "T1",
            form(), true);

        assertThat(card.choices()).singleElement().satisfies(choice -> assertThat(choice.label()).isEqualTo("[입력한 값] 계정으로 로그인"));
    }


    @Test
    @DisplayName("제공자 화면의 유지 질문은 로그인 끝이 아니고, 스스로 누를 단추가 없으면 사람이 할 일의 카드다")
    void providerKeepAskIsNotTheEnd() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(keepScreen()));

        LoginCardState card = judging(elements, "{\"login\": true, \"stage\": \"keep_ask\", \"service\": \"provider\", \"keep\": null}").card(entry(true), "T1",
            form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.HUMAN);
    }


    @Test
    @DisplayName("제출 뒤 판단이 끝이라고 보면 끝 확인 없이 끝이고, 아무것도 넣지 않은 화면의 끝은 비서가 잘못 알린 로그인 화면 아님이다")
    void doneIsDecidedByJudgmentOnly() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));
        LoginCards cards = mock(LoginCards.class);
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.of("{\"login\": true, \"stage\": \"done\"}")), cards,
            JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));

        LoginEntry done = entry(true);
        assertThat(judging.card(done, "T1", form(), true).step()).isEqualTo(LoginStep.DONE);
        assertThat(done.step).isEqualTo(LoginStep.DONE);

        assertThat(judging.card(entry(false), "T1", form(), true).step()).isEqualTo(LoginStep.NOT_LOGIN);
    }


    @Test
    @DisplayName("저장값을 넣은 흐름도 판단을 멈추지 않고 넣은 저장 아이디를 판단 입력에서 가린다")
    void savedFlowIsJudgedAndMasked() {
        LoginScreenDigest screen = new LoginScreenDigest("https://login.example.com/pw", "비밀번호", 5,
            List.of(new LoginScreenDigest.Text(0, "fos-test-saved 계정의 비밀번호")), List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")),
            List.of());
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));
        List<String> inputs = new ArrayList<>();
        LoginCards cards = mock(LoginCards.class);
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            inputs.add(run.input());
            return Optional.of("{\"login\": true, \"stage\": \"approval\"}");
        }), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = entry(true);
        entry.savedUsername = "fos-test-saved".getBytes(StandardCharsets.UTF_8);

        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.HUMAN);
        assertThat(inputs).singleElement().satisfies(input -> assertThat(input).doesNotContain("fos-test-saved").contains(LoginScreenDigest.MASK));
    }


    @Test
    @DisplayName("한 번 쓰는 값을 넣은 요청이 끝난 뒤 끝난 판단이 사이트 거부여도, 그 값이 든 사이트 문구는 카드에 나가지 않는다")
    void lateRejectedJudgmentHidesOneTimeValue() {
        LoginScreenDigest screen = new LoginScreenDigest("https://login.example.com/q", "확인", 5,
            List.of(new LoginScreenDigest.Text(0, "입력한 인증번호 482913 은 사용할 수 없어요")), List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호")),
            List.of());
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));
        List<Runnable> later = new ArrayList<>();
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
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.of("{\"login\": true, \"stage\": \"rejected\", \"error\": 0}")),
            mock(LoginCards.class), deferred, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = entry(true);
        entry.oneTime = List.of("482913".getBytes(StandardCharsets.UTF_8));

        judging.card(entry, "T1", form(), true);
        // 제출 요청이 끝나 한 번 쓰는 값을 놓은 뒤에 판단이 끝난다
        entry.oneTime = List.of();
        later.forEach(Runnable::run);
        LoginCardState card = judging.card(entry, "T1", form(), false);

        assertThat(later).as("판단이 뒤에서 돌았다").isNotEmpty();
        assertThat(card.step()).isEqualTo(LoginStep.REJECTED);
        assertThat(card.siteMessage()).isNull();
    }


    @Test
    @DisplayName("이번 요청에서 넣은 한 번 쓰는 값은 화면이 다시 보여도 판단 입력에서 가린다")
    void masksOneTimeValues() {
        LoginScreenDigest screen = new LoginScreenDigest("https://login.example.com/q", "확인", 5,
            List.of(new LoginScreenDigest.Text(0, "입력한 답 seoul-elementary 가 맞지 않아요")), List.of(new LoginScreenDigest.Element(1, "input", "text", "", "답")),
            List.of());
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));
        List<String> inputs = new ArrayList<>();
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            inputs.add(run.input());
            return Optional.of("{\"login\": true, \"stage\": \"question\", \"question\": 0, \"answer\": 1}");
        }), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = entry(true);
        entry.oneTime = List.of("seoul-elementary".getBytes(StandardCharsets.UTF_8));

        judging.card(entry, "T1", form(), true);

        assertThat(inputs).singleElement().asString().doesNotContain("seoul-elementary").contains(LoginScreenDigest.MASK);
    }


    @Test
    @DisplayName("로그인 칸과 함께인 그림 글자는 칸에 그림 글자를 더하고 그림과 다른 그림 단추를 보이며, 그림을 자르지 못하면 큰 화면 단추 카드다")
    void credentialsWithCaptcha() {
        LoginScreenDigest screen = new LoginScreenDigest("https://login.example.com/login", "로그인", 5, List.of(),
            List.of(new LoginScreenDigest.Element(4, "input", "text", "", "아이디"), new LoginScreenDigest.Element(5, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(2, "input", "text", "", "글자"), new LoginScreenDigest.Element(3, "button", "", "", "다른 그림"),
                new LoginScreenDigest.Element(100_000, "img", "", "", "captcha.png")),
            List.of());
        String answer = "{\"login\": true, \"stage\": \"credentials\", \"username\": 4, \"passwordField\": 5, "
            + "\"captcha\": {\"image\": 100000, \"field\": 2, \"refresh\": 3}}";
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));
        when(elements.capture(any(), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));

        LoginCardState card = judging(elements, answer).card(entry(false), "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(card.fields()).containsExactly("username", "password", "captcha");
        assertThat(card.captcha().image()).isEqualTo("data:image/png;base64,AAAA");
        assertThat(card.captcha().refresh()).isNotNull();

        when(elements.capture(any(), anyString(), anyDouble(), any())).thenReturn(Optional.empty());
        assertThat(judging(elements, answer).card(entry(false), "T1", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("요청 단추가 둘 이상이면 누르지 않고 카드에 단추를 보여 사람이 고르게 한다")
    void showsSeveralCodeRequests() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(codeScreen(true)));
        LoginJudging judging = judging(elements, "{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [2, 3]}");
        LoginEntry entry = entry(true);

        LoginCardState card = judging.card(entry, "T1", form(), true);

        verify(elements, never()).attempt(any(), any(), any(), any());
        assertThat(card.codeRequests()).extracting(LoginCardState.CodeRequest::label).containsExactly("문자로 받기", "메일로 받기");
        assertThat(card.codeRequests()).noneMatch(LoginCardState.CodeRequest::resend);
        assertThat(entry.actions).hasSize(2);
    }


    @Test
    @DisplayName("보안 질문은 질문 글과 답 칸의 카드이고, 질문 글이 없으면 큰 화면 단추 카드다")
    void questionCard() {
        LoginScreenDigest screen = new LoginScreenDigest("https://login.example.com/q", "확인", 5,
            List.of(new LoginScreenDigest.Text(0, "처음 다닌 학교는?")), List.of(new LoginScreenDigest.Element(1, "input", "text", "", "답")), List.of());
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));

        LoginCardState card = judging(elements, "{\"login\": true, \"stage\": \"question\", \"question\": 0, \"answer\": 1}").card(entry(true), "T1",
            form(), true);
        LoginCardState missing = judging(elements, "{\"login\": true, \"stage\": \"question\", \"answer\": 1}").card(entry(true), "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.QUESTION);
        assertThat(card.fields()).containsExactly("answer");
        assertThat(card.question()).isEqualTo("처음 다닌 학교는?");
        assertThat(missing.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(missing.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    /** 그림 글자 화면이다. 그림 1번, 글자 칸 2번, "다른 그림" 단추 3번이 있다. */
    private static LoginScreenDigest captchaScreen() {
        return new LoginScreenDigest("https://login.example.com/captcha", "확인", 5, List.of(new LoginScreenDigest.Text(0, "그림의 글자를 넣으세요")),
            List.of(new LoginScreenDigest.Element(1, "img", "", "", "captcha.png"), new LoginScreenDigest.Element(2, "input", "text", "", "글자"),
                new LoginScreenDigest.Element(3, "button", "", "", "다른 그림")),
            List.of());
    }


    @Test
    @DisplayName("그림 글자는 서버가 자른 그림과 글자 칸, 다른 그림 단추의 카드이고, 판단 입력에는 그림이 없다")
    void captchaCard() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(captchaScreen()));
        when(elements.capture(eq(browser(7L)), eq("T1"), eq(5.0), argThat(element -> element.n() == 1))).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        List<String> inputs = new ArrayList<>();
        LoginCards cards = mock(LoginCards.class);
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            inputs.add(run.input());
            return Optional.of("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 1, \"field\": 2, \"refresh\": 3}}");
        }), cards, JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = entry(true);

        LoginCardState card = judging.card(entry, "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.CAPTCHA);
        assertThat(card.fields()).containsExactly("captcha");
        assertThat(card.captcha().image()).isEqualTo("data:image/png;base64,AAAA");
        assertThat(entry.actions).containsKey(card.captcha().refresh());
        assertThat(inputs).singleElement().asString().doesNotContain("base64");
    }


    @Test
    @DisplayName("그림에 대한 질문형 보안문자는 판단이 옮긴 물음 한 줄을 카드의 사이트 문구로 보인다")
    void captchaCardCarriesAskedLine() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(captchaScreen()));
        when(elements.capture(eq(browser(7L)), eq("T1"), eq(5.0), argThat(element -> element.n() == 1))).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        String answer = "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 1, \"field\": 2, \"refresh\": null},"
            + " \"message\": \"영수증에서 가장 비싼 물건의 개당 가격을 넣어 주세요\"}";

        LoginCardState card = judging(elements, answer).card(entry(true), "T1", form(), true);

        assertThat(card.step()).isEqualTo(LoginStep.CAPTCHA);
        assertThat(card.siteMessage()).isEqualTo("영수증에서 가장 비싼 물건의 개당 가격을 넣어 주세요");
        assertThat(card.captcha().image()).isEqualTo("data:image/png;base64,AAAA");
    }


    @Test
    @DisplayName("제출 뒤 보안 질문 글이나 그림 확인의 물음이 넣은 아이디를 되풀이하면 카드에 내지 않고, 긴 보안 질문 글은 200자에서 자른다")
    void screenQuestionDropsHeldValueAndIsCut() {
        String echoed = "fos-held-user 님, 처음 다닌 학교는?";
        LoginScreenDigest screen = new LoginScreenDigest("https://login.example.com/check", "보안 확인", 5,
            List.of(new LoginScreenDigest.Text(0, echoed), new LoginScreenDigest.Text(1, "질".repeat(300))),
            List.of(new LoginScreenDigest.Element(1, "img", "", "", "captcha.png"), new LoginScreenDigest.Element(2, "input", "text", "", "정답")), List.of());
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen));
        when(elements.capture(any(), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));

        LoginCardState echoedQuestion = judging(elements, "{\"login\": true, \"stage\": \"question\", \"question\": 0, \"answer\": 2}")
            .card(heldEntry(), "T1", form(), true);
        LoginCardState longQuestion = judging(elements, "{\"login\": true, \"stage\": \"question\", \"question\": 1, \"answer\": 2}")
            .card(heldEntry(), "T1", form(), true);
        LoginCardState echoedCaptcha = judging(elements, "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 1, \"field\": 2},"
            + " \"message\": \"fos-held-user 님, 그림의 글자를 넣어 주세요\"}").card(heldEntry(), "T1", form(), true);

        assertThat(echoedQuestion.step()).as("질문 글을 낼 수 없는 보안 질문은 카드로 할 수 없다").isEqualTo(LoginStep.UNKNOWN);
        assertThat(echoedQuestion.question()).isNull();
        assertThat(longQuestion.step()).isEqualTo(LoginStep.QUESTION);
        assertThat(longQuestion.question()).hasSize(LoginScreenDigest.MAX_SCREEN_QUESTION);
        assertThat(echoedCaptcha.step()).isEqualTo(LoginStep.CAPTCHA);
        assertThat(echoedCaptcha.siteMessage()).as("넣은 아이디가 든 물음은 카드에 내지 않는다").isNull();
    }


    /** 제출한 뒤 아이디를 쥔 진행 기록이다. */
    private static LoginEntry heldEntry() {
        LoginEntry entry = entry(true);
        entry.hold(new LoginValues(Map.of("username", "fos-held-user".getBytes(StandardCharsets.UTF_8))), entry.site, Instant.EPOCH);
        return entry;
    }


    @Test
    @DisplayName("그림을 자르지 못하거나(화면 절반 이상) 멈춘 탭의 그림이면 그림 글자 카드 대신 큰 화면 단추 카드다")
    void captchaWithoutPictureIsUnknown() {
        String answer = "{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 1, \"field\": 2}}";
        LoginScreens big = JudgeDoubles.screens();
        when(big.digest(browser(7L), "T1")).thenReturn(Optional.of(captchaScreen()));
        when(big.capture(any(), anyString(), anyDouble(), any())).thenReturn(Optional.empty());
        assertThat(judging(big, answer).card(entry(true), "T1", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);

        LoginScreens stuck = JudgeDoubles.screens();
        when(stuck.digest(browser(7L), "STUCK")).thenReturn(Optional.of(captchaScreen()));
        when(stuck.capture(any(), anyString(), anyDouble(), any())).thenReturn(Optional.of("data:image/png;base64,AAAA"));
        LoginEntry noTab = new LoginEntry(browser(7L), Instant.parse("2026-12-06T00:00:00Z"));
        noTab.judgeOrigin = 11L;
        assertThat(judging(stuck, answer).card(noTab, "STUCK", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);
        verify(stuck, never()).capture(any(), anyString(), anyDouble(), any());
    }


    private static LoginScreenDigest screen(int n) {
        return new LoginScreenDigest("https://login.example.com/step" + "abcdefghijklmnopqrstuvwxyz".charAt(n), "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());
    }


    @Test
    @DisplayName("방금 선택한 계정이 같은 문서에 남아 있으면 계정 카드를 다시 열지 않고 다음 화면을 기다린다")
    void staleAccountCard() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(accountScreen()));
        LoginEntry entry = entry(true);
        entry.humanPressed = new LoginEntry.Pressed("T1", 9, 1, "홍길동", System.nanoTime());
        LoginCardState card = judging(elements, "{\"login\": true, \"stage\": \"account\", \"accounts\": [1, 2]}")
            .card(entry, "T1", form(), true);
        assertThat(card.step()).isEqualTo(LoginStep.JUDGING);
    }


    @Test
    @DisplayName("같은 계정 화면이 15초 넘게 남거나 문서가 바뀌면 계정 카드를 다시 연다")
    void offersAccountAfterTimeoutOrNavigation() {
        long now = System.nanoTime();
        for (LoginEntry.Pressed pressed : List.of(new LoginEntry.Pressed("T1", 9, 1, "홍길동", now - Duration.ofSeconds(16).toNanos()),
            new LoginEntry.Pressed("T1", 8, 1, "홍길동", now))) {
            LoginEntry entry = entry(true);
            entry.humanPressed = pressed;
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(accountScreen()));
            LoginCardState card = judging(elements, "{\"login\":true,\"stage\":\"account\",\"accounts\":[1,2]}").card(entry, "T1", form(), true);
            assertThat(card.step()).isEqualTo(LoginStep.ACCOUNT);
            assertThat(entry.humanPressed).isNull();
        }
    }


    @Test
    @DisplayName("판단이 원래 사이트라고 해도 계정 제공자 주소에 있으면 입력 탭과 저장 줄을 옮기지 않는다")
    void providerHostCannotBeSiteReturn() {
        LoginEntry entry = providerEntry();
        LoginScreenDigest digest = new LoginScreenDigest("https://accounts.idp-example.com/login", "로그인", 8, List.of(), List.of(), List.of());
        JudgeSlot.Result result = new JudgeSlot.Result(LoginJudgmentReader.read("{\"login\":true,\"stage\":\"human\",\"service\":\"site\"}", digest)
            .orElseThrow(), digest, Instant.EPOCH);
        assertThat(ProviderSteps.seen(entry, "ACC1", result)).isFalse();
        assertThat(entry.provider.returned).isNull();
        assertThat(entry.working()).isSameAs(entry.provider.account);
        assertThat(entry.workingSite()).isEqualTo("idp-example.com");
    }


    /** 계정 고르기 화면이다. 항목 1, 2 와 동의 안내 글 5, 허용 단추 3 이 있다. */
    private static LoginScreenDigest accountScreen() {
        return new LoginScreenDigest("https://accounts.example.com/choose", "계정 선택", 9,
            List.of(new LoginScreenDigest.Text(0, "홍길동", 1), new LoginScreenDigest.Text(1, "a@example.com", 1), new LoginScreenDigest.Text(2, "김철수", 2),
                new LoginScreenDigest.Text(5, "이름과 이메일을 공유합니다")),
            List.of(new LoginScreenDigest.Element(1, "div", "", "link", "홍길동"), new LoginScreenDigest.Element(2, "div", "", "link", "김철수"),
                new LoginScreenDigest.Element(3, "button", "", "", "계속")),
            List.of());
    }


    @Test
    @DisplayName("동의 안내가 함께 있는 계정 고르기는 항목 목록과 안내 글을 보이고 허용 단추는 항목에서 빼며, 서버는 아무것도 누르지 않는다")
    void accountCardWithConsentNotice() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(accountScreen()));
        LoginJudging judging = judging(elements, "{\"login\": true, \"stage\": \"account\", \"accounts\": [1, 2, 3], "
            + "\"consent\": {\"items\": [5], \"allow\": 3}}");
        LoginEntry entry = entry(true);

        LoginCardState card = judging.card(entry, "T1", new LoginCardState("example.com", "example.com", LoginStep.HUMAN, List.of(), null, "T1"), true);

        assertThat(card.step()).isEqualTo(LoginStep.ACCOUNT);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        assertThat(card.accounts()).extracting(LoginCardState.Account::texts).containsExactly(List.of("홍길동", "a@example.com"), List.of("김철수"));
        assertThat(card.consent().items()).containsExactly("이름과 이메일을 공유합니다");
        assertThat(card.consent().allow()).isNull();
        verify(elements, never()).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("멈춘 탭에서 본 동의와 계정 고르기 화면은 누를 곳이 없어 큰 화면 단추의 UNKNOWN 카드다")
    void consentOnStuckTabIsUnknown() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "STUCK")).thenReturn(Optional.of(accountScreen()));
        LoginEntry entry = entry(false);
        LoginCardState form = new LoginCardState("example.com", "example.com", LoginStep.HUMAN, List.of(), null, "STUCK");

        LoginCardState account = judging(elements, "{\"login\": true, \"stage\": \"account\", \"accounts\": [1, 2]}").card(entry, "STUCK", form, true);
        LoginCardState consent = judging(elements, "{\"login\": true, \"stage\": \"consent\", \"consent\": {\"items\": [5], \"allow\": 3}}")
            .card(entry(false), "STUCK", form, true);

        assertThat(account.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(consent.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(consent.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("동의 화면에 누를 수 있는 허용 단추가 없으면 카드로 할 수 없는 화면이다")
    void consentWithoutAllowIsUnknown() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(accountScreen()));

        LoginCardState card = judging(elements, "{\"login\": true, \"stage\": \"consent\", \"consent\": {\"items\": [5]}}")
            .card(entry(true), "T1", new LoginCardState("example.com", "example.com", LoginStep.HUMAN, List.of(), null, "T1"), true);

        assertThat(card.step()).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("전에 고른 계정의 번호를 판단에 알리고, 판단이 그 계정을 스스로 누를 단추로 고르면 목록 대신 바뀐 화면을 기다리는 JUDGING 카드다")
    void rememberedAccountIsAutoPressed() {
        LoginScreens elements = JudgeDoubles.screens();
        LoginScreenDigest digest = new LoginScreenDigest("https://accounts.idp-example.com/choose", "계정 선택", 9,
            List.of(new LoginScreenDigest.Text(0, "홍길동", 1), new LoginScreenDigest.Text(1, "a@example.com", 1), new LoginScreenDigest.Text(2, "김철수", 2)),
            List.of(new LoginScreenDigest.Element(1, "div", "", "link", "홍길동"), new LoginScreenDigest.Element(2, "div", "", "link", "김철수")), List.of());
        when(elements.digest(browser(7L), "ACC1")).thenReturn(Optional.of(digest));
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        List<String> inputs = new ArrayList<>();
        LoginJudging judging = rememberingJudging(elements, inputs, "{\"login\": true, \"stage\": \"account\", \"service\": \"provider\", "
            + "\"accounts\": [1, 2], \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}");
        LoginEntry entry = providerEntry();
        ProviderStage stage = entry.provider;
        // 앞서 사람에게 보인 계정 목록의 번호다. 서버가 고른 뒤에는 남지 않는다
        entry.actions.put("old", new LoginEntry.Pick(new LoginScreenDigest.Element(1, "div", "", "link", "홍길동"), new LoginScreenDigest.Doc(null, 8), false));

        LoginCardState card = judging.card(entry, "ACC1", new LoginCardState("shop-example.com", "shop", LoginStep.HUMAN, List.of(), null, "ACC1"), true);

        assertThat(card.step()).isEqualTo(LoginStep.JUDGING);
        assertThat(inputs).singleElement().satisfies(input -> assertThat(input).contains("\"rememberedAccount\":2"));
        verify(elements).attempt(eq(browser(7L)), eq(stage.account), any(), eq(new LoginScreenDigest.Element(2, "div", "", "link", "김철수")));
        assertThat(entry.shown).isNull();
        assertThat(entry.presses).as("서버가 누른 뒤의 화면은 오른 누르기 차례의 키로 새로 판단한다").isEqualTo(1);
        assertThat(stage.chosenAccount).isEqualTo(rememberedAccount());
        assertThat(entry.actions).isEmpty();
    }


    @Test
    @DisplayName("판단이 실패한 화면은 바뀌지 않아도 다음 읽기에서 다시 판단해 비밀번호 칸을 보이고, 세 번 모두 실패하면 큰 화면 열기로 둔다")
    void failedScreenIsJudgedAgain() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));
        List<String> answers = new ArrayList<>(List.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 9}",
            "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}"));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.of(answers.removeFirst())), mock(LoginCards.class), JudgeDoubles.NOW,
            JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = entry(true);

        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);
        LoginCardState again = judging.card(entry, "T1", form(), true);

        assertThat(again.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(again.fields()).containsExactly("password");

        int[] calls = {0};
        LoginJudging broken = new LoginJudging(elements, new LoginJudge(run -> {
            calls[0]++;
            return Optional.empty();
        }), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry failing = entry(true);
        for (int i = 0; i < JudgeSlot.MAX_FAILURES + 2; i++) {
            assertThat(broken.card(failing, "T1", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);
        }
        assertThat(calls[0]).isEqualTo(JudgeSlot.MAX_FAILURES);
    }


    @Test
    @DisplayName("요청 안에서 바로 판단하는 길도 첫 답이 거절되면 다음 부름에서 둘째 답을 받고, 세 번 실패하면 더 부르지 않고 실패를 돌려준다")
    void nowJudgesFailedScreenAgain() {
        int[] calls = {0};
        List<String> answers = new ArrayList<>(List.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 9}",
            "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}"));
        LoginJudging judging = judgingNow(run -> {
            calls[0]++;
            return Optional.of(answers.removeFirst());
        });
        LoginEntry entry = entry(true);

        assertThat(judging.now(entry, SCREEN).orElseThrow().judgment()).as("첫 답은 비밀번호 칸이 틀렸다").isNull();
        assertThat(judging.now(entry, SCREEN).orElseThrow().judgment().password()).isEqualTo(1);
        assertThat(judging.now(entry, SCREEN).orElseThrow().judgment().password()).as("받은 판단은 다시 부르지 않는다").isEqualTo(1);
        assertThat(calls[0]).isEqualTo(2);

        calls[0] = 0;
        LoginJudging broken = judgingNow(run -> {
            calls[0]++;
            return Optional.empty();
        });
        LoginEntry failing = entry(true);
        for (int i = 0; i < JudgeSlot.MAX_FAILURES + 2; i++) {
            assertThat(broken.now(failing, SCREEN).orElseThrow().judgment()).isNull();
        }
        assertThat(calls[0]).isEqualTo(JudgeSlot.MAX_FAILURES);
    }


    private static LoginJudging judgingNow(LoginJudgeRuns runs) {
        return new LoginJudging(JudgeDoubles.screens(), new LoginJudge(runs), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(),
            mock(BrowserLoginDriver.class), Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
    }


    @Test
    @DisplayName("실패한 화면을 뒤에서 다시 판단하는 동안에는 같은 문서의 지나간 계정 고르기 카드 대신 화면을 읽는 중으로 보인다")
    void retryDoesNotShowPassedCard() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));
        List<Runnable> waiting = new ArrayList<>();
        BackgroundTasks later = new BackgroundTasks() {
            @Override
            public Thread start(String name, Runnable task) {
                waiting.add(task);
                return Thread.currentThread();
            }


            @Override
            public Thread unstarted(String name, Runnable task) {
                return Thread.ofVirtual().unstarted(task);
            }
        };
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.empty()), mock(LoginCards.class), later,
            JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), Clock.systemUTC());
        LoginEntry entry = entry(true);
        LoginScreenDigest passed = new LoginScreenDigest("https://login.example.com/choose", "계정 선택", SCREEN.timeOrigin(), List.of(),
            List.of(new LoginScreenDigest.Element(1, "button", "", "", "a@example.com")), List.of());
        entry.shown = new JudgeSlot.Result(
            LoginJudgmentReader.read("{\"login\": true, \"stage\": \"account\", \"accounts\": [1]}", passed).orElseThrow(), passed, Instant.now());
        entry.shownTab = "T1";
        String print = LoginJudging.printOf(entry, SCREEN);
        entry.judges.begin(print, Instant.now(), false);

        assertThat(judging.card(entry, "T1", form(), false).step()).as("처음 판단하는 동안은 앞 카드를 둔다").isEqualTo(LoginStep.ACCOUNT);
        entry.judges.end(print, new JudgeSlot.Result(null, SCREEN, Instant.now()));

        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.JUDGING);
        assertThat(waiting).as("다시 판단을 뒤에서 시작했다").hasSize(1);
        assertThat(judging.card(entry, "T1", form(), false).step()).isEqualTo(LoginStep.JUDGING);
    }


    @Test
    @DisplayName("같은 화면이 15초 넘게 넘어가는 중이면 큰 화면 열기를 유지하고 판단을 더 부르지 않으며, 화면이 바뀌거나 사람이 마쳤다고 하면 새로 본다")
    void movingTimeoutStaysUntilScreenChanges() {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));
        int[] calls = {0};
        String[] answer = {"{\"login\": false, \"moving\": true}"};
        TestClock clock = new TestClock();
        clock.set(Instant.parse("2026-12-06T00:00:00Z"));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> {
            calls[0]++;
            return Optional.of(answer[0]);
        }), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), clock);
        LoginEntry entry = entry(true);

        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.JUDGING);
        clock.advance(LoginJudging.MOVING_LIMIT.plusSeconds(1));
        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);
        int atLimit = calls[0];
        for (int i = 0; i < 3; i++) {
            clock.advance(LoginJudging.MOVING_LIMIT);
            LoginCardState still = judging.card(entry, "T1", form(), true);
            assertThat(still.step()).as("다음 읽기에도 큰 화면 열기다").isEqualTo(LoginStep.UNKNOWN);
            assertThat(still.screen()).isEqualTo(LoginCardState.PRIMARY);
        }
        assertThat(calls[0]).as("같은 화면의 판단을 더 부르지 않는다").isEqualTo(atLimit);

        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(screen(2)));
        assertThat(judging.card(entry, "T1", form(), true).step()).as("바뀐 화면은 처음부터 기다린다").isEqualTo(LoginStep.JUDGING);
        clock.advance(LoginJudging.MOVING_LIMIT.plusSeconds(1));
        assertThat(judging.card(entry, "T1", form(), true).step()).isEqualTo(LoginStep.UNKNOWN);

        answer[0] = "{\"login\": false, \"done\": true}";
        judging.forgetUnfinished(entry, "T1");
        assertThat(judging.statusOn(entry, "T1")).as("사람이 마쳤다고 하면 같은 화면도 다시 판단한다").contains(JudgeStatus.DONE);
    }


    /** 다시 판단을 부를 수 있는 진행 기록이다. */
    private static LoginEntry againEntry() {
        LoginEntry entry = new LoginEntry(browser(7L), Instant.parse("2026-12-06T00:00:00Z"));
        entry.judgeOrigin = 11L;
        entry.site = "example.com";
        return entry;
    }


    @Test
    @DisplayName("막힌 까닭으로 다시 판단하는 것도 진행 기록의 판단 상한에 세어, 상한에 닿았으면 판단을 부르지 않고 빈 값이다")
    void againCountsTowardLimit() {
        int[] calls = {0};
        LoginJudging judging = new LoginJudging(JudgeDoubles.screens(), new LoginJudge(run -> {
            calls[0]++;
            return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}");
        }), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = againEntry();
        for (int i = 0; i < JudgeSlot.MAX_CALLS - 1; i++) {
            entry.judges.begin("used-" + i, Instant.parse("2026-12-06T00:00:00Z"), false);
            entry.judges.end("used-" + i, new JudgeSlot.Result(null, screen(0), Instant.parse("2026-12-06T00:00:00Z")));
        }

        assertThat(judging.again(entry, screen(1), Map.of("reason", "focus_failed_tag"), List.of())).isPresent();
        assertThat(judging.again(entry, screen(2), Map.of("reason", "focus_failed_tag"), List.of())).as("상한에 닿았다").isEmpty();
        assertThat(calls[0]).isEqualTo(1);
    }


    @Test
    @DisplayName("다시 판단은 뒤에서 도는 다른 판단과 겹쳐 돌지 않고, 그 판단이 끝난 뒤에 부른다")
    void againWaitsForRunningJudgment() throws Exception {
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        LoginJudging judging = new LoginJudging(JudgeDoubles.screens(), new LoginJudge(run -> {
            order.add("again");
            return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}");
        }), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        LoginEntry entry = againEntry();
        assertThat(entry.judges.begin("background", Instant.parse("2026-12-06T00:00:00Z"), false)).isEqualTo(JudgeSlot.Start.STARTED);
        Thread background = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            order.add("background-end");
            entry.judges.end("background", new JudgeSlot.Result(null, screen(0), Instant.parse("2026-12-06T00:00:00Z")));
        });
        background.start();

        Optional<JudgeSlot.Result> result = judging.again(entry, screen(1), Map.of("reason", "focus_failed_tag"), List.of());
        background.join();

        assertThat(result).isPresent();
        assertThat(order).containsExactly("background-end", "again");
    }


    @Test
    @DisplayName("다시 판단의 화면 요약은 진행 기록이 아직 쥐지 않은 이번 누르기의 아이디도 가려, 사이트가 넣은 아이디를 칸 밖 글로 다시 보여도 모델로 보내지 않는다")
    void againMasksTypedValues() {
        List<String> inputs = new ArrayList<>();
        LoginJudging judging = new LoginJudging(JudgeDoubles.screens(), new LoginJudge(run -> {
            inputs.add(run.input());
            return Optional.of("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}");
        }), mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
        // 아이디를 넣자 사이트가 그 아이디로 만든 이메일 추천 글을 칸 밖에 보인 화면이다
        LoginScreenDigest suggested = new LoginScreenDigest("https://login.example.com/login", "로그인", 1,
            List.of(new LoginScreenDigest.Text(0, "fos-test-typed-user@example.com")), List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")),
            List.of());

        judging.again(againEntry(), suggested, Map.of("reason", "focus_failed_tag"), List.of("fos-test-typed-user"));

        assertThat(inputs).hasSize(1);
        assertThat(inputs.getFirst()).doesNotContain("fos-test-typed-user").contains("blockedBefore");
    }


    /** 1초마다 글과 끼워진 화면 문서가 바뀌는 광고가 있는 로그인 화면을 카드로 읽는다. 판단은 뒤에서 돌아 읽기 사이에 끝난다. */
    private static final class AdScreen {
        private static final List<LoginScreenDigest.Element> FORM = List.of(new LoginScreenDigest.Element(1, "input", "email", "", "아이디"),
            new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"), new LoginScreenDigest.Element(3, "button", "submit", "", "로그인"));
        private final TestClock clock = new TestClock();
        private final LoginScreens elements = JudgeDoubles.screens();
        private final List<Runnable> waiting = new ArrayList<>();
        private final LoginEntry entry = entry(false);
        private final LoginJudging judging;
        /** 읽을 때마다 바뀌는 광고의 차례다. 음수면 광고가 멈춘 화면이다. */
        private int ad;
        private double origin = 1;
        private int calls;
        private List<LoginScreenDigest.Element> form = FORM;
        /** 최상위 문서의 광고 링크 수가 이만큼 읽을 때마다 바뀌어 뒤 단추의 번호가 밀린다. 0 이면 밀리지 않는다. */
        private int shiftEvery;
        private Optional<String> answer = Optional.of("{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}");


        AdScreen() {
            clock.set(Instant.parse("2026-12-23T00:00:00Z"));
            LoginCards cards = mock(LoginCards.class);
            when(cards.offer(any(), anyString(), any(), anyString(), anyList(), anyBoolean())).thenAnswer(call -> call.getArgument(2));
            when(elements.digest(browser(7L), "T1")).thenAnswer(call -> Optional.of(digest()));
            BackgroundTasks later = new BackgroundTasks() {
                @Override
                public Thread start(String name, Runnable task) {
                    waiting.add(task);
                    return Thread.currentThread();
                }


                @Override
                public Thread unstarted(String name, Runnable task) {
                    return Thread.ofVirtual().unstarted(task);
                }
            };
            judging = new LoginJudging(elements, new LoginJudge(run -> {
                calls++;
                // 판단은 그때 화면의 요청 단추 번호를 고른다
                Matcher button = Pattern.compile("\"n\":(\\d+),\"tag\":\"button\"").matcher(run.input());
                return button.find() ? answer.map(text -> text.replace("BUTTON", button.group(1))) : answer;
            }), cards, later, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), clock);
            entry.site = "example.com";
        }


        private LoginScreenDigest digest() {
            int turn = ad < 0 ? 0 : ad++;
            int shown = shiftEvery == 0 ? turn : turn / shiftEvery;
            return new LoginScreenDigest("https://login.example.com/login", "로그인", origin,
                List.of(new LoginScreenDigest.Text(0, "광고 " + "가".repeat(shown + 1))), shiftEvery == 0 ? form : codeForm(1 + shown % 3), List.of(),
                List.of(new LoginScreenDigest.Inner(1, "ad", "https://ad.example.com/", 10 + shown)));
        }


        /** 인증번호 칸과 요청 단추 사이에 광고 링크가 {@code links} 개 있는 화면이다. */
        private static List<LoginScreenDigest.Element> codeForm(int links) {
            List<LoginScreenDigest.Element> found = new ArrayList<>();
            found.add(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호", "one-time-code", "otp", "", -1, "", false));
            for (int n = 2; n < 2 + links; n++) {
                found.add(new LoginScreenDigest.Element(n, "a", "", "", "광고"));
            }
            found.add(new LoginScreenDigest.Element(2 + links, "button", "submit", "", "인증번호 받기"));
            return found;
        }


        /** 광고가 멈춘 동안 요청 단추가 있는 인증번호 카드를 연다. */
        private void openCodeCard() {
            ad = -1;
            form = codeForm(0);
            answer = Optional.of("{\"login\": true, \"stage\": \"code\", \"code\": 1, \"codeRequests\": [BUTTON]}");
            assertThat(read(5, 1)).endsWith(LoginStep.CODE);
            assertThat(calls).isEqualTo(1);
            ad = 0;
        }


        /** 판단 호출을 {@code left} 번만 남긴다. */
        private void leaveCalls(int left) {
            for (int i = 0; entry.judges.begin("쓴 호출 " + i, clock.instant(), false) == JudgeSlot.Start.STARTED; i++) {
                entry.judges.end("쓴 호출 " + i, new JudgeSlot.Result(null, digest(), clock.instant()));
            }
            assertThat(entry.judges.limited()).isTrue();
            for (int i = 0; i < left; i++) {
                String returned = "되돌린 호출 " + i;
                entry.judges.end(returned, new JudgeSlot.Result(null, digest(), clock.instant()));
                entry.judges.again(returned);
            }
        }


        /** 1초 간격으로 카드를 읽는다. 판단은 {@code judgeSeconds} 번 읽는 동안 돈다. 읽을 때마다 보인 단계를 돌려준다. */
        private List<LoginStep> read(int seconds, int judgeSeconds) {
            List<LoginStep> seen = new ArrayList<>();
            int running = 0;
            for (int i = 0; i < seconds; i++) {
                seen.add(judging.card(entry, "T1", form(), false).step());
                clock.advance(Duration.ofSeconds(1));
                if (!waiting.isEmpty() && ++running >= judgeSeconds) {
                    waiting.removeFirst().run();
                    running = 0;
                }
            }
            return seen;
        }


        /** 판단이 시작될 때까지 읽는다. 판단은 아직 끝나지 않았다. */
        private void readUntilJudging() {
            for (int i = 0; i < 10 && waiting.isEmpty(); i++) {
                read(1, 9);
            }
            assertThat(waiting).as("바뀌는 화면도 판단을 시작한다").hasSize(1);
        }
    }


    @Test
    @DisplayName("로그인 화면의 광고가 1초마다 바뀌어도 처음 카드가 10초 안에 아이디와 비밀번호 칸을 보인다")
    void churningLoginScreenOpensCard() {
        AdScreen screen = new AdScreen();

        List<LoginStep> seen = screen.read(10, 4);

        assertThat(seen).startsWith(LoginStep.JUDGING).endsWith(LoginStep.CREDENTIALS);
    }


    @Test
    @DisplayName("광고가 계속 바뀌는 로그인 화면에서 카드를 3분 열어 두어도 판단은 한 번이고 칸이 사라지지 않는다")
    void churningScreenKeepsCardWithoutMoreCalls() {
        AdScreen screen = new AdScreen();
        screen.read(10, 4);

        List<LoginStep> seen = screen.read(180, 4);

        assertThat(seen).containsOnly(LoginStep.CREDENTIALS);
        assertThat(screen.calls).isEqualTo(1);
    }


    @Test
    @DisplayName("광고가 바뀌는 화면을 판단하는 사이 인증번호 칸이 새로 뜨면 늦게 온 로그인 칸 답을 버리고 새 화면을 판단한다")
    void churningAnswerForPassedFormIsDropped() {
        AdScreen screen = new AdScreen();
        screen.readUntilJudging();
        screen.form = List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호", "one-time-code", "otp", "", -1, "", false));
        screen.waiting.removeFirst().run();
        screen.answer = Optional.of("{\"login\": true, \"stage\": \"code\", \"code\": 1}");

        List<LoginStep> seen = screen.read(12, 4);

        assertThat(seen).doesNotContain(LoginStep.CREDENTIALS).endsWith(LoginStep.CODE);
        assertThat(screen.calls).isEqualTo(2);
    }


    @Test
    @DisplayName("광고가 바뀌는 화면을 판단하는 사이 문서가 바뀌면 늦게 온 답을 버리고 새 문서를 판단한다")
    void churningAnswerForPassedDocumentIsDropped() {
        AdScreen screen = new AdScreen();
        screen.readUntilJudging();
        screen.origin = 2;
        screen.waiting.removeFirst().run();

        assertThat(screen.read(1, 4)).containsExactly(LoginStep.JUDGING);
        assertThat(screen.read(12, 4)).endsWith(LoginStep.CREDENTIALS);
        assertThat(screen.calls).isEqualTo(2);
    }


    @Test
    @DisplayName("카드를 보인 뒤 광고가 바뀌는 같은 문서에서 로그인 칸이 인증번호 칸으로 바뀌면 새 화면을 판단해 인증번호 카드로 바꾼다")
    void churningScreenChangesStage() {
        AdScreen screen = new AdScreen();
        screen.read(10, 4);
        screen.form = List.of(new LoginScreenDigest.Element(1, "input", "text", "", "인증번호", "one-time-code", "otp", "", -1, "", false));
        screen.answer = Optional.of("{\"login\": true, \"stage\": \"code\", \"code\": 1}");

        assertThat(screen.read(12, 4)).endsWith(LoginStep.CODE);
        assertThat(screen.calls).isEqualTo(2);
    }


    @Test
    @DisplayName("광고가 바뀌는 화면의 판단이 세 번 실패하면 큰 화면 단추로 두고 판단을 더 부르지 않는다")
    void churningFailuresStop() {
        AdScreen screen = new AdScreen();
        screen.answer = Optional.empty();

        List<LoginStep> seen = screen.read(60, 2);

        assertThat(seen).endsWith(LoginStep.UNKNOWN);
        assertThat(screen.calls).isEqualTo(JudgeSlot.MAX_FAILURES);
    }


    @Test
    @DisplayName("광고가 바뀌는 화면이 15초 넘게 넘어가는 중이면 큰 화면 단추로 두고 판단을 더 부르지 않는다")
    void churningMovingScreenStops() {
        AdScreen screen = new AdScreen();
        screen.answer = Optional.of("{\"login\": false, \"moving\": true}");
        assertThat(screen.read(40, 2)).endsWith(LoginStep.UNKNOWN);
        int calls = screen.calls;

        assertThat(screen.read(60, 2)).containsOnly(LoginStep.UNKNOWN);
        assertThat(screen.calls).isEqualTo(calls);
    }


    @Test
    @DisplayName("움직이지 않는 로그인 화면은 1초 그대로인 것을 보고 바로 판단하고 한 번만 부른다")
    void stillScreenStartsAfterOneSecond() {
        AdScreen screen = new AdScreen();
        screen.ad = -1;

        assertThat(screen.read(3, 1)).containsExactly(LoginStep.JUDGING, LoginStep.JUDGING, LoginStep.CREDENTIALS);
        assertThat(screen.read(30, 1)).containsOnly(LoginStep.CREDENTIALS);
        assertThat(screen.calls).isEqualTo(1);
    }


    @Test
    @DisplayName("인증번호 카드를 연 뒤 광고 링크 수가 1초마다 바뀌어 단추 번호가 밀려도 3분 동안 칸이 남고 판단은 몇 번만 부른다")
    void shiftingButtonsKeepCodeCardWithFewCalls() {
        AdScreen screen = new AdScreen();
        screen.openCodeCard();
        screen.shiftEvery = 1;

        assertThat(screen.read(180, 4)).containsOnly(LoginStep.CODE);
        assertThat(screen.calls).isBetween(2, 8);
    }


    @Test
    @DisplayName("단추 번호가 3초마다 밀려 판단 상한에 닿아도 같은 문서의 인증번호 칸이 그대로면 보이던 카드를 남긴다")
    void limitKeepsShownCodeCard() {
        AdScreen screen = new AdScreen();
        screen.openCodeCard();
        screen.shiftEvery = 3;

        assertThat(screen.read(300, 1)).containsOnly(LoginStep.CODE);
        assertThat(screen.calls).isLessThanOrEqualTo(JudgeSlot.MAX_CALLS);
    }


    @Test
    @DisplayName("판단 상한에 닿은 뒤 문서가 바뀌면 지난 화면의 카드를 남기지 않고 큰 화면 단추로 둔다")
    void limitDropsCardOfPassedDocument() {
        AdScreen screen = new AdScreen();
        screen.openCodeCard();
        screen.leaveCalls(0);
        screen.shiftEvery = 1;
        assertThat(screen.read(5, 1)).as("같은 문서면 남긴다").containsOnly(LoginStep.CODE);

        screen.origin = 2;

        assertThat(screen.read(5, 1)).containsOnly(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("판단 상한에 닿은 뒤 휴대폰 승인 화면이 같은 문서에서 다른 화면으로 바뀌면 승인 카드를 남기지 않고 큰 화면 단추로 둔다")
    void limitDropsCardWithoutInputs() {
        AdScreen screen = new AdScreen();
        screen.ad = -1;
        screen.form = List.of(new LoginScreenDigest.Element(1, "button", "submit", "", "다시 요청"));
        screen.answer = Optional.of("{\"login\": true, \"stage\": \"approval\"}");
        assertThat(screen.read(5, 1)).endsWith(LoginStep.HUMAN);
        screen.leaveCalls(0);

        screen.form = List.of(new LoginScreenDigest.Element(1, "button", "submit", "", "이 기기 등록"));

        assertThat(screen.read(5, 1)).containsOnly(LoginStep.UNKNOWN);
    }


    @ParameterizedTest(name = "광고 바뀜={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("판단 상한을 채우는 마지막 판단이 실패해도 인증번호 칸이 그대로면 보이던 카드를 남긴다")
    void lastFailedCallKeepsCodeCard(boolean moving) {
        AdScreen screen = new AdScreen();
        screen.openCodeCard();
        screen.leaveCalls(1);
        screen.answer = Optional.empty();
        if (moving) {
            screen.shiftEvery = 1;
        } else {
            screen.ad = -1;
            screen.form = AdScreen.codeForm(1);
        }

        List<LoginStep> seen = screen.read(60, 2);

        assertThat(screen.calls).isEqualTo(2);
        assertThat(seen).endsWith(LoginStep.CODE, LoginStep.CODE).doesNotContain(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("인증번호 카드를 연 뒤 단추 번호가 밀리는 화면의 판단이 이어서 실패해도 보이던 카드를 남긴다")
    void repeatedFailuresKeepCodeCard() {
        AdScreen screen = new AdScreen();
        screen.openCodeCard();
        screen.shiftEvery = 1;
        screen.answer = Optional.empty();

        assertThat(screen.read(180, 2)).containsOnly(LoginStep.CODE);
        assertThat(screen.calls).isGreaterThan(JudgeSlot.MAX_FAILURES);
    }


    @Test
    @DisplayName("로그인 입구 링크는 같은 등록 도메인의 다른 호스트로 가도 누르고, 다른 등록 도메인이거나 동의 낱말이 있으면 누르지 않는다")
    void pressesEntranceWithinSite() {
        String entrance = "{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}";
        Map<LoginScreenDigest.Element, Integer> presses = Map.of(
            new LoginScreenDigest.Element(2, "a", "", "", "로그인", "", "", "", -1, "member.example.com", false, 0), 1,
            new LoginScreenDigest.Element(2, "a", "", "", "로그인", "", "", "", -1, "login.other.net", false, 0), 0,
            new LoginScreenDigest.Element(2, "button", "", "", "약관에 동의하고 로그인", "", "", "", -1, "", false, 0), 0);
        presses.forEach((element, times) -> {
            LoginScreens elements = JudgeDoubles.screens();
            when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(new LoginScreenDigest("https://login.example.com/", "첫 화면", 5, List.of(),
                List.of(element), List.of())));
            doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());

            LoginEntry entry = entry(false);
            entry.site = "example.com";
            judging(elements, entrance).card(entry, "T1", form(), true);

            verify(elements, times(times)).attempt(any(), any(), any(), any());
        });
    }


    @Test
    @DisplayName("로그인 입구를 가린 창의 '광고 닫기' 는 누르고, '혜택 소식 받기' 와 '쿠폰 받기' 처럼 받겠다는 단추는 판단이 골라도 누르지 않는다")
    void pressesOnlyClosingNotice() {
        assertThat(entrancePresses("https://login.example.com/", "광고 닫기")).isEqualTo(1);
        assertThat(entrancePresses("https://login.example.com/", "혜택 소식 받기")).isZero();
        assertThat(entrancePresses("https://login.example.com/", "쿠폰 받기")).isZero();
    }


    @Test
    @DisplayName("카드가 읽은 화면이 카드의 사이트와 다른 등록 도메인이면, 판단이 로그인 입구를 골라도 누르지 않는다")
    void doesNotPressEntranceOutsideSite() {
        assertThat(entrancePresses("https://login.example.com/", "로그인")).isEqualTo(1);
        assertThat(entrancePresses("https://login.other.net/", "로그인")).isZero();
    }


    /** 그 주소의 화면에 입구 단추 하나만 있고 판단이 그 단추를 골랐을 때 카드 읽기가 누른 횟수다. */
    private static long entrancePresses(String url, String label) {
        LoginScreens elements = JudgeDoubles.screens();
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(new LoginScreenDigest(url, "첫 화면", 5, List.of(),
            List.of(new LoginScreenDigest.Element(2, "button", "", "", label)), List.of())));
        AtomicInteger presses = new AtomicInteger();
        doAnswer(call -> {
            presses.incrementAndGet();
            return PressOutcome.PRESSED;
        }).when(elements).attempt(any(), any(), any(), any());
        LoginEntry entry = entry(false);
        entry.site = "example.com";
        judging(elements, "{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"auto\": 2}")
            .card(entry, "T1", form(), true);
        return presses.get();
    }
}
