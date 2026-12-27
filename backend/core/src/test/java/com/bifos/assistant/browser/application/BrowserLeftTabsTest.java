package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserLeftTabsTest {
    private static final Instant NOW = Instant.parse("2026-12-21T00:00:00Z");
    private static final Target TARGET = new Target("browser", URI.create("http://browser.invalid"));
    private static final BrowserWindow LEFT = new BrowserWindow("A", "", "https://example.org/");
    private static final BrowserWindow OTHER = new BrowserWindow("B", "", "about:blank");
    private final UserBrowserRepository browsers = mock(UserBrowserRepository.class);
    private final BrowserRuntime runtime = mock(BrowserRuntime.class);
    private final BrowserWindowLink windows = mock(BrowserWindowLink.class);
    private final BrowserTabControl control = mock(BrowserTabControl.class);
    private final BrowserLeftTabs tabs = new BrowserLeftTabs(browsers, runtime, windows, control);


    @BeforeEach
    void setUp() {
        UserBrowser browser = UserBrowser.create(1L, "profile", NOW);
        browser.beginStart(NOW);
        browser.markRunning(TARGET.containerId(), NOW);
        when(browsers.findByUserId(1L)).thenReturn(Optional.of(browser));
        when(runtime.cdpAddress(TARGET.containerId())).thenReturn(Optional.of(TARGET.cdp()));
    }


    @Test
    @DisplayName("남긴 창이 마지막 하나면 닫지 않는다")
    void preservesLastWindow() {
        when(windows.windows(TARGET)).thenReturn(List.of(LEFT));
        tabs.close(browser(1L), LEFT.id(), NOW);
        verify(windows).windows(TARGET);
        verify(windows, never()).close(any(), any(), any());
    }


    @Test
    @DisplayName("닫기 직전 목록에서 읽은 현재 주소의 지문을 창 번호와 함께 보낸다")
    void closesWithCurrentHash() {
        when(windows.windows(TARGET)).thenReturn(List.of(LEFT, OTHER));
        tabs.close(browser(1L), LEFT.id(), NOW);
        verify(windows).close(TARGET, LEFT.id(), BrowserTabControl.urlHash(LEFT.url()));
    }


    @Test
    @DisplayName("창 목록을 읽지 못하면 남긴 창을 닫지 않는다")
    void skipsWhenListFails() {
        when(windows.windows(TARGET)).thenThrow(new IllegalStateException("unavailable"));
        tabs.close(browser(1L), LEFT.id(), NOW);
        verify(windows).windows(TARGET);
        verify(windows, never()).close(any(), any(), any());
    }


    @Test
    @DisplayName("조작이나 로그인이 보호하는 창은 다른 창이 남아도 닫지 않는다")
    void protectsBusyWindows() {
        when(windows.windows(TARGET)).thenReturn(List.of(LEFT, OTHER));
        when(control.blocked(eq(browser(1L)), any(), eq(List.of(LEFT, OTHER)))).thenReturn(Set.of(LEFT.id()));
        tabs.close(browser(1L), LEFT.id(), NOW);
        verify(windows, never()).close(any(), any(), any());
    }
}
