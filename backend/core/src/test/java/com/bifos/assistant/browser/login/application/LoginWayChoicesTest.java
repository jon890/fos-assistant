package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginWays;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 카드에서 고른 방법, "다른 방법", "새 코드 받기" 가 로그인 탭에서 하는 일을 본다. */
@DisplayName("로그인 방법 누르기")
class LoginWayChoicesTest {

    private static final LoginScreenDigest SCREEN = new LoginScreenDigest("https://login.example.com/login", "로그인", 5,
        List.of(new LoginScreenDigest.Text(0, "앱으로 로그인"), new LoginScreenDigest.Text(1, "482 913")),
        List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
            new LoginScreenDigest.Element(4, "a", "", "tab", "앱으로 로그인"), new LoginScreenDigest.Element(5, "button", "", "", "새 코드 받기")),
        List.of());
    private static final String TAB_CLOSED = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, "
        + "\"ways\": [{\"kind\": \"code\", \"n\": 4, \"text\": 0}, {\"kind\": \"id\", \"n\": null}]}";
    private static final String CODE_SHOWN = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, "
        + "\"appCode\": {\"texts\": [1], \"refresh\": 5}, \"ways\": [{\"kind\": \"code\", \"n\": null, \"text\": 0}, {\"kind\": \"id\", \"n\": null}]}";

    private final TestClock clock = new TestClock();
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final LoginScreens elements = JudgeDoubles.screens();
    private final LoginCards cards = mock(LoginCards.class);
    private final LoginWayChoices choices = new LoginWayChoices(logins, driver, elements, mock(LoginJudging.class), cards, mock(ProviderSteps.class), clock);
    private final LoginEntry entry = new LoginEntry(browser(7L), clock.instant());
    private final LoginCardState now = new LoginCardState("example.com", "example.com", LoginStep.METHOD, List.of(), null, "T1");


    @BeforeEach
    void open() {
        clock.set(Instant.parse("2026-12-26T00:00:00Z"));
        entry.site = "example.com";
        entry.tab = new LoginTab("T1", "login.example.com", null);
        when(logins.current(any(), any())).thenReturn(now);
        when(logins.collapse(any(), anyInt(), any(), any())).thenAnswer(call -> call.getArgument(3));
        when(elements.digest(browser(7L), "T1")).thenReturn(Optional.of(SCREEN));
        when(driver.settle(any(), any(LoginTab.class), any())).thenAnswer(call -> new Judged(LoginStep.UNKNOWN, null, call.getArgument(2)));
    }


    private void shown(String answer) {
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read(answer, SCREEN).orElseThrow(), SCREEN, clock.instant(), SCREEN);
    }


    @Test
    @DisplayName("탭을 눌러야 코드가 나오는 화면에서 코드를 고르면 로그인 탭의 그 탭을 한 번 누른다")
    void pressesTabForCode() {
        shown(TAB_CLOSED);
        when(elements.attempt(any(), any(), any(), any())).thenReturn(PressOutcome.PRESSED);

        assertThat(choices.choose(entry, "T0", LoginWays.choiceId(WayKind.CODE))).contains(now);

        verify(elements, times(1)).attempt(eq(browser(7L)), eq(entry.tab), any(), argThat(element -> element.n() == 4));
        assertThat(entry.ways.chosen).isEqualTo(WayKind.CODE);
        assertThat(entry.unpressed).isNull();
    }


    @Test
    @DisplayName("누르지 못하면 고른 것을 버리고 그 방법의 이름으로 안내를 남겨 목록으로 돌아간다")
    void failedPressReturnsToList() {
        shown(TAB_CLOSED);

        choices.choose(entry, "T0", LoginWays.choiceId(WayKind.CODE));

        assertThat(entry.ways.chosen).isNull();
        assertThat(entry.unpressed).isEqualTo("앱으로 로그인");
    }


    @Test
    @DisplayName("고른 방법이 이미 화면에 나와 있으면 아무것도 누르지 않는다")
    void visibleWayPressesNothing() {
        shown(CODE_SHOWN);

        choices.choose(entry, "T0", LoginWays.choiceId(WayKind.CODE));
        choices.choose(entry, "T0", LoginWays.choiceId(WayKind.ID));

        verify(elements, never()).attempt(any(), any(), any(), any());
        assertThat(entry.ways.chosen).isEqualTo(WayKind.ID);
    }


    @Test
    @DisplayName("새 코드 받기는 화면의 단추를 누르고, 바로 두 번 눌러도 코드를 두 번 바꾸지 않는다")
    void refreshesOnce() {
        shown(CODE_SHOWN);
        entry.ways.choose(WayKind.CODE);
        when(elements.attempt(any(), any(), any(), any())).thenReturn(PressOutcome.PRESSED);

        choices.choose(entry, "T0", LoginWayCards.REFRESH);
        choices.choose(entry, "T0", LoginWayCards.REFRESH);
        verify(elements, times(1)).attempt(any(), any(), any(), argThat(element -> element.n() == 5));

        clock.advance(Duration.ofSeconds(4));
        shown(CODE_SHOWN);
        choices.choose(entry, "T0", LoginWayCards.REFRESH);
        verify(elements, times(2)).attempt(any(), any(), any(), argThat(element -> element.n() == 5));
    }


    @Test
    @DisplayName("다른 방법은 지금 화면에 방법 목록이 있으면 로그인 탭을 다시 열지 않고 고른 것만 버린다")
    void backKeepsScreen() {
        shown(CODE_SHOWN);
        entry.ways.choose(WayKind.CODE);

        choices.choose(entry, "T0", LoginWayCards.BACK);

        assertThat(entry.ways.chosen).isNull();
        assertThat(entry.ways.asked).isTrue();
        verify(driver, never()).reopen(any(), any());
    }


    @Test
    @DisplayName("비밀번호를 낸 뒤 다른 방법을 누르면 로그인 탭을 처음 주소로 다시 연다")
    void backAfterSubmitReopens() {
        shown(CODE_SHOWN);
        entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("password"), false);
        when(driver.reopen(any(), any())).thenReturn(true);
        when(driver.progress(any(), any(), any(), anyDouble(), any())).thenReturn(LoginForm.Progress.FRESH);

        choices.choose(entry, "T0", LoginWayCards.BACK);

        verify(driver).reopen(browser(7L), entry.tab);
        assertThat(entry.progress.submitted()).isEmpty();
    }


    @Test
    @DisplayName("방법의 번호가 아니면 처리하지 않아 간편 로그인의 길이 맡는다")
    void leavesProviderChoice() {
        assertThat(choices.choose(entry, "T0", "0123456789abcdef")).isEmpty();
        verifyNoInteractions(logins);
    }
}
