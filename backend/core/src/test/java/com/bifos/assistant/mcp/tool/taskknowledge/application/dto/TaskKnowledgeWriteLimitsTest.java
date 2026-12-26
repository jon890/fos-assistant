package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 모델에게 알리는 {@code task_knowledge_write.json} 의 한도와 인자 검사의 한도를 견준다. overlay 의 한도는 설정 값이라 {@code McpTaskOverlayTest} 가 본다. */
class TaskKnowledgeWriteLimitsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("작업 지식 쓰기의 스키마가 알리는 글 길이 상한은 Java 의 상한과 같다. 다르면 schemas/task_knowledge_write.json 을 맞춘다")
    void schemaTellsJavaLimits() throws IOException {
        JsonNode properties = properties();

        assertThat(maxLength(properties, "site")).isEqualTo(TaskKnowledgeWriteArguments.SELECTOR_MAX);
        assertThat(maxLength(properties, "topic")).isEqualTo(TaskKnowledgeWriteArguments.SELECTOR_MAX);
        assertThat(maxLength(properties, "section")).isEqualTo(TaskKnowledgeWriteArguments.SECTION_MAX);
        assertThat(maxLength(properties, "title")).isEqualTo(TaskKnowledge.TITLE_MAX);
        assertThat(maxLength(properties, "content")).isEqualTo(TaskKnowledge.CONTENT_MAX);
        assertThat(maxLength(properties, "proposal")).isEqualTo(TaskKnowledge.CONTENT_MAX);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        site     | {"section":"login","proposal":"글","includes_unverified":false}
        section  | {"site":"example.com","proposal":"글","includes_unverified":false}
        proposal | {"site":"example.com","section":"login","includes_unverified":false}
        topic    | {"title":"제목","content":"글"}
        title    | {"topic":"주제","content":"글"}
        content  | {"topic":"주제","title":"제목"}
        """, quoteCharacter = '`')
    @DisplayName("스키마가 알린 상한까지 받고 한 글자라도 넘으면 인자 오류로 거절한다")
    void acceptsUpToToldLimit(String field, String others) throws IOException {
        int max = maxLength(properties(), field);

        assertThatCode(() -> arguments(others, field, "a".repeat(max))).doesNotThrowAnyException();
        assertThatThrownBy(() -> arguments(others, field, "a".repeat(max + 1))).isInstanceOf(McpArgumentsRejected.class);
    }


    private static TaskKnowledgeWriteArguments arguments(String others, String field, String value) {
        return new TaskKnowledgeWriteArguments(((ObjectNode)JSON.readTree(others)).put(field, value));
    }


    private static int maxLength(JsonNode properties, String field) {
        return properties.required(field).required("maxLength").intValue();
    }


    private static JsonNode properties() throws IOException {
        try (InputStream in = new ClassPathResource("mcp/schemas/task_knowledge_write.json").getInputStream()) {
            return JSON.readTree(in).required("properties");
        }
    }
}
