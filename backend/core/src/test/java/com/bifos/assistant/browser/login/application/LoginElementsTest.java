package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest.Element;
import com.bifos.assistant.shared.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 기억한 간편 로그인 단추를 글로 찾는 규칙과 그림 글자의 그림을 자르는 경계를 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 값 넣기와 제출의 경계」, DECISION52). */
@DisplayName("로그인 요소 찾기와 그림 자르기")
class LoginElementsTest {

    private static LoginScreenDigest screen(Element... elements) {
        return new LoginScreenDigest("https://login.shop.example.com/login", "", 1, List.of(), List.of(elements), List.of());
    }


    private static Element link(int n, String label, String host) {
        return new Element(n, "a", "", "", label, "", "", "", -1, host, false);
    }


    @Test
    @DisplayName("링크는 화면과 같은 등록 도메인이나 고른 제공자로 갈 때만 찾고, 다른 곳으로 가는 같은 글의 링크는 찾지 않는다")
    void linkMustGoToSiteOrProvider() {
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "auth.shop.example.com")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "accounts.momo-id.net")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "")), "momo-id.net", "모모로 로그인")).isPresent();
        assertThat(LoginElements.button(screen(link(1, "모모로 로그인", "evil.example.net")), "momo-id.net", "모모로 로그인")).isEmpty();
        assertThat(LoginElements.button(screen(new Element(1, "button", "button", "", "모모로 로그인")), "momo-id.net", "모모로 로그인")).isPresent();
    }


    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Element PICTURE = new Element(100_000, "img", "", "", "captcha.png");


    /** 그림 위치 식의 답과 잘라 낸 그림을 돌려주는 가짜 연결로 그림을 잘라 본다. 보낸 명령은 {@code sent} 에 남는다. */
    private static Optional<String> capture(String box, String data, List<Map<String, Object>> sent, boolean held) {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        BrowserHumanHold humans = mock(BrowserHumanHold.class);
        when(humans.held(anyLong())).thenReturn(held);
        CdpConnection connection = new CdpConnection() {
            @Override
            public CompletableFuture<JsonNode> send(String method, Map<String, Object> params) {
                sent.add(Map.of("method", method, "params", params));
                String answer = switch (method) {
                    case "Page.getFrameTree" -> "{\"frameTree\": {\"frame\": {\"id\": \"F1\"}}}";
                    case "Page.createIsolatedWorld" -> "{\"executionContextId\": 3}";
                    case "Runtime.evaluate" -> "{\"result\": {\"value\": " + box + "}}";
                    default -> "{\"data\": \"" + data + "\"}";
                };
                return CompletableFuture.completedFuture(JSON.readTree(answer));
            }


            @Override
            public void close() {
            }
        };
        when(driver.onTab(anyLong(), anyString(), any())).thenAnswer(call -> {
            Function<CdpConnection, Object> work = call.getArgument(2);
            return Optional.ofNullable(work.apply(connection));
        });
        return new LoginElements(driver, humans, new BrowserLoginHold(), JudgeDoubles.openSites()).capture(7L, "T1", 1000.5, PICTURE);
    }


    @Test
    @DisplayName("화면 절반보다 작은 그림은 그 자리만 잘라 PNG data URL 로 돌려준다")
    void capturesSmallPicture() {
        List<Map<String, Object>> sent = new ArrayList<>();

        Optional<String> picture = capture(
            "{\"top\": true, \"ok\": true, \"x\": 10, \"y\": 220, \"width\": 160, \"height\": 60, \"viewWidth\": 360, \"viewHeight\": 640}",
            "iVBORw0KGgo", sent, false);

        assertThat(picture).contains("data:image/png;base64,iVBORw0KGgo");
        assertThat(sent).last().satisfies(command -> {
            assertThat(command.get("method")).isEqualTo("Page.captureScreenshot");
            assertThat(command.get("params")).isEqualTo(Map.of("format", "png", "captureBeyondViewport", false, "clip",
                Map.of("x", 10.0, "y", 220.0, "width", 160.0, "height", 60.0, "scale", 1)));
        });
    }


    @Test
    @DisplayName("화면 절반 이상이거나, 문서가 바뀌었거나, 그림이 상한보다 크면 자르지 않고 빈 값이다")
    void refusesLargeOrChangedPicture() {
        List<Map<String, Object>> sent = new ArrayList<>();
        String big = "{\"top\": true, \"ok\": true, \"x\": 0, \"y\": 0, \"width\": 360, \"height\": 400, \"viewWidth\": 360, \"viewHeight\": 640}";
        String changed = "{\"top\": true, \"ok\": false}";
        String small = "{\"top\": true, \"ok\": true, \"x\": 0, \"y\": 0, \"width\": 100, \"height\": 40, \"viewWidth\": 360, \"viewHeight\": 640}";

        assertThat(capture(big, "AAAA", sent, false)).isEmpty();
        assertThat(capture(changed, "AAAA", sent, false)).isEmpty();
        assertThat(sent).noneMatch(command -> command.get("method").equals("Page.captureScreenshot"));
        assertThat(capture(small, "A".repeat(LoginElements.MAX_PICTURE + 1), sent, false)).isEmpty();
        assertThat(capture(small, "", sent, false)).isEmpty();
    }


    @Test
    @DisplayName("사람이 브라우저를 쥐고 있으면 자르지 않고 BROWSER_HUMAN_HELD 다")
    void refusesWhileHumanHolds() {
        List<Map<String, Object>> sent = new ArrayList<>();

        assertThatThrownBy(() -> capture("{}", "AAAA", sent, true)).isInstanceOf(ApiException.class);
        assertThat(sent).isEmpty();
    }


    /** 화면 요약과 요소 좌표를 한 답으로 주는 가짜 연결로 기억한 단추를 눌러 본다. 보낸 명령은 {@code sent} 에 남는다. */
    private static boolean pressOn(String url, List<String> sent) {
        BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
        String answer = "{\"top\": true, \"url\": \"" + url + "\", \"timeOrigin\": 1, \"texts\": [], \"frames\": [], "
            + "\"elements\": [{\"n\": 1, \"tag\": \"button\", \"type\": \"button\", \"label\": \"모모로 로그인\"}], \"ok\": true, \"x\": 10, \"y\": 20}";
        CdpConnection connection = new CdpConnection() {
            @Override
            public CompletableFuture<JsonNode> send(String method, Map<String, Object> params) {
                sent.add(method);
                String reply = switch (method) {
                    case "Page.getFrameTree" -> "{\"frameTree\": {\"frame\": {\"id\": \"F1\"}}}";
                    case "Page.createIsolatedWorld" -> "{\"executionContextId\": 3}";
                    case "Runtime.evaluate" -> "{\"result\": {\"value\": " + answer + "}}";
                    default -> "{}";
                };
                return CompletableFuture.completedFuture(JSON.readTree(reply));
            }


            @Override
            public void close() {
            }
        };
        when(driver.onTab(anyLong(), anyString(), any())).thenAnswer(call -> {
            Function<CdpConnection, Object> work = call.getArgument(2);
            return Optional.ofNullable(work.apply(connection));
        });
        BrowserLoginHold hold = new BrowserLoginHold();
        hold.guard(7L, "T1");
        return new LoginElements(driver, mock(BrowserHumanHold.class), hold, JudgeDoubles.openSites()).pressLabel(7L, new LoginTab("T1", "login.shop.example.com", () -> {
        }), "shop.example.com", "momo-id.net", "모모로 로그인");
    }


    @Test
    @DisplayName("기억한 간편 로그인 단추는 누르는 순간의 최상위가 그 사이트 아래일 때만 누르고, 그사이 다른 사이트로 옮겨 갔으면 누르지 않는다(사람 없이 누르는 단추의 경계)")
    void pressLabelChecksTopSiteAtPress() {
        List<String> inSite = new ArrayList<>();
        assertThat(pressOn("https://login.shop.example.com/login", inSite)).isTrue();
        assertThat(inSite).contains("Input.dispatchMouseEvent");

        List<String> moved = new ArrayList<>();
        assertThat(pressOn("https://accounts.momo-id.net/login", moved)).isFalse();
        assertThat(moved).doesNotContain("Input.dispatchMouseEvent");
    }
}
