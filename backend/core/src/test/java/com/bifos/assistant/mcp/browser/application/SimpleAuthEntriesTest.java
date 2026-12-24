package com.bifos.assistant.mcp.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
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
        assertThat(entries.reserve(browser(7L), "T1", URL, ENTRY)).isTrue();
        assertThat(entries.reserve(browser(7L), "T1", URL, ENTRY)).isFalse();
        assertThat(entries.reserve(browser(7L), "T2", URL, ENTRY)).isTrue();
        assertThat(entries.reserve(browser(8L), "T1", URL, ENTRY)).isTrue();
    }


    @Test
    @DisplayName("같은 사용자의 다음 turn 이 같은 탭에서 다시 잡으려 하면 거절하고, 앞 turn 이 열었다고 확정한 항목은 돌려준다")
    void sharedAcrossWorksOfSameUser() {
        entries.reserve(browser(7L, "turn:1"), "T1", URL, ENTRY);
        entries.confirm(browser(7L, "turn:1"), "T1");

        assertThat(entries.reserve(browser(7L, "turn:2"), "T1", URL, ENTRY)).isFalse();
        assertThat(entries.opener(browser(7L, "turn:2"), "T1", URL)).contains(ENTRY);
    }


    @Test
    @DisplayName("누르지 못해 놓으면 기억이 남지 않아 그 탭에서 다시 잡을 수 있다")
    void releaseForgets() {
        entries.reserve(browser(7L), "T1", URL, ENTRY);

        entries.release(browser(7L), "T1");

        assertThat(entries.opener(browser(7L), "T1", URL)).isEmpty();
        assertThat(entries.reserve(browser(7L), "T1", URL, ENTRY)).isTrue();
    }


    @Test
    @DisplayName("잡아 두기만 한 항목은 인증 탭에서 다시 누를 항목으로 돌려주지 않고, 눌러서 열렸다고 확정한 뒤에만 돌려준다")
    void openerOnlyAfterConfirm() {
        entries.reserve(browser(7L), "T1", URL, ENTRY);
        assertThat(entries.opener(browser(7L), "T1", URL)).isEmpty();

        entries.confirm(browser(7L), "T1");

        assertThat(entries.opener(browser(7L), "T1", URL)).contains(ENTRY);
        assertThat(entries.reserve(browser(7L), "T1", URL, ENTRY)).as("확정해도 그 탭에서 다시 잡히지 않는다").isFalse();
    }


    @Test
    @DisplayName("누른 항목은 그 탭의 문서 주소가 누를 때와 같을 때만 돌려주고, 조각만 다른 주소는 같은 주소로 본다")
    void openerOnlyOnSamePage() {
        entries.reserve(browser(7L), "T1", URL, ENTRY);
        entries.confirm(browser(7L), "T1");

        assertThat(entries.opener(browser(7L), "T1", URL + "#simple")).contains(ENTRY);
        assertThat(entries.opener(browser(7L), "T1", "https://www.example.com/login/simple")).isEmpty();
        assertThat(entries.opener(browser(7L), "T2", URL)).isEmpty();
    }


    @Test
    @DisplayName("기억은 30분 뒤 사라져 그 탭에서 다시 잡을 수 있다")
    void expires() {
        entries.reserve(browser(7L), "T1", URL, ENTRY);

        when(clock.instant()).thenReturn(NOW.plus(SimpleAuthEntries.KEPT).minusSeconds(1));
        assertThat(entries.reserve(browser(7L), "T1", URL, ENTRY)).isFalse();

        when(clock.instant()).thenReturn(NOW.plus(SimpleAuthEntries.KEPT));
        assertThat(entries.opener(browser(7L), "T1", URL)).isEmpty();
        assertThat(entries.reserve(browser(7L), "T1", URL, ENTRY)).isTrue();
    }
}
