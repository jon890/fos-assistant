package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.domain.BrowserToolNotices;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BrowserToolMigrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("생성 파일의 도구 순서와 영어 요지·설명·인자 스키마가 기존 Java 정의와 같다")
    void definitionsMatch() throws Exception {
        try (var input = new ClassPathResource("mcp/browser-tools.json").getInputStream()) {
            JsonNode generated = JSON.readTree(input).path("tools");
            var old = McpBrowserTabDefinitions.all().stream().map(tool -> {
                var withLead = new LinkedHashMap<>(tool);
                withLead.put("description", McpToolCatalog.ENGLISH_LEADS.get(tool.get("name")) + " " + tool.get("description"));
                return JSON.<JsonNode>valueToTree(withLead);
            }).toList();
            assertThat(generated).map(tool -> JSON.<JsonNode>valueToTree(Map.of(
                "name", tool.path("name"),
                "description", tool.path("lead").asString() + " " + tool.path("description").asString(),
                "inputSchema", tool.path("inputSchema")))).containsExactlyElementsOf(old);
        }
    }

    @Test
    @DisplayName("읽기와 사진에 붙이는 안내 글이 기존 Java 결과와 같다")
    void noticesMatch() throws Exception {
        try (var input = new ClassPathResource("mcp/browser-tools.json").getInputStream()) {
            JsonNode messages = JSON.readTree(input).path("texts");
            assertThat(messages.path("notice.page").asString()).isEqualTo(BrowserToolNotices.PAGE_NOTICE);
            assertThat(messages.path("notice.shot").asString()).isEqualTo(BrowserToolNotices.SHOT_NOTICE);
            assertThat(messages.path("notice.restarted").asString()).isEqualTo(McpBrowserActPlan.RESTARTED_NOTICE);
        }
    }
}
