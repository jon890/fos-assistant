package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 서버가 대신 누른 간편인증 여는 항목의 기억을 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」). */
@DisplayName("간편인증 여는 항목 기억")
class SimpleAuthEntriesTest {

    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");
    private static final String URL = "https://www.example.com/login";
    private static final SimpleAuthPlan.Target ENTRY = new SimpleAuthPlan.Target("a\n\n\n\n\n간편인증\n1", "간편인증");

    private final Clock clock = mock(Clock.class);
    private final SimpleAuthEntries entries = new SimpleAuthEntries(clock);


    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
    }


    @Test
    @DisplayName("한 탭에서는 한 번만 잡히고, 다른 탭과 다른 사용자의 같은 탭 번호는 따로 잡힌다")
    void oncePerTab() {
        assertThat(entries.reserve(7L, "T1", URL, ENTRY)).isTrue();
        assertThat(entries.reserve(7L, "T1", URL, ENTRY)).isFalse();
        assertThat(entries.reserve(7L, "T2", URL, ENTRY)).isTrue();
        assertThat(entries.reserve(8L, "T1", URL, ENTRY)).isTrue();
    }


    @Test
    @DisplayName("누르지 못해 놓으면 기억이 남지 않아 그 탭에서 다시 잡을 수 있다")
    void releaseForgets() {
        entries.reserve(7L, "T1", URL, ENTRY);

        entries.release(7L, "T1");

        assertThat(entries.opener(7L, "T1", URL)).isEmpty();
        assertThat(entries.reserve(7L, "T1", URL, ENTRY)).isTrue();
    }


    @Test
    @DisplayName("누른 항목은 그 탭의 문서 주소가 누를 때와 같을 때만 돌려주고, 조각만 다른 주소는 같은 주소로 본다")
    void openerOnlyOnSamePage() {
        entries.reserve(7L, "T1", URL, ENTRY);

        assertThat(entries.opener(7L, "T1", URL + "#simple")).contains(ENTRY);
        assertThat(entries.opener(7L, "T1", "https://www.example.com/login/simple")).isEmpty();
        assertThat(entries.opener(7L, "T2", URL)).isEmpty();
    }


    @Test
    @DisplayName("기억은 30분 뒤 사라져 그 탭에서 다시 잡을 수 있다")
    void expires() {
        entries.reserve(7L, "T1", URL, ENTRY);

        when(clock.instant()).thenReturn(NOW.plus(SimpleAuthEntries.KEPT).minusSeconds(1));
        assertThat(entries.reserve(7L, "T1", URL, ENTRY)).isFalse();

        when(clock.instant()).thenReturn(NOW.plus(SimpleAuthEntries.KEPT));
        assertThat(entries.opener(7L, "T1", URL)).isEmpty();
        assertThat(entries.reserve(7L, "T1", URL, ENTRY)).isTrue();
    }
}
