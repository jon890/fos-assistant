package com.bifos.assistant.mcp.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class RunTraceBatchTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TOKEN_HASH = "a".repeat(64);


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "없음", textBlock = """
        끝났다고 알린 호출 | false | false
        사람에게 넘기고 멈춘 호출 | true | true
        칸이 없는 기록은 끝났는지 모른다 | 없음 | true
        칸의 모양이 틀린 기록은 끝났는지 모른다 | "no" | true
        """)
    @DisplayName("도구 기록의 넘기기 칸이 거짓일 때만 끝난 호출로 읽는다")
    void readsHandedOff(String scenario, String value, boolean expected) {
        ObjectNode record = JSON.createObjectNode();
        record.put("kind", "tool");
        record.put("root_session_id", "root");
        record.put("session_id", "root");
        record.put("tool_call_id", "call_1");
        record.put("tool_name", "mcp__demo__list_notes");
        record.put("status", "ok");
        record.put("sig", HexFormat.of().formatHex(McpCallContext.hmac(TOKEN_HASH, "v1-run-trace\ntool\nroot\nroot\ncall_1")));
        if (value != null) {
            record.set("handed_off", JSON.readTree(value));
        }
        ObjectNode body = JSON.createObjectNode();
        body.put("v", 1);
        body.putArray("records").add(record);

        assertThat(RunTraceBatch.verifiedTools(body, TOKEN_HASH)).singleElement()
            .satisfies(read -> assertThat(read.handedOff()).as(scenario).isEqualTo(expected));
    }
}
