package com.bifos.assistant.quality.question.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DefinitionBodyTest {

    @Test
    @DisplayName("칸의 순서와 빈칸, 수의 표기를 없앤 글과 해시가 저장소 검사 스크립트와 함께 쓰는 예시와 같다")
    void matchesSharedExample() throws IOException {
        JsonNode example;
        try (InputStream in = getClass().getResourceAsStream("/quality/definition-hash.json")) {
            example = JsonMapper.builder().build().readTree(in);
        }

        DefinitionBody body = DefinitionBody.of(example.path("body"));

        assertThat(body.json()).isEqualTo(example.path("json").asString());
        assertThat(body.hash()).isEqualTo(example.path("hash").asString());
        assertThat(DefinitionBody.read(body.json())).isEqualTo(body);
    }
}
