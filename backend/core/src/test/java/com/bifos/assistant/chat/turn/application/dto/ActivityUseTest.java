package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ActivityUseTest {
    private static final Instant T0 = Instant.parse("2026-11-20T00:00:00Z");


    @Test
    @DisplayName("트리의 도구와 도우미를 처음 쓴 차례로 한 번씩 담는다")
    void ordersFirstUseAcrossTree() {
        AgentExecution root = execution(1L);
        AgentExecution child = execution(2L);
        Map<Long, List<ExecutionEvent>> events = Map.of(
            1L, List.of(
                tool(1L, 1, "web_search", 0),
                tool(1L, 2, "web_search", 1),
                tool(1L, 3, "web_extract", 5),
                tool(1L, 4, "web_search", 6)),
            2L, List.of(tool(2L, 1, "mcp__gmail__get_message", 3)));

        assertThat(ActivityUse.firstUses(1L, List.of(root, child), events))
            .extracting(ActivityUse::kind, ActivityUse::toolName)
            .containsExactly(
                tuple(ActivityUse.TOOL, "web_search"),
                tuple(ActivityUse.SUBAGENT, null),
                tuple(ActivityUse.TOOL, "mcp__gmail__get_message"),
                tuple(ActivityUse.TOOL, "web_extract"));
    }


    @Test
    @DisplayName("「내 브라우저」 도구는 끝 사건이 적은 마지막 사이트를 담고, 다른 도구의 detail 은 담지 않는다")
    void keepsLastBrowserSite() {
        Map<Long, List<ExecutionEvent>> events = Map.of(1L, List.of(
            tool(1L, 1, "mcp__fos__browser_page_read", 0),
            completed(1L, 2, "mcp__fos__browser_page_read", 1, "a.example.com"),
            completed(1L, 3, "web_extract", 2, "검색어"),
            completed(1L, 4, "mcp__fos__browser_page_read", 3, "b.example.com")));

        assertThat(ActivityUse.firstUses(1L, List.of(execution(1L)), events))
            .extracting(ActivityUse::toolName, ActivityUse::site)
            .containsExactly(tuple("mcp__fos__browser_page_read", "b.example.com"), tuple("web_extract", null));
    }


    @Test
    @DisplayName("사이트는 도구 종류를 가로질러 마지막으로 다룬 것 하나만 남기고, 다리 도구 줄은 실제로 부른 이름이다")
    void keepsOnlyLatestSiteAndCalledName() {
        ExecutionEvent bridged = completed(1L, 4, "tool_call", 3, "b.example.com");
        bridged.recordCalledTool("mcp__fos__browser_tab_open");
        Map<Long, List<ExecutionEvent>> events = Map.of(1L, List.of(
            completed(1L, 1, "mcp__fos__browser_tab_open", 0, "a.example.com"),
            completed(1L, 2, "mcp__fos__browser_page_read", 1, "a.example.com"),
            completed(1L, 3, "mcp__fos__browser_tab_open", 2, "c.example.com"),
            bridged));

        assertThat(ActivityUse.firstUses(1L, List.of(execution(1L)), events))
            .extracting(ActivityUse::toolName, ActivityUse::site)
            .containsExactly(tuple("mcp__fos__browser_tab_open", "b.example.com"), tuple("mcp__fos__browser_page_read", null));
    }


    @Test
    @DisplayName("남긴 탭 줄은 사이트만 보이고 탭 번호를 따로 담아, 뒤에 다른 사이트를 다뤄도 탭 번호는 남는다")
    void keepsKeptTabId() {
        Map<Long, List<ExecutionEvent>> events = Map.of(1L, List.of(
            completed(1L, 1, "mcp__fos__browser_tab_keep", 0, "TAB7 map.naver.com"),
            completed(1L, 2, "mcp__fos__browser_page_read", 1, "b.example.com")));

        assertThat(ActivityUse.firstUses(1L, List.of(execution(1L)), events))
            .extracting(ActivityUse::toolName, ActivityUse::site, ActivityUse::tabId)
            .containsExactly(tuple("mcp__fos__browser_tab_keep", null, "TAB7"), tuple("mcp__fos__browser_page_read", "b.example.com", null));
        assertThat(ActivityUse.firstUses(1L, List.of(execution(1L)), Map.of(1L, List.of(events.get(1L).getFirst()))))
            .extracting(ActivityUse::site).containsExactly("map.naver.com");
    }


    private static ExecutionEvent completed(Long executionId, int sequence, String name, int seconds, String detail) {
        return ExecutionEvent.builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName(name)
            .detail(detail)
            .occurredAt(T0.plusSeconds(seconds))
            .build();
    }


    private static AgentExecution execution(Long id) {
        AgentExecution execution = AgentExecution.builder().build();
        ReflectionTestUtils.setField(execution, "id", id);
        return execution;
    }


    private static ExecutionEvent tool(Long executionId, int sequence, String name, int seconds) {
        return ExecutionEvent.builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.TOOL_STARTED)
            .toolName(name)
            .occurredAt(T0.plusSeconds(seconds))
            .build();
    }
}
