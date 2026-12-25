package com.bifos.assistant.connector.financial.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("금융 실행 원문의 동작과 주문 종류")
class FinancialSnapshotVectorsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @ParameterizedTest(name = "{0}")
    @CsvSource({"../test/fixtures/financial-approval-v1.json,901", "../test/resources/conditional-snapshot-v1.json,1"})
    @DisplayName("대시보드와 함께 쓰는 사례 표의 수용, 거절, 해시와 의도 키가 그대로다")
    void keepsSharedVectors(String file, Long userId) throws IOException {
        JsonNode cases = JSON.readTree(Files.readString(Path.of(file))).get("cases");
        assertThat(cases).isNotEmpty();
        for (JsonNode sample : cases) {
            String name = sample.get("name").stringValue();
            if (sample.get("valid").booleanValue()) {
                ConnectorExecutionSnapshot snapshot = validate(sample, sample.get("operation").stringValue());
                assertThat(snapshot.executionArgsSha256()).as(name).isEqualTo(sample.get("executionArgsSha256").stringValue());
                assertThat(snapshot.operation()).as(name).isEqualTo(sample.get("operation").stringValue());
                assertThat(snapshot.requestKey(userId, "demo-financial", sample.get("tool").stringValue())).as(name)
                    .isEqualTo(sample.get("requestKey").stringValue());
            } else {
                assertThatThrownBy(() -> validate(sample, sample.get("operation").stringValue())).as(name).isInstanceOf(IllegalArgumentException.class);
            }
        }
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "create", "REPLACE"})
    @DisplayName("모르는 동작은 다른 검증 실패와 같은 고정 오류로 거절하고 받은 글을 싣지 않는다")
    void rejectsUnknownOperation(String operation) throws IOException {
        JsonNode sample = JSON.readTree(Files.readString(Path.of("../test/fixtures/financial-approval-v1.json"))).get("cases").get(0);

        assertThatThrownBy(() -> validate(sample, operation)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("invalid financial execution snapshot").hasNoCause();
    }


    private static ConnectorExecutionSnapshot validate(JsonNode sample, String operation) {
        return ConnectorExecutionSnapshot.validate(sample.get("modelArgsJson").stringValue(), sample.get("executionArgsJson").stringValue(),
            sample.get("summaryJson").stringValue(), sample.get("scopeJson").stringValue(), operation);
    }
}
