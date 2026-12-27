package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserLeftTabsTest {
    private static final Instant NOW = Instant.parse("2026-12-21T00:00:00Z");
    private static final Target TARGET = new Target(new BrowserRef("browser"));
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
        browser.markRunning(TARGET.browser(), NOW);
        when(browsers.find(any())).thenReturn(Optional.of(browser));
        when(runtime.locate(TARGET.browser())).thenReturn(true);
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


    @Test
    @DisplayName("같은 사람의 두 일이 브라우저를 하나씩 쓰면, 남긴 탭을 확인하고 주소를 읽고 닫는 일은 그 일의 브라우저에서만 한다")
    void eachWorkUsesItsOwnBrowser() {
        BrowserKey first = new BrowserKey(1L, "turn:1");
        BrowserKey second = new BrowserKey(1L, "turn:2");
        Target secondTarget = new Target(new BrowserRef("second"));
        UserBrowser firstBrowser = browsers.find(first).orElseThrow();
        UserBrowser secondBrowser = UserBrowser.seat(1L, 2, "profile-2", NOW);
        secondBrowser.beginStart(NOW);
        secondBrowser.markRunning(secondTarget.browser(), NOW);
        when(browsers.find(second)).thenReturn(Optional.of(secondBrowser));
        // 사용자 번호로 찾으면 언제나 첫 브라우저가 나온다
        when(browsers.findByUserId(1L)).thenReturn(Optional.of(firstBrowser));
        when(runtime.locate(secondTarget.browser())).thenReturn(true);
        BrowserWindow kept = new BrowserWindow("C", "", "https://second.example.org/");
        when(windows.windows(TARGET)).thenReturn(List.of(LEFT, OTHER));
        when(windows.windows(secondTarget)).thenReturn(List.of(kept, OTHER));

        assertThat(tabs.gone(first, "C", NOW)).as("첫 일의 브라우저에는 없는 탭").isTrue();
        assertThat(tabs.gone(second, "C", NOW)).as("둘째 일의 브라우저에 있는 탭").isFalse();
        assertThat(tabs.url(first, "C", NOW)).isEmpty();
        assertThat(tabs.url(second, "C", NOW)).contains(kept.url());

        tabs.close(second, "C", NOW);
        verify(windows).close(secondTarget, "C", BrowserTabControl.urlHash(kept.url()));
        verify(windows, never()).close(eq(TARGET), any(), any());
    }
}
