package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.registry.domain.ToolOneOf;
import org.jspecify.annotations.Nullable;

/**
 * {@code task_knowledge_read} 의 인자다.
 *
 * @param site 사이트 key, 호스트나 주소
 * @param topic 사이트가 없는 일의 이름
 * @param section 사이트의 절 key. 없으면 절 목록을 준다
 */
@ToolOneOf({"site", "topic"})
public record TaskKnowledgeReadArguments(
    @ToolField(minLength = 1, maxLength = 512) @Nullable String site,
    @ToolField(minLength = 1, maxLength = 512) @Nullable String topic,
    @ToolField(minLength = 1, maxLength = 512) @Nullable String section) {

    public TaskKnowledgeReadArguments {
        if (topic != null && section != null) {
            throw new McpArgumentsRejected();
        }
    }
}
