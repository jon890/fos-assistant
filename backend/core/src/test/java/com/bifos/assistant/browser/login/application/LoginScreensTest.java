package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest.Element;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 기억한 간편 로그인 단추를 글로 찾는 규칙과 그림 글자의 그림을 자르는 경계를 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 값 넣기와 제출의 경계」, DECISION52). */
@DisplayName("로그인 요소 찾기와 그림 자르기")
class LoginScreensTest {

    private static LoginScreenDigest screen(Element... elements) {
        return new LoginScreenDigest("https://login.shop.example.com/login", "", 1, List.of(), List.of(elements), List.of());
    }


    private static Element link(int n, String label, String host) {
        return new Element(n, "a", "", "", label, "", "", "", -1, host, false);
    }


    @Test
    @DisplayName("링크는 화면과 같은 등록 도메인이나 고른 제공자로 갈 때만 찾고, 다른 곳으로 가는 같은 글의 링크는 찾지 않는다")
    void linkMustGoToSiteOrProvider() {
        assertThat(LoginScreens.button(screen(link(1, "모모로 로그인", "auth.shop.example.com")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginScreens.button(screen(link(1, "모모로 로그인", "accounts.momo-id.net")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginScreens.button(screen(link(1, "모모로 로그인", "")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginScreens.button(screen(link(1, "모모로 로그인", "evil.example.net")), "momo-id.net", "모모로 로그인")).isEmpty();
        assertThat(LoginScreens.button(screen(new Element(1, "button", "button", "", "모모로 로그인")), "momo-id.net", "모모로 로그인")).isPresent();
    }


    private static final Element PICTURE = new Element(100_000, "img", "", "", "captcha.png");
    private static final Target TARGET = new Target("browser", URI.create("http://example.test"));


    private static LoginScreens actions(LoginScreenDigest digest, Element element, FakeLoginLink service) {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.onService(any(), any())).thenAnswer(call -> {
            Function<Target, Object> work = call.getArgument(1);
            return Optional.ofNullable(work.apply(TARGET));
        });
        LoginReads reads = mock(LoginReads.class);
        LoginServiceScreen screen = new LoginServiceScreen(null, digest, JsonMapper.builder().build().createArrayNode(),
            Map.of(element.n(), new LoginElementPick("F1", element.n(), "a".repeat(64), "b".repeat(36))), Map.of(), Map.of(), Set.of(), Map.of());
        when(reads.read(any(), anyString(), any(), any(), anyString())).thenReturn(screen);
        BrowserLoginHold hold = new BrowserLoginHold();
        hold.guard(7L, "T1");
        when(reads.purpose(any(), anyString(), anyString())).thenAnswer(call -> hold.guarded(7L).contains(call.<String>getArgument(1)) ? "login" : "work");
        return new LoginScreens(driver, reads, service, hold);
    }


    @Test
    @DisplayName("같은 문서의 그림 요소를 서비스에 보내고 PNG 그림만 돌려준다")
    void capturesSmallPicture() {
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("picture", "data:image/png;base64,iVBORw0KGgo");
        LoginScreens elements = actions(screen(PICTURE), PICTURE, service);

        assertThat(elements.capture(browser(7L), "T1", 1, PICTURE)).contains("data:image/png;base64,iVBORw0KGgo");
        assertThat(service.requests(BrowserLoginLink.Action.PICTURE)).singleElement().satisfies(request -> assertThat(request).containsEntry("tabId", "T1").containsEntry("frameId", "F1").containsKey("target"));
    }


    @Test
    @DisplayName("비서가 보던 탭의 QR 은 그 탭을 읽는 용도로, 로그인 탭의 그림은 로그인 용도로 요청한다. 용도가 다르면 서비스가 거절해 카드에 QR 이 나오지 않는다")
    void asksPictureWithPurposeOfTab() {
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("picture", "data:image/png;base64,iVBORw0KGgo");
        LoginScreens elements = actions(screen(PICTURE), PICTURE, service);

        elements.capture(browser(7L), "T1", 1, PICTURE);
        elements.capture(browser(7L), "T2", 1, PICTURE);

        assertThat(service.requests(BrowserLoginLink.Action.PICTURE)).extracting(request -> request.get("purpose")).containsExactly("login", "work");
    }


    @Test
    @DisplayName("앱에서 마친 뒤의 확인은 비서가 보던 탭에서도 그 탭의 용도로 누르고, 다른 누르기는 비서가 보던 탭에 보내지 않는다")
    void confirmsOnWorkTab() {
        Element button = new Element(1, "button", "button", "", "확인");
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("pressed", true);
        LoginScreenDigest digest = screen(button);
        LoginScreens elements = actions(digest, button, service);
        LoginScreenDigest.Doc doc = digest.docOf(button).orElseThrow();

        assertThat(elements.attempt(browser(7L), new LoginTab("T2", "login.example.com", null), doc, button)).isEqualTo(PressOutcome.NOT_SENT);
        assertThat(service.calls).isEmpty();
        assertThat(elements.confirm(browser(7L), "T2", doc, button)).isEqualTo(PressOutcome.PRESSED);
        assertThat(service.requests(BrowserLoginLink.Action.PRESS)).extracting(request -> request.get("purpose")).containsExactly("work");
    }


    @Test
    @DisplayName("문서가 바뀌면 그림을 요청하지 않고 서비스가 큰 그림을 돌려줘도 카드에 보내지 않는다")
    void refusesLargeOrChangedPicture() {
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("picture", "data:image/png;base64," + "A".repeat(LoginScreens.MAX_PICTURE + 1));
        LoginScreens elements = actions(screen(PICTURE), PICTURE, service);

        assertThat(elements.capture(browser(7L), "T1", 2, PICTURE)).isEmpty();
        assertThat(service.calls).isEmpty();
        assertThat(elements.capture(browser(7L), "T1", 1, PICTURE)).isEmpty();
    }


    @Test
    @DisplayName("기억한 단추는 최상위 화면이 로그인 사이트일 때만 서비스에 보낸다")
    void pressLabelChecksTopSiteAtPress() {
        Element button = new Element(1, "button", "button", "", "모모로 로그인");
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("pressed", true);
        LoginTab tab = new LoginTab("T1", "login.shop.example.com", null);
        LoginScreenDigest moved = new LoginScreenDigest("https://accounts.momo-id.net/login", "", 1, List.of(), List.of(button), List.of());

        assertThat(actions(moved, button, service).pressLabel(browser(7L), tab, "shop.example.com", "momo-id.net", button.label())).isFalse();
        assertThat(service.calls).isEmpty();
        assertThat(actions(screen(button), button, service).pressLabel(browser(7L), tab, "shop.example.com", "momo-id.net", button.label())).isTrue();
        assertThat(service.requests(BrowserLoginLink.Action.PRESS)).hasSize(1);
    }


    private static LoginScreens pressable(Element button, FakeLoginLink service, boolean answered) {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        when(driver.onService(any(), any())).thenAnswer(call -> {
            Function<Target, Object> work = call.getArgument(1);
            Object result = work.apply(TARGET);
            return answered ? Optional.of(result) : Optional.empty();
        });
        LoginReads reads = mock(LoginReads.class);
        when(reads.purpose(any(), anyString(), anyString())).thenReturn("login");
        when(reads.read(any(), anyString(), any(), any(), anyString())).thenReturn(new LoginServiceScreen(null, screen(button),
            JsonMapper.builder().build().createArrayNode(), Map.of(button.n(), new LoginElementPick("F1", button.n(), "a".repeat(64), "b".repeat(36))),
            Map.of(), Map.of(), Set.of(), Map.of()));
        BrowserLoginHold hold = new BrowserLoginHold();
        hold.guard(7L, "T1");
        return new LoginScreens(driver, reads, service, hold);
    }


    @Test
    @DisplayName("요소가 바뀌어 누르기 요청을 보내지 않았으면 눌리지 않았다고 알리고, 서비스가 거절하면 눌렸는지 모른다고 알린다")
    void attemptTellsWhetherPressWasSent() {
        Element button = new Element(1, "button", "button", "", "인증번호 받기");
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("pressed", true);
        LoginTab tab = new LoginTab("T1", "login.shop.example.com", null);
        LoginScreenDigest.Doc doc = screen(button).docOf(button).orElseThrow();

        assertThat(pressable(button, service, true).attempt(browser(7L), tab, doc, new Element(1, "button", "button", "", "다른 단추")))
            .isEqualTo(PressOutcome.NOT_SENT);
        assertThat(service.calls).isEmpty();
        assertThat(pressable(button, service, true).attempt(browser(7L), tab, doc, button)).isEqualTo(PressOutcome.PRESSED);
        service.handler = (action, request) -> Map.of("pressed", false);
        assertThat(pressable(button, service, true).attempt(browser(7L), tab, doc, button)).isEqualTo(PressOutcome.UNKNOWN);
        service.handler = (action, request) -> {
            throw new BrowserLoginLink.Refused("page_changed");
        };
        assertThat(pressable(button, service, true).attempt(browser(7L), tab, doc, button)).isEqualTo(PressOutcome.UNKNOWN);
    }


    @Test
    @DisplayName("누르기 요청을 보낸 뒤 응답을 받지 못하면 눌렸는지 모른다고 알린다")
    void attemptWithoutResponseIsUnknown() {
        Element button = new Element(1, "button", "button", "", "인증번호 받기");
        FakeLoginLink service = new FakeLoginLink();
        service.handler = (action, request) -> Map.of("pressed", true);
        LoginTab tab = new LoginTab("T1", "login.shop.example.com", null);
        LoginScreenDigest.Doc doc = screen(button).docOf(button).orElseThrow();

        assertThat(pressable(button, service, false).attempt(browser(7L), tab, doc, button)).isEqualTo(PressOutcome.UNKNOWN);
        assertThat(service.requests(BrowserLoginLink.Action.PRESS)).hasSize(1);
    }
}
