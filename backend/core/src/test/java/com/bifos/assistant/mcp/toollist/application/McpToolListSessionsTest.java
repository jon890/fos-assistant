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
    @DisplayName("도구 정의가 그대로면 서버가 다시 떠도 알리지 않는다")
    void sameDefinitionsStaySilentAfterRestart() {
        String session = sessions.open();

        assertThat(sessions.notifyChange(session, true)).isFalse();
        assertThat(restarted().notifyChange(session, true)).isFalse();
    }


    @Test
    @DisplayName("키 순서만 다른 도구 정의는 같은 정의로 본다")
    void keyOrderDoesNotCountAsChange() {
        when(catalog.tools()).thenReturn(List.of(ordered("name", "description")));
        String session = sessions.open();
        when(catalog.tools()).thenReturn(List.of(ordered("description", "name")));

        assertThat(restarted().notifyChange(session, true)).isFalse();
    }


    @Test
    @DisplayName("설명이 바뀐 새 서버는 옛 연결에 한 번 알리고, 목록을 다시 읽으면 조용하다")
    void changedDefinitionsNotifyOnceUntilRefreshed() {
        String session = sessions.open();
        define("새 설명");
        McpToolListSessions next = restarted();

        assertThat(next.notifyChange(session, false)).isTrue();
        assertThat(next.notifyChange(session, true)).as("알림을 받고 다시 읽는 요청").isFalse();
        now = now.plus(Duration.ofHours(1));
        assertThat(next.notifyChange(session, true)).isFalse();
        assertThat(next.notifyChange(next.open(), true)).as("새 정의로 맺은 연결").isFalse();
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
        String session = sessions.open();
        define("새 설명");
        assertThat(sessions.notifyChange(session, true)).isTrue();
        assertThat(sessions.notifyChange(session, true)).isFalse();

        define("옛 설명");
        assertThat(sessions.notifyChange(session, true)).isTrue();
    }


    @Test
    @DisplayName("세션이 없거나 이 서버가 만들지 않은 모양이면 알리지 않는다")
    void foreignSessionsAreIgnored() {
        assertThat(sessions.notifyChange(null, true)).isFalse();
        assertThat(sessions.notifyChange("", true)).isFalse();
        assertThat(sessions.notifyChange("s-1", true)).isFalse();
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
