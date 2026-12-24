package com.bifos.assistant.browser.runcard.application;

import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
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
import com.bifos.assistant.browser.domain.BrowserWindowLink;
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
    private static final BrowserKey KEY = BrowserKeys.browser(OWNER);
    private static final URI CDP = URI.create("http://cdp.invalid");

    private final BrowserRunTabs runTabs = new BrowserRunTabs(FakeRunCards.allRunning(), Clock.systemUTC());
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserWindowLink targets = mock(BrowserWindowLink.class);
    private final BrowserUsage usage = mock(BrowserUsage.class);
    private final BrowserRunFrames frames = new BrowserRunFrames(runTabs, tabs, targets, usage);


    @Test
    @DisplayName("적은 브라우저가 지금 요청자의 브라우저면 켜진 카드를 주고, 다시 만들어진 다른 브라우저면 꺼진 카드이고 그림이 없다")
    void onlyOwnBrowser() {
        when(tabs.running(KEY)).thenReturn(Optional.of(new RunningBrowser(browser(11L), CDP)));
        frames.record(KEY, 50L, "T1", "news.example.com");
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, false));

        when(tabs.running(KEY)).thenReturn(Optional.of(new RunningBrowser(browser(12L), CDP)));
        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", false, false));
        assertThat(frames.frame(OWNER, 50L)).isEmpty();
        verify(usage, never()).open(any());
    }


    @Test
    @DisplayName("같은 실행이 맡긴 하위 작업이 화면을 다뤘으면 그 하위 작업의 브라우저를 보이고, 다른 사용자에게는 카드도 그림도 주지 않는다")
    void showsBrowserOfTheWorkThatUsedIt() {
        BrowserKey subtask = BrowserKeys.browser(OWNER, "subtask:3");
        when(tabs.running(subtask)).thenReturn(Optional.of(new RunningBrowser(browser(13L), CDP)));
        frames.record(subtask, 50L, "T1", "news.example.com");

        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, false));
        verify(tabs, never()).running(KEY);
        assertThat(frames.card(8L, 50L)).isEmpty();
        assertThat(frames.frame(8L, 50L)).isEmpty();
        verify(usage, never()).open(any());
    }


    @Test
    @DisplayName("실행이 화면을 적은 뒤 화면이 다른 일에 넘어가면 카드가 changed 이고 그림을 찍지 않으며, 넘어가지 않았으면 changed 가 아니다")
    void changedAfterScreenPassed() {
        UserBrowser browser = browser(11L);
        ReflectionTestUtils.setField(browser, "startedAt", Instant.now().minusSeconds(600));
        when(tabs.running(KEY)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        frames.record(KEY, 50L, "T1", "news.example.com");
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
        when(tabs.running(KEY)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        frames.record(KEY, 50L, "T1", "news.example.com");

        ReflectionTestUtils.setField(browser, "startedAt", Instant.now().plusSeconds(60));

        assertThat(frames.card(OWNER, 50L)).contains(new RunCard("news.example.com", true, true));
    }


    @Test
    @DisplayName("브라우저가 꺼져 있으면 적지 않고, 브라우저를 읽다 실패해도 도구로 예외를 던지지 않는다")
    void recordQuietly() {
        when(tabs.running(KEY)).thenReturn(Optional.empty());
        frames.record(KEY, 50L, "T1", null);
        assertThat(frames.card(OWNER, 50L)).isEmpty();

        when(tabs.running(KEY)).thenThrow(new IllegalStateException("down"));
        frames.record(KEY, 51L, "T1", null);
        assertThat(runTabs.find(51L)).isEmpty();
    }


    @Test
    @DisplayName("그림을 받는 동안 같은 브라우저의 다음 요청은 건너뛰고 실패 뒤에는 다시 찍는다")
    void skipsOverlappingFrames() {
        when(tabs.running(KEY)).thenReturn(Optional.of(new RunningBrowser(browser(11L), CDP)));
        frames.record(KEY, 60L, "T1", null);
        when(targets.frame(any(), eq("T1"))).thenAnswer(invocation -> {
            assertThat(frames.frame(OWNER, 60L)).isEmpty();
            throw new IllegalStateException("timeout");
        }).thenReturn(new byte[] {1});
        assertThat(frames.frame(OWNER, 60L)).isEmpty();
        assertThat(frames.frame(OWNER, 60L)).hasValueSatisfying(bytes -> assertThat(bytes).containsExactly(1));
    }


    @Test
    @DisplayName("그림을 받는 사이 브라우저가 꺼지면 그림을 버린다")
    void dropsLateFrames() {
        when(tabs.running(KEY)).thenReturn(Optional.of(new RunningBrowser(browser(11L), CDP)));
        frames.record(KEY, 60L, "T1", null);
        when(targets.frame(any(), eq("T1"))).thenAnswer(invocation -> {
            when(tabs.running(KEY)).thenReturn(Optional.empty());
            return new byte[] {1};
        });
        assertThat(frames.frame(OWNER, 60L)).isEmpty();
    }


    private static UserBrowser browser(Long id) {
        UserBrowser browser = UserBrowser.seat(OWNER, 1, "p7", Instant.parse("2026-12-02T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", id);
        return browser;
    }
}
