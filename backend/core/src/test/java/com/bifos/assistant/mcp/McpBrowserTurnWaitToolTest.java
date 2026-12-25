package com.bifos.assistant.mcp;

import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 하위 작업이 아닌 실행이 브라우저 차례를 기다리는 도구다(docs/features/browser/browser-per-subtask/flow.md 의 「자리와 대기」). */
class McpBrowserTurnWaitToolTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
    private final BrowserToolSites toolSites = mock(BrowserToolSites.class);
    private final McpBrowserTurnWaitTool tool = new McpBrowserTurnWaitTool(turns, toolSites, TestBrowserScopes.none());


    @Test
    @DisplayName("차례가 오면 granted 로 답하고 도구 줄에 건수를 적지 않는다")
    void grantedAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.GRANTED);

        Map<String, Object> result = tool.await(caller);

        assertThat(text(result)).contains("\"status\":\"granted\"");
        verify(toolSites, never()).record(any(), any(), any());
    }


    @Test
    @DisplayName("상한까지 차례가 오지 않으면 앞에 선 수와 함께 다시 부르라고 답하고 도구 줄에 기다림 글과 다른 작업 종류를 적는다")
    void waitingAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 2));

        Map<String, Object> result = tool.await(caller);

        assertThat(text(result)).contains("\"status\":\"waiting\"", "\"ahead\":2", "다시 부른다");
        verify(toolSites).record(31L, "call_1", "브라우저가 비기를 기다리고 있어요 · 앞에 2건", BrowserToolSites.OTHER);
    }


    @Test
    @DisplayName("너무 오래 기다려 포기하면 gave_up 실패로 답하고 브라우저를 다시 부르지 말라고 안내한다")
    void gaveUpAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0));

        Map<String, Object> result = tool.await(caller);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("\"status\":\"gave_up\"", "다시 말씀해 주시면");
        verify(toolSites).record(31L, "call_1", "브라우저를 오래 쓸 수 없어 멈췄어요", BrowserToolSites.GAVE_UP);
    }


    @Test
    @DisplayName("이 답이 띄운 카드가 열려 있으면 기다리지 말고 끝내며, 하지 못한 일이 있으면 카드를 마치면 이어 한다고 알리게 한다")
    void handedAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0));

        Map<String, Object> result = tool.await(caller);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("짧게 끝낸다", "카드를 마치면 이어 한다");
    }


    @Test
    @DisplayName("맡긴 하위 작업은 기다리지 않고 멈추라는 실패로 답한다")
    void subtaskDoesNotWait() {
        McpCaller caller = caller(5L);

        Map<String, Object> result = tool.await(caller);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("subtask");
        verify(turns, never()).await(any());
    }


    private static McpCaller caller(Long subtaskId) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(origin.subtaskId()).thenReturn(subtaskId);
        return new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        return ((List<Map<String, Object>>)result.get("content")).get(0).get("text").toString();
    }
}
