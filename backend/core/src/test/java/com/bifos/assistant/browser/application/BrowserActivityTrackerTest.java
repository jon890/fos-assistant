package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserActivityTrackerTest {

    private static final Instant STARTED = Instant.parse("2026-12-27T00:00:00Z");
    private static final Instant NOW = STARTED.plus(Duration.ofMinutes(5));


    @Test
    @DisplayName("같은 사람의 두 일이 브라우저를 하나씩 쓰면, 한 일의 활동은 그 일의 브라우저에만 적고 다른 일의 기록을 거르지 않는다")
    void eachWorkTouchesItsOwnBrowser() {
        UserBrowserRepository browsers = mock(UserBrowserRepository.class);
        BrowserKey first = new BrowserKey(1L, "turn:1");
        BrowserKey second = new BrowserKey(1L, "turn:2");
        UserBrowser firstBrowser = running("first");
        UserBrowser secondBrowser = running("second");
        when(browsers.find(first)).thenReturn(Optional.of(firstBrowser));
        when(browsers.find(second)).thenReturn(Optional.of(secondBrowser));
        // 사용자 번호로 찾으면 언제나 첫 브라우저가 나온다
        when(browsers.findByUserIdAndSeatNo(1L, 1)).thenReturn(Optional.of(firstBrowser));
        BrowserActivityTracker tracker = new BrowserActivityTracker(browsers, Clock.fixed(NOW, ZoneOffset.UTC));

        tracker.touch(second);
        assertThat(secondBrowser.lastActiveAt()).isEqualTo(NOW);
        assertThat(firstBrowser.lastActiveAt()).as("쓰지 않은 브라우저").isEqualTo(STARTED);

        tracker.touch(first);
        assertThat(firstBrowser.lastActiveAt()).isEqualTo(NOW);
    }


    private static UserBrowser running(String container) {
        UserBrowser browser = UserBrowser.create(1L, "profile-" + container, STARTED);
        browser.beginStart(STARTED);
        browser.markRunning(new BrowserRef(container), STARTED);
        return browser;
    }
}
