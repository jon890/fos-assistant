package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * {@code agent_ask_answer} 의 인자다. 질문 수와 값 수가 맞는지는 질문을 읽은 쪽이 본다.
 *
 * @param answers 질문 순서대로, 질문마다 값 목록 하나
 */
public record AgentAskAnswerArguments(
    @ToolField(name = "work_id") long workId, @ToolField(name = "ask_id") long askId, @ToolField(schema = "agent_ask_answers") JsonNode answers) {

    public AgentAskAnswerArguments {
        GivenFields.accept(answers.isArray() && !answers.isEmpty() && answers.size() <= GivenFields.LIST_MAX);
        answers.forEach(GivenFields::texts);
    }


    public List<List<String>> values() {
        return answers.valueStream().map(GivenFields::texts).toList();
    }
}
