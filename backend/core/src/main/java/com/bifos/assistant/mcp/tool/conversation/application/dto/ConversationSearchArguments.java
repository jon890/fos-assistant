package com.bifos.assistant.mcp.tool.conversation.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.memory.domain.KoreanBigramTokenizer;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * {@code conversation_search} 의 인자다. {@code query} 와 {@code from} 가운데 하나는 있어야 한다. 모델이 비운 칸을 빈 글로 보내도 없는 것으로 본다.
 *
 * @param query 찾을 낱말
 * @param from 찾을 첫날
 * @param to 찾을 마지막 날
 * @param cursor 앞 찾기가 준 이어 볼 자리
 */
public record ConversationSearchArguments(
    @ToolField(maxLength = 200, blankAsAbsent = true) @Nullable String query,
    @ToolField(blankAsAbsent = true) @Nullable LocalDate from,
    @ToolField(blankAsAbsent = true) @Nullable LocalDate to,
    @ToolField(maxLength = 200, blankAsAbsent = true) @Nullable String cursor) {

    public ConversationSearchArguments {
        if (query == null && from == null
            || query != null && KoreanBigramTokenizer.tokens(query).isEmpty()
            || from != null && to != null && to.isBefore(from)) {
            throw new McpArgumentsRejected();
        }
    }
}
