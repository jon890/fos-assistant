package com.bifos.assistant.mcp.toollist.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpToolCatalog;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpToolListSessionsTest {

    private final McpToolCatalog catalog = mock(McpToolCatalog.class);
    private final Clock clock = mock(Clock.class);
    private Instant now = Instant.parse("2026-12-24T00:00:00Z");
    private McpToolListSessions sessions;


    @BeforeEach
    void setUp() {
        when(clock.instant()).thenAnswer(call -> now);
        define("옛 설명");
        sessions = restarted();
    }


    @Test
    @DisplayName("서버가 내려간 사이 다시 연결한 Hermes 는 옛 정의를 지키므로, 새 정의로 맺은 연결에도 알린다")
    void reconnectAfterDefinitionChangeIsNotified() {
        sessions.open();
        define("새 설명");
        McpToolListSessions next = restarted();
        String reconnected = next.open();

        assertThat(next.notifyChange(reconnected, true)).as("다시 연결하며 읽는 목록").isFalse();
        assertThat(next.notifyChange(reconnected, false)).as("그다음 요청").isTrue();
        assertThat(next.notifyChange(reconnected, true)).as("알림을 받고 다시 읽는 요청").isFalse();
    }


    @Test
    @DisplayName("연결마다 한 번 알리고, 목록을 다시 읽은 뒤에는 조용하다")
    void everyConnectionIsNotifiedOnce() {
        String session = connected();

        assertThat(sessions.notifyChange(session, true)).as("연결한 뒤 첫 keepalive").isTrue();
        assertThat(sessions.notifyChange(session, true)).as("알림을 받고 다시 읽는 요청").isFalse();
        now = now.plus(Duration.ofHours(1));
        assertThat(sessions.notifyChange(session, true)).as("keepalive").isFalse();
        assertThat(sessions.notifyChange(session, false)).as("도구 호출").isFalse();
        assertThat(sessions.notifyChange(connected(), true)).as("다른 연결").isTrue();
    }


    @Test
    @DisplayName("다시 뜬 서버는 끊기지 않은 연결에도 한 번 알린다")
    void survivingConnectionIsNotifiedAfterRestart() {
        String session = sessions.open();
        define("새 설명");
        McpToolListSessions next = restarted();

        assertThat(next.notifyChange(session, false)).isTrue();
        assertThat(next.notifyChange(session, true)).isFalse();
        assertThat(next.notifyChange(session, false)).isFalse();
    }


    @Test
    @DisplayName("키 순서만 다른 도구 정의는 같은 정의로 본다")
    void keyOrderDoesNotCountAsChange() {
        when(catalog.tools()).thenReturn(List.of(ordered("name", "description")));
        String session = refreshed();
        when(catalog.tools()).thenReturn(List.of(ordered("description", "name")));

        assertThat(sessions.notifyChange(session, true)).isFalse();
    }


    @Test
    @DisplayName("알린 뒤 목록을 다시 읽지 않은 연결에는 기다린 뒤 다시 알린다")
    void lostNoticeIsSentAgain() {
        String session = sessions.open();
        define("새 설명");
        McpToolListSessions next = restarted();
        assertThat(next.notifyChange(session, false)).isTrue();

        now = now.plus(McpToolListSessions.REFRESH_WAIT).minusSeconds(1);
        assertThat(next.notifyChange(session, false)).isFalse();
        now = now.plusSeconds(1);
        assertThat(next.notifyChange(session, true)).isTrue();
    }


    @Test
    @DisplayName("떠 있는 동안 정의가 다시 바뀌면 처음 정의로 돌아가도 알린다")
    void everyLaterChangeNotifies() {
        String session = refreshed();
        define("새 설명");
        assertThat(sessions.notifyChange(session, true)).isTrue();
        assertThat(sessions.notifyChange(session, true)).isFalse();

        define("옛 설명");
        assertThat(sessions.notifyChange(session, true)).isTrue();
    }


    @Test
    @DisplayName("기억하는 연결이 상한을 넘으면 가장 오래 쓰지 않은 연결부터 잊고, 잊은 연결에는 한 번 더 알린다")
    void oldestConnectionIsForgottenOverTheLimit() {
        String oldest = refreshed();
        String next = refreshed();
        for (int i = 0; i < McpToolListSessions.MAX_REMEMBERED - 1; i++) {
            sessions.open();
        }

        assertThat(sessions.notifyChange(next, false)).as("상한 안의 연결").isFalse();
        assertThat(sessions.notifyChange(oldest, false)).as("상한을 넘어 잊은 연결").isTrue();
    }


    @Test
    @DisplayName("세션이 없거나 이 서버가 만들지 않은 모양이면 알리지 않는다")
    void foreignSessionsAreIgnored() {
        assertThat(sessions.notifyChange(null, true)).isFalse();
        assertThat(sessions.notifyChange("", true)).isFalse();
        assertThat(sessions.notifyChange("s-1", true)).isFalse();
    }


    /** 연결하며 목록을 읽은 연결이다. 아직 알림을 받지 않았다. */
    private String connected() {
        String session = sessions.open();
        sessions.notifyChange(session, true);
        return session;
    }


    /** 연결한 뒤 알림을 받아 목록을 다시 읽은 연결이다. */
    private String refreshed() {
        String session = connected();
        sessions.notifyChange(session, true);
        sessions.notifyChange(session, true);
        return session;
    }


    private McpToolListSessions restarted() {
        return new McpToolListSessions(catalog, clock);
    }


    private void define(String description) {
        when(catalog.tools()).thenReturn(List.of(Map.of("name", "memory_read", "description", description)));
    }


    private static Map<String, Object> ordered(String first, String second) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put(first, "값");
        tool.put(second, "값");
        return tool;
    }
}
