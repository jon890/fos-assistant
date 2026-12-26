package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** {@code agent_stop} 의 인자다. 셋 가운데 하나만 받는다. {@code work_id} 는 계획 카드를 켰을 때만 도구가 받는다. */
public record AgentStopArguments(
    @ToolField(name = "execution_id", nulls = ToolField.Nulls.REJECTED) @Nullable Long executionId,
    @ToolField(name = "subtask_id", nulls = ToolField.Nulls.REJECTED) @Nullable Long subtaskId,
    @ToolField(name = "work_id", nulls = ToolField.Nulls.REJECTED) @Nullable Long workId) {


    /** 계획 카드를 껐을 때 알리는, {@code work_id} 가 없는 스키마 파일이다. */
    public static final String SCHEMA_WITHOUT_PLAN = "agent_stop_without_plan";

    public AgentStopArguments {
        if (Stream.of(executionId, subtaskId, workId).filter(Objects::nonNull).count() != 1) {
            throw new McpArgumentsRejected();
        }
    }
}
