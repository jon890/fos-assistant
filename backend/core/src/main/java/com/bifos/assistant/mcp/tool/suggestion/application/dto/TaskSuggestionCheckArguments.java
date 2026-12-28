package com.bifos.assistant.mcp.tool.suggestion.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import tools.jackson.databind.JsonNode;

/**
 * {@code task_suggestion_check} 의 인자다.
 *
 * @param cards 마지막 답의 블록에 넣을 카드 배열. 칸은 {@code SuggestionBlock} 이 마지막 답과 같은 검사로 본다
 */
public record TaskSuggestionCheckArguments(@ToolField(schema = "task_suggestion_cards") JsonNode cards) {

    public TaskSuggestionCheckArguments {
        if (!cards.isArray()) {
            throw McpArgumentsRejected.invalidField("cards", "카드 객체의 배열이어야 합니다.");
        }
    }


    /** 본문을 빼고 낸다. 카드의 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskSuggestionCheckArguments[body omitted]";
    }
}
