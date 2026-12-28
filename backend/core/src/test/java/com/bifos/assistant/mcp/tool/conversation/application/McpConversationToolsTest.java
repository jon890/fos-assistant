package com.bifos.assistant.mcp.tool.conversation.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationSearchArguments;
import com.bifos.assistant.chat.search.application.service.PastConversationReader;
import com.bifos.assistant.chat.search.application.service.PastConversationSearch;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.conversation.application.port.UserTaskRuns;
import com.bifos.assistant.mcp.tool.conversation.application.service.McpConversationReadTool;
import com.bifos.assistant.mcp.tool.conversation.application.service.McpConversationSearchTool;
import com.bifos.assistant.mcp.tool.conversation.application.support.PastConversationCalls;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

class McpConversationToolsTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final PastConversationSearch search = mock(PastConversationSearch.class);
    private final UserTaskRuns userTasks = mock(UserTaskRuns.class);
    private final PastConversationCalls calls = new PastConversationCalls(userTasks);
    private final McpConversationSearchTool searchTool = new McpConversationSearchTool(search, calls);
    private final McpConversationReadTool readTool = new McpConversationReadTool(mock(PastConversationReader.class), calls);


    @Test
    @DisplayName("데이터베이스 실패는 없다는 결과가 아니라 한 번 다시 부를 수 있는 실패이고 예외의 글을 싣지 않는다")
    void reportsDatabaseFailureAsRetryable() {
        when(search.search(any(), any(), any())).thenThrow(new QueryTimeoutException("표본낱말"));

        McpToolResult first = searchTool.call(caller(null), query());
        McpToolResult second = searchTool.call(caller(null), query());

        assertThat(first.error()).isTrue();
        assertThat(first.text()).contains("\"remaining_attempts\":1").doesNotContain("표본낱말", "items");
        assertThat(second.text()).contains("retry_exhausted");
    }


    @Test
    @DisplayName("부모 없이 맡긴 번호만 가진 실행도 거절한다")
    void refusesRunWithDelegationKey() {
        assertThat(searchTool.call(caller("work-1"), query()).text()).contains("NOT_ALLOWED");
    }


    @Test
    @DisplayName("사용자의 질문이 이어진 실행과 사용자가 등록한 예약 작업만 받고, 어느 쪽도 아닌 루트 실행은 거절한다")
    void allowsOnlyUserTurnsAndUserTasks() {
        when(search.search(any(), any(), any())).thenReturn(new PastSearchResult(List.of(), null, 0, 0, null));

        assertThat(searchTool.call(caller(null), query()).error()).isFalse();
        assertThat(searchTool.call(caller(null, null), query()).text()).as("결과를 전하는 turn 이나 새 실행 종류").contains("NOT_ALLOWED");
        when(userTasks.startedByUserTask(31L)).thenReturn(true);
        assertThat(searchTool.call(caller(null, null), query()).error()).isFalse();
        assertThat(searchTool.call(caller("work-1", null), query()).text()).as("예약 작업이 맡긴 실행").contains("NOT_ALLOWED");
    }


    @Test
    @DisplayName("두 도구의 이름이 본문을 가릴 도구 목록에 있어 실패한 인자와 오류 글을 남기지 않는다")
    void withholdsBothTools() {
        List<McpToolName> names = List.of(searchTool.name(), readTool.name());
        assertThat(WithheldToolContent.CONVERSATION_TOOLS).containsExactlyInAnyOrderElementsOf(names);
        for (McpToolName tool : names) {
            assertThat(WithheldToolContent.withholdsErrorText(tool.runName())).isTrue();
        }
    }


    private static ConversationSearchArguments query() {
        return new ConversationSearchArguments("표본낱말", null, null, null);
    }


    private static McpCaller caller(String delegationKey) {
        return caller(delegationKey, 11L);
    }


    private static McpCaller caller(String delegationKey, Long question) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.parentExecutionId()).thenReturn(null);
        when(origin.delegationKey()).thenReturn(delegationKey);
        when(origin.questionMessageId()).thenReturn(question);
        return new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
    }
}
