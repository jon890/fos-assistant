package com.bifos.assistant.mcp.tool.connector.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeArguments;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeStatus;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectionResumes;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@code connection_resume} 이 비서의 답을 부른 실행의 것으로 넘기고 결과를 상태로 알리는지 본다. */
class McpConnectionResumeToolTest {

    private final ConnectionResumes resumes = mock(ConnectionResumes.class);
    private final McpConnectionResumeTool tool = new McpConnectionResumeTool(resumes);


    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "WILL_RESUME,will_resume,false,다시 말해 달라고 하지 않는다",
        "WILL_RESUME_AFTER_CHECK,will_resume_after_check,false,외부 서비스 연결에서 다시 확인",
        "WILL_NOT_RESUME,will_not_resume,false,이어 가지 않는다",
        "PREPARATION_FAILED,preparation_failed,true,외부 서비스 연결에서 다시 확인",
        "NOT_WAITING,not_waiting,true,저절로 이어 가지 않는다"})
    @DisplayName("정한 결과를 상태와 이번 답에서 할 일로 알리고, 이어 가지 못하면 실패로 답한다")
    void tellsStatus(ConnectionResumeStatus status, String wire, boolean error, String guide) {
        when(resumes.decide(3L, "gmail", true)).thenReturn(status);

        McpToolResult result = tool.call(caller(), new ConnectionResumeArguments("gmail", true));

        assertThat(result.error()).isEqualTo(error);
        assertThat(result.text()).contains("\"status\":\"" + wire + "\"", guide);
    }


    @Test
    @DisplayName("설명은 이어 달라는 뜻일 때만 부르고, 다른 일을 부탁했거나 그만두라는 글이면 부르지 않게 한다")
    void definitionTellsWhenToCall() {
        McpToolDefinition definition = TestToolCatalogs.definition(TestToolCatalogs.registryOf(tool), McpToolName.CONNECTION_RESUME);

        assertThat(definition.description()).contains("이어서 해 달라는 뜻일 때만", "다른 일을 부탁했거나 그만두라는 글이면 부르지 않는다");
        assertThat(definition.inputSchema().properties()).containsOnlyKeys("connector_id", "resume");
    }


    private static McpCaller caller() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(3L);
        return new McpCaller(new CurrentUser(1L, "user@example.com", "user", 10L, UserRole.MEMBER), execution, new McpCallContext("root", "session", "call"));
    }
}
