package com.bifos.assistant.browser.runcard.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.runcard.application.dto.RunCard;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 브라우저 카드의 탭과 그림이 요청자 본인의 그 브라우저일 때만 나오는지 본다(chat-service-connection 설계의 「PR5 브라우저 카드」). */
class BrowserRunFramesTest {

    private static final long OWNER = 7L;
    private static final URI CDP = URI.create("http://cdp.invalid");

    private final BrowserRunTabs runTabs = new BrowserRunTabs(FakeRunCards.allRunning(), Clock.systemUTC());
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final CdpTargets targets = mock(CdpTargets.class);
    private final CdpConnector connector = mock(CdpConnector.class);
    private final BrowserUsage usage = mock(BrowserUsage.class);
    private final BrowserRunFrames frames = new BrowserRunFrames(runTabs, tabs, targets, connector, usage);


    @Test
    @DisplayName("적은 브라우저가 지금 요청자의 브라우저면 켜진 카드를 주고, 다시 만들어진 다른 브라우저면 꺼진 카드이고 그림이 없다")
    void onlyOwnBrowser() {
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser(11L), CDP)));
        frames.record(OWNER, 50L, "T1", "news.example.com");
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, false));

        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser(12L), CDP)));
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", false, false));
        assertThat(frames.frame(OWNER, 50L)).isEmpty();
        verify(usage, never()).open(any());
    }


    @Test
    @DisplayName("실행이 화면을 적은 뒤 화면이 다른 일에 넘어가면 카드가 changed 이고 그림을 찍지 않으며, 넘어가지 않았으면 changed 가 아니다")
    void changedAfterScreenPassed() {
        UserBrowser browser = browser(11L);
        ReflectionTestUtils.setField(browser, "startedAt", Instant.now().minusSeconds(600));
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        frames.record(OWNER, 50L, "T1", "news.example.com");
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, false));

        ReflectionTestUtils.setField(browser, "screenPassedAt", Instant.now().plusSeconds(60));

        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, true));
        assertThat(frames.frame(OWNER, 50L)).isEmpty();
        verify(usage, never()).open(any());
    }


    @Test
    @DisplayName("실행이 화면을 적은 뒤 브라우저가 다시 켜지면 카드가 changed 다")
    void changedAfterRestart() {
        UserBrowser browser = browser(11L);
        ReflectionTestUtils.setField(browser, "startedAt", Instant.now().minusSeconds(600));
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        frames.record(OWNER, 50L, "T1", "news.example.com");

        ReflectionTestUtils.setField(browser, "startedAt", Instant.now().plusSeconds(60));

        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, true));
    }


    @Test
    @DisplayName("브라우저가 꺼져 있으면 적지 않고, 브라우저를 읽다 실패해도 도구로 예외를 던지지 않는다")
    void recordQuietly() {
        when(tabs.running(OWNER)).thenReturn(Optional.empty());
        frames.record(OWNER, 50L, "T1", null);
        assertThat(frames.card(OWNER, 50L)).isEmpty();

        when(tabs.running(OWNER)).thenThrow(new IllegalStateException("down"));
        frames.record(OWNER, 51L, "T1", null);
        assertThat(runTabs.find(51L)).isEmpty();
    }


    @Test
    @DisplayName("넓은 브라우저 화면은 폭 960 으로 줄여 찍고, 그보다 좁은 화면은 줄이지 않고 그대로 찍는다")
    void frameWidthCappedAt960() {
        assertThat(captureScale(1280)).isEqualTo(0.75);
        assertThat(captureScale(1920)).isEqualTo(0.5);
        assertThat(captureScale(800)).isEqualTo(1.0);
    }


    /** 화면 폭이 {@code width} 인 탭의 그림을 찍게 하고, 찍기 명령에 넘긴 배율을 돌려준다. */
    @SuppressWarnings("unchecked")
    private double captureScale(double width) {
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser(11L), CDP)));
        frames.record(OWNER, 60L, "T1", null);
        when(targets.list(CDP)).thenReturn(List.of(new CdpTarget("T1", "글", "https://example.com/")));
        CdpConnection connection = mock(CdpConnection.class);
        when(connector.connect(eq(CDP), eq("T1"), any(), any())).thenReturn(connection);
        ObjectNode viewport = JsonNodeFactory.instance.objectNode();
        viewport.putObject("cssVisualViewport").put("clientWidth", width).put("clientHeight", 720.0).put("pageX", 0.0).put("pageY", 0.0);
        when(connection.send(eq("Page.getLayoutMetrics"), any())).thenReturn(CompletableFuture.completedFuture(viewport));
        ObjectNode shot = JsonNodeFactory.instance.objectNode().put("data", Base64.getEncoder().encodeToString(new byte[] {1}));
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        when(connection.send(eq("Page.captureScreenshot"), params.capture())).thenReturn(CompletableFuture.completedFuture(shot));

        assertThat(frames.frame(OWNER, 60L)).hasValueSatisfying(bytes -> assertThat(bytes).containsExactly(1));
        return (double)((Map<String, Object>)params.getValue().get("clip")).get("scale");
    }


    private static UserBrowser browser(Long id) {
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-02T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", id);
        return browser;
    }
}
