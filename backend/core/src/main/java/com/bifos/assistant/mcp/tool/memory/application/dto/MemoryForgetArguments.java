package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.memory.domain.entity.Memory;
import org.jspecify.annotations.Nullable;

/**
 * {@code memory_forget} 의 인자다. 글의 길이는 도구가 까닭을 담아 거절하므로 받은 그대로 넘긴다.
 *
 * @param remainingTitle 일부만 지울 때 남길 제목. 제목에도 지울 사실이 들었을 때만 준다. null 이면 지금 제목을 둔다
 * @param remainingContent 일부만 지울 때 남길 본문. 통째로 지우면 null 이다
 * @param remainingSummary 일부만 지울 때 남길 요약. null 이면 요약을 비운다
 */
public record MemoryForgetArguments(
    @ToolField(name = "memory_id") long memoryId,
    @ToolField(name = "remaining_title", minLength = 1, maxLength = McpMemoryRemember.MEMORY_TITLE_MAX, asGiven = true) @Nullable String remainingTitle,
    @ToolField(name = "remaining_content", minLength = 1, maxLength = McpMemoryRemember.MEMORY_CONTENT_MAX, asGiven = true) @Nullable String remainingContent,
    @ToolField(name = "remaining_summary", maxLength = Memory.SUMMARY_MAX, asGiven = true) @Nullable String remainingSummary) {
}
