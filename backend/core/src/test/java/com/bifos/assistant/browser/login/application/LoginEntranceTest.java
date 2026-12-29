package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import static org.mockito.Mockito.doAnswer;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.AutoPressResult;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.testsupport.TestClock;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

/** 로그인 입구만 있는 화면에서 로그인 화면까지 들어가는지 본다(docs/features/browser/in-chat-login/flow.md 의 "로그인 입구 누르기"). 화면과 판단 실행은 대역이다. */
@DisplayName("로그인 입구 누르기")
class LoginEntranceTest {

    private static final Long OWNER = 7L;
    private static final String PRESS = "{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": 2, \"use\": \"continue\"}], \"service\": \"site\", \"auto\": 2}";
    /** 원래 사이트의 화면인지 알 수 없다고 답하며 같은 단추를 고른 판단이다. */
    private static final String PRESS_ELSEWHERE = PRESS.replace("\"service\": \"site\"", "\"service\": null");
    private static final String FIELDS = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1}";
    private static final LoginScreenDigest AD = page("https://m.example.com/", 1, new LoginScreenDigest.Element(2, "button", "", "", "닫기"));
    /** 안내 창을 닫아 같은 문서의 번호가 당겨진 첫 화면이다. */
    private static final LoginScreenDigest HOME = page("https://m.example.com/", 1,
        new LoginScreenDigest.Element(2, "a", "", "", "로그인", "", "", "", -1, "member.example.com", false, 0));
    private static final LoginScreenDigest LOGIN = page("https://member.example.com/login", 2, new LoginScreenDigest.Element(1, "input", "text", "", "아이디"));

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final BrowserOwnership humans = mock(BrowserOwnership.class);
    private final LoginScreens elements = JudgeDoubles.screens();
    private final TestClock clock = new TestClock();
    private final ArrayDeque<LoginScreenDigest> screens = new ArrayDeque<>();
    private final ArrayDeque<String> answers = new ArrayDeque<>();
    private final LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.ofNullable(answers.poll())),
        mock(LoginCards.class), JudgeDoubles.NOW, JudgeDoubles.accountPicks(), driver, clock);
    private LoginEntrance entrance;
    private LoginTab tab;


    private static LoginScreenDigest page(String url, double origin, LoginScreenDigest.Element element) {
        return new LoginScreenDigest(url, "화면", origin, List.of(new LoginScreenDigest.Text(0, element.label())), List.of(element), List.of());
    }


    @BeforeEach
    void setUp() {
        tab = new LoginTab("LOGIN", "m.example.com", () -> {
        });
        when(driver.open(browser(OWNER), "TAB1")).thenReturn(Optional.of(tab));
        when(driver.progress(any(), anyString(), any(), anyDouble(), any())).thenReturn(LoginForm.Progress.FRESH);
        when(elements.digest(browser(OWNER), "LOGIN")).thenAnswer(call -> Optional.ofNullable(screens.size() > 1 ? screens.poll() : screens.peek()));
        doReturn(PressOutcome.PRESSED).when(elements).attempt(any(), any(), any(), any());
        entrance = new LoginEntrance(humans, driver, logins, judging, fill(), clock);
    }


    /** 판단만 실제로 돌리는 저장값 넣기다. */
    private SavedLoginFill fill() {
        SavedLoginFill fill = mock(SavedLoginFill.class);
        when(fill.judgeNow(any(), anyString())).thenAnswer(call -> elements.digest(browser(OWNER), call.getArgument(1))
            .flatMap(digest -> judging.now(call.getArgument(0), digest)));
        return fill;
    }


    private Relogin enter() {
        return entrance.enter(browser(OWNER), "TAB1", "example.com", 31L);
    }


    @Test
    @DisplayName("가린 안내 창을 닫고 로그인 링크를 눌러 다른 호스트의 로그인 화면이 나오면, 그 호스트의 로그인 탭을 카드가 이어받게 맡긴다")
    void closesNoticeAndEnters() {
        screens.addAll(List.of(AD, HOME, LOGIN));
        answers.addAll(List.of(PRESS, PRESS, FIELDS));

        Relogin result = enter();

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.step()).isEqualTo(LoginStep.CREDENTIALS);
        assertThat(result.tab().loginHost()).isEqualTo("member.example.com");
        verify(elements, times(2)).attempt(any(), any(), any(), any());
        verify(logins).park(any());
        verify(logins, never()).discard(any());
    }


    @Test
    @DisplayName("비서가 로그인 입구로 들어가는 사이 사람이 카드의 화면을 열었으면 입구를 누르지 않고 로그인 탭을 닫는다")
    void openedScreenStopsEntrance() {
        screens.add(HOME);
        answers.addAll(List.of(PRESS, PRESS, PRESS));
        doAnswer(call -> {
            when(humans.screenOpens(any())).thenReturn(1L);
            return Optional.of(tab);
        }).when(driver).open(browser(OWNER), "TAB1");

        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        verify(elements, never()).attempt(any(), any(), any(), any());
        verify(logins).discard(any());
    }


    @Test
    @DisplayName("눌러도 같은 화면에 머물면 같은 문서의 같은 입구를 다시 누르지 않고, 로그인 탭을 닫고 들어가지 못했다고 알린다")
    void samePageIsPressedOnce() {
        screens.add(HOME);
        answers.addAll(List.of(PRESS, PRESS, PRESS));

        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        verify(elements, times(1)).attempt(any(), any(), any(), any());
        verify(logins).discard(any());
        verify(logins, never()).park(any());
    }


    @Test
    @DisplayName("입구가 끝없이 이어지면 정한 횟수까지만 누르고 멈춘다")
    void stopsAtLimit() {
        AtomicInteger opened = new AtomicInteger();
        when(elements.digest(browser(OWNER), "LOGIN")).thenAnswer(call -> Optional.of(page("https://m.example.com/" + opened.incrementAndGet(), opened.get(),
            new LoginScreenDigest.Element(2, "button", "", "", "로그인"))));
        for (int i = 0; i < 10; i++) {
            answers.add(PRESS);
        }

        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        verify(elements, times(LoginEntrance.MAX_PRESSES)).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("입구가 다른 등록 도메인으로 가거나 로그인 화면이 아닌 곳이 나오면 카드로 넘기지 않고 로그인 탭을 닫는다")
    void leavesOutsideOrNotLogin() {
        screens.addAll(List.of(HOME, page("https://login.other.net/", 2, new LoginScreenDigest.Element(1, "input", "text", "", "아이디"))));
        answers.addAll(List.of(PRESS, FIELDS));
        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        screens.clear();
        screens.addAll(List.of(HOME, page("https://m.example.com/event", 3, new LoginScreenDigest.Element(1, "button", "", "", "참여"))));
        answers.addAll(List.of(PRESS, "{\"login\": false, \"done\": false}"));
        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        verify(logins, times(2)).discard(any());
        verify(logins, never()).park(any());
    }


    @Test
    @DisplayName("새로 연 화면이 이미 로그인돼 있으면 카드 대신 멈춘 탭을 새로 고치게 알린다")
    void alreadyLoggedIn() {
        screens.add(HOME);
        answers.add("{\"login\": false, \"done\": true}");

        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NO_LOGIN_SCREEN);

        verify(logins).discard(any());
        verify(elements, never()).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("입구를 눌러 나온 화면을 판단이 카드의 사이트로 보지 않으면, 그 화면에 이어 가기 단추가 있어도 더 누르지 않고 로그인 탭을 닫는다")
    void doesNotPressOutsideSite() {
        screens.addAll(List.of(HOME, page("https://login.other.net/", 2, new LoginScreenDigest.Element(2, "button", "", "", "계속"))));
        answers.addAll(List.of(PRESS, PRESS_ELSEWHERE, PRESS_ELSEWHERE));

        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        verify(elements, times(1)).attempt(any(), any(), any(), any());
        verify(logins).discard(any());
    }


    @Test
    @DisplayName("로그인 입구를 가린 창의 '광고 닫기' 는 누르고, 판단이 동의하는 단추라고 답하면 누르지 않고 카드로 넘긴다")
    void closesAdButNotConsent() {
        screens.addAll(List.of(page("https://m.example.com/", 1, new LoginScreenDigest.Element(2, "button", "", "", "광고 닫기")), HOME, LOGIN));
        answers.addAll(List.of(PRESS, PRESS, FIELDS));
        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.FAILED);
        verify(elements, times(2)).attempt(any(), any(), any(), any());

        screens.clear();
        screens.add(page("https://m.example.com/", 7, new LoginScreenDigest.Element(2, "button", "", "", "약관 동의하고 닫기")));
        answers.add(PRESS.replace("\"continue\"", "\"consent\""));
        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.FAILED);
        verify(elements, times(2)).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("저장한 로그인이 광고를 닫은 뒤 나온 화면을 판단이 카드의 사이트로 보지 않으면, 그 화면의 입구는 누르지 않는다")
    void savedLoginDoesNotPressOutsideSite() {
        LoginEntry entry = new LoginEntry(browser(OWNER), clock.instant());
        entry.site = "example.com";
        entry.judgeOrigin = 31L;
        entry.savedSiteLogin = true;
        entry.loginRequested = true;
        entry.tab = tab;
        answers.addAll(List.of(PRESS, PRESS_ELSEWHERE));
        screens.add(HOME);
        assertThat(judging.autoPress(entry, tab, judging.now(entry, HOME).orElseThrow())).isEqualTo(AutoPressResult.PRESSED);
        LoginScreenDigest outside = page("https://login.other.net/", 2, new LoginScreenDigest.Element(2, "button", "", "", "로그인"));

        assertThat(judging.autoPress(entry, tab, judging.now(entry, outside).orElseThrow())).isEqualTo(AutoPressResult.NONE);

        verify(elements, times(1)).attempt(any(), any(), any(), any());
    }


    /** 가입 안내창이다. "로그인하기" 와 카카오로 시작하는 단추가 함께 있다. */
    private static LoginScreenDigest signupNotice(double origin) {
        return new LoginScreenDigest("https://m.example.com/", "화면", origin, List.of(new LoginScreenDigest.Text(0, "3초 만에 시작하기")),
            List.of(new LoginScreenDigest.Element(2, "button", "", "", "로그인하기"), new LoginScreenDigest.Element(3, "button", "", "", "카카오로 시작하기")), List.of());
    }


    @Test
    @DisplayName("광고를 닫아야 보이는 가입 안내창에서 로그인하기가 다른 사이트로 가면, 처음 화면부터 광고를 다시 닫고 안내창의 간편 로그인을 카드로 보인다")
    void fallsBackThroughNoticeInFront() {
        String notice = PRESS.substring(0, PRESS.lastIndexOf('}')) + ", \"providers\": [{\"n\": 3, \"site\": \"kakao.com\"}]}";
        screens.addAll(List.of(AD, signupNotice(1), page("https://login.other.net/", 2, new LoginScreenDigest.Element(1, "input", "text", "", "아이디"))));
        answers.addAll(List.of(PRESS, notice, FIELDS));
        when(driver.reopen(browser(OWNER), tab)).thenAnswer(call -> {
            screens.clear();
            screens.addAll(List.of(page("https://m.example.com/", 3, new LoginScreenDigest.Element(2, "button", "", "", "닫기")), signupNotice(3)));
            answers.addAll(List.of(PRESS, notice));
            return TabReopen.OPENED;
        });

        Relogin result = enter();

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.tab().loginHost()).isEqualTo("m.example.com");
        // 광고, 로그인하기, 다시 연 뒤의 광고까지 세 번이다. 안내창에 돌아온 뒤에는 로그인하기를 누르지 않는다
        verify(elements, times(3)).attempt(any(), any(), any(), any());
        verify(logins).park(any());
        verify(logins, never()).discard(any());
    }


    @Test
    @DisplayName("광고 뒤 안내창의 간편 로그인을 보인 카드에서 다시 요청해 첫 화면이 다시 열리면, 광고만 닫고 안내창까지 돌아가며 그 뒤에는 로그인하기를 다시 누르지 않는다")
    void reentersToNoticeBehindAd() {
        String notice = PRESS.substring(0, PRESS.lastIndexOf('}')) + ", \"providers\": [{\"n\": 3, \"site\": \"kakao.com\"}]}";
        LoginEntry entry = new LoginEntry(browser(OWNER), clock.instant());
        entry.site = "example.com";
        entry.judgeOrigin = 31L;
        entry.loginRequested = true;
        entry.tab = tab;
        entry.entranceLeft = true;
        screens.addAll(List.of(AD, signupNotice(1)));
        answers.addAll(List.of(PRESS, notice));

        LoginEntrance.reenter(entry, judging, driver);

        verify(elements, times(1)).attempt(any(), any(), any(), any());
        assertThat(screens).as("안내창에 멈춰 있다").hasSize(1);
        assertThat(answers).as("두 화면을 모두 판단했다").isEmpty();
        answers.add(notice);
        JudgeSlot.Result shown = judging.now(entry, signupNotice(2)).orElseThrow();
        assertThat(judging.autoPress(entry, tab, shown)).isEqualTo(AutoPressResult.NONE);
        verify(elements, times(1)).attempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("간편 로그인 단추가 보여도 판단이 카드의 사이트로 보지 않은 화면이면 그 방법을 카드로 보이지 않고 로그인 탭을 닫는다")
    void providersOutsideSiteAreNotOffered() {
        screens.add(signupNotice(1));
        answers.add(PRESS_ELSEWHERE.substring(0, PRESS_ELSEWHERE.lastIndexOf('}')) + ", \"providers\": [{\"n\": 3, \"site\": \"kakao.com\"}]}");

        assertThat(enter().outcome()).isEqualTo(ReloginOutcome.NOT_OPENED);

        verify(elements, never()).attempt(any(), any(), any(), any());
        verify(driver, never()).reopen(any(), any());
        verify(logins, never()).park(any());
    }


    @Test
    @DisplayName("입구로 간 다른 등록 도메인의 화면을 판단이 카드의 사이트로 보고 간편 로그인을 골라도, 값을 받는 카드는 처음 사이트의 화면으로 돌아가 맡긴다")
    void parksOnlyOnCardSite() {
        String providers = ", \"providers\": [{\"n\": 3, \"site\": \"kakao.com\"}]}";
        String notice = PRESS.substring(0, PRESS.lastIndexOf('}')) + providers;
        screens.addAll(List.of(signupNotice(1), page("https://login.other.net/", 2, new LoginScreenDigest.Element(3, "button", "", "", "카카오로 시작하기"))));
        answers.addAll(List.of(notice, "{\"login\": true, \"stage\": \"credentials\", \"service\": \"site\"" + providers));
        when(driver.reopen(browser(OWNER), tab)).thenAnswer(call -> {
            screens.clear();
            screens.add(signupNotice(3));
            answers.add(notice);
            return TabReopen.OPENED;
        });

        Relogin result = enter();

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.FAILED);
        assertThat(result.tab().loginHost()).isEqualTo("m.example.com");
        verify(elements, times(1)).attempt(any(), any(), any(), any());
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("가입 안내창의 로그인하기로 들어가지 못하면 처음 화면을 다시 열어 간편 로그인 단추를 카드로 보이고 같은 입구를 또 누르지 않으며, 다시 열지 못하면 로그인 탭을 닫는다")
    @CsvSource({"다른 등록 도메인으로 감, https://login.other.net/, OPENED, true", "눌러도 그대로임, https://m.example.com/, OPENED, true",
        "로그인 화면이 아닌 곳으로 감, https://m.example.com/event, OPENED, true", "처음 화면을 다시 열지 못함, https://login.other.net/, FAILED, false"})
    void fallsBackToProviders(String name, String next, TabReopen reopened, boolean card) {
        String notice = PRESS.substring(0, PRESS.lastIndexOf('}')) + ", \"providers\": [{\"n\": 3, \"site\": \"kakao.com\"}]}";
        boolean stays = next.equals("https://m.example.com/");
        screens.add(signupNotice(1));
        screens.add(stays ? signupNotice(1) : page(next, 2, new LoginScreenDigest.Element(1, "input", "text", "", "아이디")));
        answers.addAll(List.of(notice, stays ? notice : next.endsWith("event") ? "{\"login\": false, \"done\": false}" : FIELDS));
        when(driver.reopen(browser(OWNER), tab)).thenAnswer(call -> {
            screens.clear();
            screens.add(signupNotice(3));
            answers.clear();
            answers.add(notice);
            return reopened;
        });

        Relogin result = enter();

        assertThat(result.outcome()).isEqualTo(card ? ReloginOutcome.FAILED : ReloginOutcome.NOT_OPENED);
        verify(elements, times(1)).attempt(any(), any(), any(), any());
        // 간편 로그인이 아직 보이면 화면을 다시 열지 않는다
        verify(driver, times(stays ? 0 : 1)).reopen(any(), any());
        verify(logins, times(card ? 1 : 0)).park(any());
        verify(logins, times(card ? 0 : 1)).discard(any());
        if (card) {
            assertThat(result.step()).isEqualTo(LoginStep.CREDENTIALS);
            assertThat(result.tab().loginHost()).isEqualTo("m.example.com");
            // 카드가 화면을 읽을 때도 같은 입구를 다시 누르지 않아 간편 로그인 단추가 남는다
            ArgumentCaptor<LoginEntry> parked = ArgumentCaptor.forClass(LoginEntry.class);
            verify(logins).park(parked.capture());
            answers.clear();
            answers.add(notice);
            JudgeSlot.Result shown = judging.now(parked.getValue(), signupNotice(4)).orElseThrow();
            assertThat(shown.judgment().providers()).hasSize(1);
            assertThat(judging.autoPress(parked.getValue(), tab, shown)).isEqualTo(AutoPressResult.NONE);
            verify(elements, times(1)).attempt(any(), any(), any(), any());
        }
    }
}
