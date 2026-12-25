package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Document;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Done;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Refused;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Unreachable;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BrowserHtmlReadTest {

    private static final URI CDP = URI.create("http://browser.example.com");
    private static final URI URL = URI.create("https://shop.example.com/item");
    private static final List<OwnedSite> OWNED = List.of(new OwnedSite("owned.example.com", "shop"));

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserOwnership humans = mock(BrowserOwnership.class);
    private final BrowserLoginHold login = mock(BrowserLoginHold.class);
    private final FakeBrowserScreens service = new FakeBrowserScreens(List::of, tab -> null, Map::of, url -> null);
    private final BrowserHtmlRead subject = new BrowserHtmlRead(tabs, humans, login, new BrowserUsage(), service);
    private RunningBrowser running;


    @BeforeEach
    void setUp() {
        UserBrowser browser = mock(UserBrowser.class);
        when(browser.id()).thenReturn(15L);
        when(browser.containerId()).thenReturn("container");
        running = new RunningBrowser(browser, CDP);
    }


    @Test
    @DisplayName("문서 한 건은 서비스 요청 한 번으로 읽고 받은 본문과 상태를 그대로 돌려준다")
    void readsDocumentInOneRequest() {
        service.document = url -> new Done<>(new Document(url, 200, null, "<meta content='/상품.jpg'>".getBytes(StandardCharsets.UTF_8), "text/html"));

        BrowserHtmlResponse result = subject.readInService(running, URL, OWNED);

        assertThat(result.url()).isEqualTo(URL.toString());
        assertThat(result.status()).isEqualTo(200);
        assertThat(new String(result.html(), StandardCharsets.UTF_8)).isEqualTo("<meta content='/상품.jpg'>");
        assertThat(service.calls).containsExactly("document.read");
        assertThat(service.documents).containsExactly(URL.toString());
    }


    @Test
    @DisplayName("이동 응답은 Location만 돌려주고 본문은 없다")
    void returnsRedirectWithoutFollowing() {
        service.document = url -> new Done<>(new Document(url, 302, "/next", null, null));

        BrowserHtmlResponse result = subject.readInService(running, URL, OWNED);

        assertThat(result.status()).isEqualTo(302);
        assertThat(result.location()).isEqualTo("/next");
        assertThat(result.html()).isNull();
    }


    @Test
    @DisplayName("서비스가 요청한 주소와 다른 주소의 문서를 돌려주면 결과를 주지 않고 차단으로 답한다")
    void refusesAnotherAddress() {
        service.document = url -> new Done<>(new Document("https://other.example.com/", 200, null, new byte[0], "text/html"));

        assertThat(subject.readInService(running, URL, OWNED).outcome()).isEqualTo("blocked");
    }


    @ParameterizedTest(name = "{0} 은 {1}")
    @CsvSource({"blocked_site,blocked", "owned_site,blocked", "page_changed,failed", "too_large,failed", "timeout,failed"})
    @DisplayName("서비스의 거절은 내부 주소와 맡는 사이트만 차단이고 나머지는 읽기 실패다")
    void mapsRefusal(String code, String outcome) {
        service.answer = new Refused<Document>(code, "", "", "");

        assertThat(subject.readInService(running, URL, OWNED).outcome()).isEqualTo(outcome);
    }


    @Test
    @DisplayName("서비스에 닿지 못하면 읽기 실패다")
    void failsWhenServiceIsDown() {
        service.answer = new Unreachable<Document>();

        assertThat(subject.readInService(running, URL, OWNED).outcome()).isEqualTo("failed");
    }


    @Test
    @DisplayName("꺼진 브라우저와 사용자가 쥔 브라우저, 공개 HTTPS가 아닌 주소는 서비스에 요청을 보내지 않는다")
    void skipsStoppedHeldAndInvalid() {
        assertThat(subject.read(browser(7L), URL.toString(), OWNED).outcome()).isEqualTo("unavailable");
        when(tabs.running(browser(7L))).thenReturn(Optional.of(running));
        when(humans.human(browser(7L))).thenReturn(true, false);
        assertThat(subject.read(browser(7L), URL.toString(), OWNED).outcome()).isEqualTo("unavailable");
        assertThat(subject.read(browser(7L), "http://shop.example.com/item", OWNED).outcome()).isEqualTo("blocked");
        assertThat(service.calls).isEmpty();
    }


    @Test
    @DisplayName("로그인 잠금이 걸린 브라우저에서는 서비스에 요청을 보내지 않는다")
    void skipsLoginHold() {
        when(tabs.running(browser(7L))).thenReturn(Optional.of(running));
        when(login.held(browser(7L))).thenReturn(true);
        assertThat(subject.read(browser(7L), URL.toString(), OWNED).outcome()).isEqualTo("unavailable");
        assertThat(service.calls).isEmpty();
    }
}
