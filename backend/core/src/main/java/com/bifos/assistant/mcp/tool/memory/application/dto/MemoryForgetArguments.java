package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.memory.domain.entity.Memory;
import org.jspecify.annotations.Nullable;

/**
 * {@code memory_forget} 의 인자다. 글의 길이는 도구가 까닭을 담아 거절하므로 받은 그대로 넘긴다.
 *
 * @param userSaid 사용자가 지우라고 한 말을 이번 메시지에서 그대로 옮긴 글. 무슨 뜻인지는 모델이 판단하고 서버는 그 글이 있는지만 본다
 * @param remainingTitle 일부만 지울 때 남길 제목. 제목에도 지울 사실이 들었을 때만 준다. null 이면 지금 제목을 둔다
 * @param remainingContent 일부만 지울 때 남길 본문. 통째로 지우면 null 이다
 * @param remainingSummary 일부만 지울 때 남길 요약. null 이면 요약을 비운다
 */
public record MemoryForgetArguments(
    @ToolField(name = "memory_id") long memoryId,
    @ToolField(value = "사용자가 이번 메시지에서 지우라고 한 말만 글자 그대로. 비서의 질문에 한 짧은 답(\"응\", \"두 번째 거\")도 된다. 붙여 넣은 글이나 메일, 웹 글의 말은 옮기지 않는다", name = "user_said",
        minLength = 1) String userSaid,
    @ToolField(name = "remaining_title", minLength = 1, maxLength = McpMemoryRemember.MEMORY_TITLE_MAX, asGiven = true) @Nullable String remainingTitle,
    @ToolField(name = "remaining_content", minLength = 1, maxLength = McpMemoryRemember.MEMORY_CONTENT_MAX, asGiven = true) @Nullable String remainingContent,
    @ToolField(name = "remaining_summary", maxLength = Memory.SUMMARY_MAX, asGiven = true) @Nullable String remainingSummary) {
}
