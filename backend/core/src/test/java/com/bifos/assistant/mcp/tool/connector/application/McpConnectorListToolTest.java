package com.bifos.assistant.mcp.tool.connector.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectorListItem;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectorListItem.Attachment;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code connector_list} 가 목록을 글 하나로 감싸고, 읽기 실패를 실패 결과와 안내로 바꾸는지 확인한다(스펙 service-concepts REQ5). */
class McpConnectorListToolTest {

    private static final CurrentUser USER = new CurrentUser(1L, "user@example.com", "user", 10L, UserRole.MEMBER);

    private final ConnectorListing listing = mock(ConnectorListing.class);
    private final McpConnectorListTool tool = new McpConnectorListTool(listing);


    @Test
    @DisplayName("목록을 JSON 글 하나로 주고 없는 까닭과 남은 분은 칸째 뺀다")
    void wrapsListAsTextResult() {
        McpCaller caller = caller();
        when(listing.list(USER, caller.originExecution().agentId())).thenReturn(List.of(
            new ConnectorListItem("calendar", "캘린더", true, Attachment.READY, null, null, "/connections/calendar"),
            new ConnectorListItem("mail", "메일", false, Attachment.STOPPED, "까닭", 3, "/connections/mail")));

        McpToolResult result = tool.call(caller, new NoArguments());

        assertThat(result.error()).isFalse();
        assertThat(result.text()).isEqualTo("""
            [{"id":"calendar","title":"캘린더","connected":true,"thisAgent":"ready","link":"/connections/calendar"},\
            {"id":"mail","title":"메일","connected":false,"thisAgent":"stopped","reason":"까닭","readyInMinutes":3,"link":"/connections/mail"}]""");
    }


    @Test
    @DisplayName("목록을 한 번 더 읽게 하고 다시 실패하면 재시도를 멈춘다")
    void failureTellsToGuideConnectionsScreen() {
        when(listing.list(any(), any())).thenThrow(new IllegalStateException("catalog"));

        McpToolResult result = tool.call(caller(), new NoArguments());

        assertThat(result.error()).isTrue();
        assertThat(result.text()).contains("/connections", "연결했다고 말하지 않는다", "remaining_attempts");
        assertThat(tool.call(caller(), new NoArguments()).text()).contains("retry_exhausted");
    }


    @Test
    @DisplayName("정의는 인자를 받지 않고 목록에 없는 사이트도 공식 주소로 연결을 시도하라고 안내한다")
    void definitionTakesNoArgumentsAndSaysNotToClaimConnection() {
        McpToolDefinition definition = TestToolCatalogs.definition(TestToolCatalogs.registryOf(tool), McpToolName.CONNECTOR_LIST);

        assertThat(definition.description()).contains("link", "연결했다고 말하지 않는다", "service_connect", "공식 웹 주소",
            "사이트 연결을 부탁하면 그 서비스가 목록에 없어도 이어 간다", "연결 기록을 찾도록 안내한다",
            "stopped 면 기다려도 붙지 않으므로", "reason");
        assertThat(definition.inputSchema().properties()).isEmpty();
    }


    private static McpCaller caller() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.agentId()).thenReturn(7L);
        when(execution.id()).thenReturn(3L);
        return new McpCaller(USER, execution, new McpCallContext("root", "session", "call"));
    }
}
