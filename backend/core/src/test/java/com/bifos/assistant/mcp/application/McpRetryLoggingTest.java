package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.tool.followup.application.service.McpFollowUpListTool;
import com.bifos.assistant.mcp.tool.followup.application.support.FollowUpReplies;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskStateArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskSwitch;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskListTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskStateTool;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.testsupport.LogCapture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpRetryLoggingTest {

    @Test
    @DisplayName("예약 작업 목록과 상태 변경은 각각 한 번 더 시도하고 실패한 호출마다 경고를 남긴다")
    void logsTaskFailures() {
        var caller = mock(McpCaller.class);
        when(caller.executionId()).thenReturn(31L);
        var requests = mock(TaskRequests.class);
        when(requests.list(caller.user())).thenThrow(new IllegalStateException("private-data"));
        when(requests.setPaused(caller.user(), "task", true, false)).thenThrow(new IllegalStateException("private-data"));
        var callers = mock(McpCallerResolver.class);
        var guard = new TaskToolGuard(null);
        var list = new McpTaskListTool(requests, guard);
        var state = new McpTaskStateTool(requests, guard, callers, null);

        try (var logs = LogCapture.of(TaskToolGuard.class)) {
            assertThat(list.call(caller, new NoArguments()).toString()).contains("remaining_attempts");
            assertThat(logs.messages(Level.WARN)).singleElement().asString().contains("executionId=31").doesNotContain("private-data");
            assertThat(list.call(caller, new NoArguments()).toString()).contains("retry_exhausted");
            assertThat(state.call(caller, new TaskStateArguments("task", TaskSwitch.PAUSED)).toString()).contains("\"remaining_attempts\":1");
            assertThat(logs.messages(Level.WARN)).hasSize(3);
        }
    }


    @Test
    @DisplayName("할 일 목록을 다시 읽게 해도 예외 원문 없이 경고를 한 줄 남긴다")
    void logsFollowUpFailure() {
        var caller = mock(McpCaller.class);
        when(caller.executionId()).thenReturn(31L);
        var requests = mock(FollowUpAgentRequests.class);
        when(requests.openOf(caller.user())).thenThrow(new IllegalStateException("private-data"));
        var tools = new McpFollowUpListTool(requests, new FollowUpReplies(null));

        try (var logs = LogCapture.of(McpFollowUpListTool.class)) {
            assertThat(tools.call(caller, new NoArguments()).toString()).contains("\"remaining_attempts\":1");
            assertThat(logs.messages(Level.WARN)).singleElement().asString().contains("executionId=31").doesNotContain("private-data");
            assertThat(tools.call(caller, new NoArguments()).toString()).contains("retry_exhausted");
        }
    }
}
