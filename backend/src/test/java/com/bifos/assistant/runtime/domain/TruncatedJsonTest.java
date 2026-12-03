package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 앞부분만 남은 JSON 을 닫아 가림이 앞부분을 지키게 하는지 본다(ADR-20261203 / work-log). */
class TruncatedJsonTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("값, 이름, 이스케이프, 쉼표, 쌍점에서 잘린 글은 닫으면 JSON 으로 읽히고 앞부분이 남는다")
    void closesCommonCuts() {
        assertThat(JSON.readTree(TruncatedJson.close("{\"command\":\"echo aa")).path("command").asString()).isEqualTo("echo aa");
        assertThat(JSON.readTree(TruncatedJson.close("{\"path\":\"a\",\"cont")).has("cont")).isTrue();
        assertThat(JSON.readTree(TruncatedJson.close("{\"text\":\"a\\")).path("text").asString()).isEqualTo("a");
        assertThat(JSON.readTree(TruncatedJson.close("{\"a\":[\"x\",")).path("a").size()).isEqualTo(1);
        assertThat(JSON.readTree(TruncatedJson.close("{\"a\":")).path("a").isNull()).isTrue();
        assertThat(JSON.readTree(TruncatedJson.close("{\"a\":{\"b\":\"say \\\"hi")).path("a").path("b").asString())
            .isEqualTo("say \"hi");
    }


    @Test
    @DisplayName("닫은 글은 비밀값 칸을 가리고 앞부분을 남긴다")
    void redactsAfterClosing() {
        String redacted = ToolDetailRedactor.redactArguments(TruncatedJson.close("{\"password\":\"hunter2-secret\",\"command\":\"ls -al"));

        assertThat(redacted).contains("ls -al").doesNotContain("hunter2-secret");
    }


    @Test
    @DisplayName("JSON 으로 시작하지 않는 글은 그대로 둔다")
    void leavesPlainText() {
        assertThat(TruncatedJson.close("ls -al")).isEqualTo("ls -al");
    }
}
