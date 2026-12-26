package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.registry.domain.ToolField.Nulls;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** @param reason 공용 절에서 막힌 화면과 까닭 */
public record TaskKnowledgeResultArguments(
    @ToolField(minItems = 1, maxItems = 50, minLength = 1, maxLength = 80) List<String> refs,
    Outcome outcome,
    @ToolField(minLength = 1, maxLength = TaskProposalWriter.BLOCK_REASON_MAX, nulls = Nulls.REJECTED) @Nullable String reason) {

    /** 따라 해 본 결과다. */
    public enum Outcome {
        @JsonProperty("followed")
        FOLLOWED,
        @JsonProperty("failed")
        FAILED
    }


    /** 까닭을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskKnowledgeResultArguments[refs=" + refs.size() + ", outcome=" + outcome + "]";
    }
}
