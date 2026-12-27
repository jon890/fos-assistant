package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

/** 첫 자리의 화면만 다른 일에 넘어간 사용자다. */
class BrowserScreenLifecycleTest {

    private static final Long USER = 7L;
    private static final Instant PREPARED = Instant.parse("2026-12-05T00:00:00Z");
    private final UserBrowserRepository browsers = mock(UserBrowserRepository.class);
    private final BrowserScreenLifecycle lifecycle = new BrowserScreenLifecycle(browsers, null, null, null, null, mock(ApplicationContext.class), null,
        null, null);


    @BeforeEach
    void setUp() {
        UserBrowser passed = UserBrowser.seat(USER, 1, "p1", PREPARED);
        ReflectionTestUtils.setField(passed, "screenPassedAt", PREPARED.plusSeconds(60));
        when(browsers.findByUserIdOrderBySeatNoAsc(USER)).thenReturn(List.of(passed, UserBrowser.seat(USER, 2, "p2", PREPARED)));
    }


    @Test
    @DisplayName("자리를 다른 일에 내준 뒤 돌아온 일에는 화면을 다시 확인하라고 안내한다")
    void tellsWorkThatLostItsSeat() {
        assertThat(lifecycle.resumeNote(USER, Optional.empty(), PREPARED)).get().asString().contains("지금 화면을 다시 확인해야 해요");
    }


    @Test
    @DisplayName("다른 브라우저의 화면만 넘어갔으면 자기 자리를 지킨 일에는 안내하지 않는다")
    void keepsQuietWhenOwnScreenIsUntouched() {
        assertThat(lifecycle.resumeNote(USER, Optional.of(new BrowserSeat(USER, 2)), PREPARED)).isEmpty();
        assertThat(lifecycle.resumeNote(USER, Optional.of(new BrowserSeat(USER, 1)), PREPARED)).isPresent();
    }
}
