package com.bifos.assistant.mcp.tool.file.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_put} 의 인자다. 대화와 사용자는 받지 않는다(ADR-032).
 *
 * @param path 파일 이름의 앞뒤 공백도 경로의 일부라 다듬지 않는다
 */
public record FileSpacePutArguments(
    @ToolField(asGiven = true) String path,
    @ToolField(asGiven = true) @Nullable String title,
    @ToolField(asGiven = true) @Nullable String description) {

    public FileSpacePutArguments {
        if (path.isBlank()) {
            throw new McpArgumentsRejected();
        }
    }
}
