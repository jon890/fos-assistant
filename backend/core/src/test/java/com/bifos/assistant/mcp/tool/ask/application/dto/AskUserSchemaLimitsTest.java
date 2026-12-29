package com.bifos.assistant.mcp.tool.ask.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.AskSave;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 스키마가 알린 한도와 서버가 거절하는 한도가 다르면 비서가 스키마대로 부르고도 거절받는다. */
class AskUserSchemaLimitsTest {

    /** JSON Schema 에서 이 테스트가 보는 칸만 읽는다. */
    private record Schema(Integer maxLength, Integer maxItems, Schema items, Map<String, Schema> properties) {
    }


    @Test
    @DisplayName("ask_user 스키마가 알리는 상한은 질문을 검사하는 상수와 모두 같다")
    void schemaLimitsMatchConstants() throws IOException {
        Map<String, Integer> limits = new TreeMap<>();
        try (InputStream schema = getClass().getResourceAsStream("/mcp/schemas/ask_user.json")) {
            collect(JsonMapper.shared().readValue(schema, Schema.class), "", limits);
        }

        assertThat(limits).containsExactlyInAnyOrderEntriesOf(Map.of(
            "questions", AskContent.MAX_QUESTIONS,
            "questions.header", AskContent.MAX_HEADER,
            "questions.text", AskContent.MAX_TEXT,
            "questions.why", AskContent.MAX_TEXT,
            "questions.reason", AskContent.MAX_DESCRIPTION,
            "questions.options", AskContent.MAX_OPTIONS,
            "questions.options.label", AskContent.MAX_LABEL,
            "questions.options.description", AskContent.MAX_DESCRIPTION,
            "questions.options.save.title", AskSave.MAX_TITLE,
            "questions.options.save.content", AskSave.MAX_CONTENT));
    }


    /** 칸마다 적힌 {@code maxLength} 와 {@code maxItems} 를 칸의 경로로 모은다. 목록의 원소는 목록과 같은 경로를 쓴다. */
    private static void collect(Schema schema, String at, Map<String, Integer> limits) {
        if (schema.maxLength() != null) {
            limits.put(at, schema.maxLength());
        }
        if (schema.maxItems() != null) {
            limits.put(at, schema.maxItems());
        }
        if (schema.items() != null) {
            collect(schema.items(), at, limits);
        }
        if (schema.properties() != null) {
            schema.properties().forEach((name, field) -> collect(field, at.isEmpty() ? name : at + "." + name, limits));
        }
    }
}
