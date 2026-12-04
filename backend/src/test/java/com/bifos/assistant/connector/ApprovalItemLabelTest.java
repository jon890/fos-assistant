package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.ApprovalItemLabel;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ApprovalItemLabelTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("승인 묶음의 대상 이름은 웹 묶음 카드와 같은 사례 표를 모두 맞힌다")
    void matchesSharedCases() throws Exception {
        JsonNode cases = JSON.readTree(Files.readString(Path.of("../test/fixtures/approval-item-label.json"))).get("cases");
        assertThat(cases).isNotEmpty();
        for (JsonNode row : cases) {
            String args = row.get("args").isNull() ? null : row.get("args").asString();
            String expected = row.get("label").isNull() ? null : row.get("label").asString();
            assertThat(ApprovalItemLabel.of(args)).as(row.get("name").asString()).isEqualTo(expected);
        }
    }
}
