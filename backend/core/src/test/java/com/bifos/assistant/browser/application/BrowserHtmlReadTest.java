package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BrowserHtmlReadTest {

    private static final URI CDP = URI.create("http://browser.example.com");
    private static final URI URL = URI.create("https://shop.example.com/item");
    private static final String TAB = "tab1";
    private static final String FRAME = "frame1";
    private static final String REQUEST = "interception-job-1.0";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserOwnership humans = mock(BrowserOwnership.class);
    private final BrowserLoginHold login = mock(BrowserLoginHold.class);
    private final CdpTargets targets = mock(CdpTargets.class);
    private final CdpConnector connector = mock(CdpConnector.class);
    private final CdpConnection connection = mock(CdpConnection.class);
    private final BrowserHtmlRead subject = new BrowserHtmlRead(tabs, humans, login, targets, connector,
        new BrowserAgentTabs(connector, Clock.systemUTC()), new BrowserUsage(), new BrowserCurrentScreen(targets, connector));
    private final List<String> commands = new ArrayList<>();
    private RunningBrowser running;
    private Consumer<CdpEvent> events;
    private String method = "GET";
    private String requested = URL.toString();
    private int status = 200;


    @BeforeEach
    void setUp() {
        UserBrowser browser = mock(UserBrowser.class);
        when(browser.id()).thenReturn(15L);
        running = new RunningBrowser(browser, CDP);
        CdpTarget target = mock(CdpTarget.class);
        when(target.id()).thenReturn(TAB);
        when(targets.create(CDP, "about:blank")).thenReturn(target);
        when(connector.connect(eq(CDP), eq(TAB), any(), any())).thenAnswer(call -> {
            events = call.getArgument(2);
            return connection;
        });
        when(connection.send(any(), any())).thenAnswer(call -> reply(call.getArgument(0)));
    }


    @Test
    @DisplayName("사용자의 임시 탭에서 GET 응답 본문만 읽고 CDP 연결을 떼기 전에 탭을 닫는다")
    void readsOnlyDocumentAndClosesTab() {
        BrowserHtmlResponse result = subject.readInTab(running, URL);
        assertThat(result.url()).isEqualTo(URL.toString());
        assertThat(result.status()).isEqualTo(200);
        assertThat(new String(result.html(), StandardCharsets.UTF_8)).isEqualTo("<meta content='/상품.jpg'>");
        assertThat(commands).containsExactly("Page.getFrameTree", "Network.setBypassServiceWorker", "Emulation.setScriptExecutionDisabled",
            "Fetch.enable", "Page.navigate", "Fetch.continueRequest", "Fetch.takeResponseBodyAsStream", "IO.read");
        var order = inOrder(targets, connection);
        order.verify(targets).create(CDP, "about:blank");
        order.verify(targets).close(CDP, TAB);
        order.verify(connection).close();
    }


    @Test
    @DisplayName("이동 응답은 Location만 돌려주고 다른 탭이나 주소를 열지 않는다")
    void returnsRedirectWithoutFollowing() {
        status = 302;
        BrowserHtmlResponse result = subject.readInTab(running, URL);
        assertThat(result.status()).isEqualTo(302);
        assertThat(result.location()).isEqualTo("/next");
        assertThat(result.html()).isNull();
        assertThat(commands).doesNotContain("Fetch.takeResponseBodyAsStream");
        assertThat(commands.stream().filter("Page.navigate"::equals)).hasSize(1);
        verify(targets).close(CDP, TAB);
    }


    @Test
    @DisplayName("POST나 요청한 주소와 다른 주소는 브라우저에서 보내기 전에 멈춘다")
    void refusesAnotherAddressOrMethod() {
        method = "POST";
        assertThat(subject.readInTab(running, URL).outcome()).isEqualTo("blocked");
        method = "GET";
        requested = "https://other.example.com/";
        assertThat(subject.readInTab(running, URL).outcome()).isEqualTo("blocked");
        assertThat(commands).doesNotContain("Fetch.continueRequest");
    }


    @Test
    @DisplayName("연결에 실패해도 새로 연 탭만 닫는다")
    void closesAfterConnectionFailure() {
        when(connector.connect(eq(CDP), eq(TAB), any(), any())).thenThrow(new IllegalStateException());
        assertThatThrownBy(() -> subject.readInTab(running, URL)).isInstanceOf(IllegalStateException.class);
        verify(targets).close(CDP, TAB);
    }


    @Test
    @DisplayName("꺼진 브라우저와 사용자가 쥔 브라우저, 공개 HTTPS가 아닌 주소는 탭을 열지 않는다")
    void skipsStoppedHeldAndInvalid() {
        assertThat(subject.read(7L, URL.toString()).outcome()).isEqualTo("unavailable");
        when(tabs.running(7L)).thenReturn(Optional.of(running));
        when(humans.human(7L)).thenReturn(true, false);
        assertThat(subject.read(7L, URL.toString()).outcome()).isEqualTo("unavailable");
        assertThat(subject.read(7L, "http://shop.example.com/item").outcome()).isEqualTo("blocked");
        verifyNoInteractions(targets, connector);
    }


    @Test
    @DisplayName("로그인 잠금이 걸린 브라우저에서는 탭을 열지 않는다")
    void skipsLoginHold() {
        when(tabs.running(7L)).thenReturn(Optional.of(running));
        when(login.held(7L)).thenReturn(true);
        assertThat(subject.read(7L, URL.toString()).outcome()).isEqualTo("unavailable");
        verifyNoInteractions(targets, connector);
    }


    @Test
    @DisplayName("손상된 본문은 읽기 실패로 처리하고 임시 탭을 닫는다")
    void closesTabAfterMalformedBody() {
        doReturn(done(Map.of("base64Encoded", true, "eof", true, "data", "invalid!"))).when(connection).send(eq("IO.read"), any());
        assertThatThrownBy(() -> subject.readInTab(running, URL)).isInstanceOf(IllegalStateException.class);
        verify(targets).close(CDP, TAB);
    }


    private CompletableFuture<JsonNode> reply(String command) {
        commands.add(command);
        return switch (command) {
            case "Page.getFrameTree" -> done(Map.of("frameTree", Map.of("frame", Map.of("id", FRAME))));
            case "Page.navigate" -> {
                events.accept(new CdpEvent("Fetch.requestPaused", paused(false)));
                yield new CompletableFuture<>(); // 응답을 렌더러에 넘길 때까지 이동 명령은 기다린다
            }
            case "Fetch.continueRequest" -> {
                events.accept(new CdpEvent("Fetch.requestPaused", paused(true)));
                yield done(Map.of());
            }
            case "Fetch.takeResponseBodyAsStream" -> done(Map.of("stream", "1"));
            case "IO.read" -> done(Map.of("base64Encoded", true, "eof", true,
                "data", Base64.getEncoder().encodeToString("<meta content='/상품.jpg'>".getBytes(StandardCharsets.UTF_8))));
            default -> done(Map.of());
        };
    }


    private JsonNode paused(boolean response) {
        var event = JSON.createObjectNode();
        event.put("requestId", REQUEST).put("frameId", FRAME).put("resourceType", "Document").put("networkId", "network1");
        event.putObject("request").put("url", requested).put("method", method).putObject("headers");
        if (response) {
            event.put("responseStatusCode", status);
            var headers = event.putArray("responseHeaders");
            headers.addObject().put("name", "content-type").put("value", "text/html; charset=utf-8");
            if (status == 302) {
                headers.addObject().put("name", "location").put("value", "/next");
            }
        }
        return event;
    }


    private static CompletableFuture<JsonNode> done(Map<String, ?> result) {
        return CompletableFuture.completedFuture(JSON.valueToTree(result));
    }
}
