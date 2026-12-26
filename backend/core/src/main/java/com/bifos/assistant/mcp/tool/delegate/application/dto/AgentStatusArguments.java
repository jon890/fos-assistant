package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/** {@code agent_status} 의 인자다. {@code execution_id}(와 {@code wait_seconds}), {@code work_id}, 아무것도 없음 가운데 하나다. */
public record AgentStatusArguments(
    @ToolField(name = "execution_id") @Nullable Long executionId,
    @ToolField(name = "work_id") @Nullable Long workId,
    @ToolField(name = "wait_seconds", min = 0) @Nullable Long waitSeconds) {

    public AgentStatusArguments {
        if (executionId == null ? waitSeconds != null : workId != null) {
            throw new McpArgumentsRejected();
        }
    }


    public Duration waitFor() {
        return waitSeconds == null ? Duration.ZERO : Duration.ofSeconds(waitSeconds);
    }
}
