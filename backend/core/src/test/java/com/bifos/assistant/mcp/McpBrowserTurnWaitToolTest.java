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
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder.Kind;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder.State;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 하위 작업이 아닌 실행이 브라우저 차례를 기다리는 도구다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」). */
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
        verify(toolSites).record(31L, "call_1", "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 2건", BrowserToolSites.OTHER);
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
    @DisplayName("사람이 쥔 동안이면 다시 부르라고 답하고 도구 줄에 카드를 마쳐 달라는 글과 사람 종류를 적는다")
    void humanAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));

        Map<String, Object> result = tool.await(caller);

        assertThat(text(result)).contains("\"status\":\"waiting\"");
        verify(toolSites).record(31L, "call_1", "먼저 뜬 카드를 마치시면 이어 할게요", BrowserToolSites.HUMAN);
    }


    @Test
    @DisplayName("같은 대화의 앞 카드로 막혔으면 기다리지 말고 끝내며 다시 말해 달라고 안내하고, 이어 한다고 약속하지 않는다")
    void earlierCardAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.EARLIER_CARD, 0));

        Map<String, Object> result = tool.await(caller);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("다시 말해 달라", "짧게 끝낸다").doesNotContain("이어 한다", "이어 간다");
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = BrowserTurnReason.class, names = "GRANTED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("차례가 오지 않은 답은 까닭이 무엇이든 지금 브라우저를 쓰는 일을 함께 싣는다")
    void refusedAnswerCarriesHolder(BrowserTurnReason reason) {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(reason, 0));
        when(turns.holder(caller.originExecution()))
            .thenReturn(Optional.of(new BrowserHolder(Kind.CARD, "쇼핑몰 로그인", State.AWAITING_USER, "/chat/c1", null)));

        assertThat(text(tool.await(caller))).contains("\"holder\":{\"kind\":\"card\",\"name\":\"쇼핑몰 로그인\",\"state\":\"awaiting_user\",\"link\":\"/chat/c1\"}",
            "끝내거나 그만두면 풀린다");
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
