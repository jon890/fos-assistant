package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 금융 준비는 동작의 고정 목록 없이 플러그인 선언의 {@code execution_guard.operations} 를 따른다(ADR-20261013 / financial-order-opening 의
 * 2026-12-04 개정). 선언 검증기는 {@code MODIFY} 를 받으므로, 정정이 운영에 열리지 않는 것은 운영 선언에 정정이 없다는 사실뿐이다. 이 테스트가
 * 저장소의 모든 운영 {@code assistant.json} 에서 그 사실을 고정한다.
 */
class FinancialOperationsManifestTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path CONNECTORS = Path.of("../connectors");


    @Test
    @DisplayName("운영 assistant.json 어디에도 일반 주문과 조건주문의 정정(MODIFY) 동작이나 정정 도구가 없다")
    void noProductionManifestDeclaresModify() throws IOException {
        List<Path> manifests = manifests();
        assertThat(manifests).as("운영 선언을 찾지 못하면 이 테스트가 아무것도 고정하지 못한다").isNotEmpty();

        List<String> guarded = new ArrayList<>();
        for (Path file : manifests) {
            JsonNode manifest = JSON.readTree(Files.readString(file));
            JsonNode operations = manifest.path("execution_guard").path("operations");
            for (Map.Entry<String, JsonNode> entry : operations.properties()) {
                guarded.add(file + " " + entry.getKey());
                assertThat(entry.getValue().stringValue()).as("%s 의 %s", file, entry.getKey()).isIn("CREATE", "CANCEL");
                assertThat(entry.getKey()).as(file.toString()).doesNotContainIgnoringCase("modify");
            }
            for (String tool : List.of("modify_order", "modify_conditional_order")) {
                assertThat(manifest.path("tools").has(tool)).as("%s 의 %s", file, tool).isFalse();
            }
        }
        // 토스증권 선언을 실제로 읽었는지 확인한다. 경로가 바뀌어 빈 operations 만 읽고 통과하지 않게 한다.
        assertThat(guarded).anyMatch(line -> line.endsWith(" create_order"));
        assertThat(guarded).anyMatch(line -> line.endsWith(" create_conditional_order"));
    }


    private static List<Path> manifests() throws IOException {
        try (Stream<Path> files = Files.walk(CONNECTORS)) {
            return files
                .filter(file -> file.getFileName().toString().equals("assistant.json"))
                .filter(file -> !file.toString().contains("node_modules") && !file.toString().contains("/test"))
                .sorted()
                .toList();
        }
    }
}
