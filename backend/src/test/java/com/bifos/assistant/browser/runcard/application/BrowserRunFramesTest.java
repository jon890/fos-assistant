package com.bifos.assistant.browser.runcard.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.runcard.application.dto.RunCard;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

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
    @DisplayName("적은 브라우저가 지금 요청자의 브라우저면 탭을 주고, 다시 만들어진 다른 브라우저면 탭도 그림도 없다")
    void onlyOwnBrowser() {
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser(11L), CDP)));
        frames.record(OWNER, 50L, "T1", "news.example.com");
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("T1", "news.example.com", true));

        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser(12L), CDP)));
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("T1", "news.example.com", false));
        assertThat(frames.frame(OWNER, 50L)).isEmpty();
        verify(usage, never()).open(any());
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


    private static UserBrowser browser(Long id) {
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-02T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", id);
        return browser;
    }
}
