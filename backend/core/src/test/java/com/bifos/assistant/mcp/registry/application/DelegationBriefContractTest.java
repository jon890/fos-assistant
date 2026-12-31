package com.bifos.assistant.mcp.registry.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DelegationBriefContractTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("브리프 없이 부르면 예전 task 와 대기 선택을 그대로 전달한다")
    void omittedBriefKeepsLegacy() {
        for (String suffix : List.of("", ",\"brief\":null", ",\"brief\":{}")) {
            var arguments = read("{\"agent_code\":\"worker\",\"task\":\" 조회 \"" + suffix + "}");
            assertThat(arguments.task()).isEqualTo(" 조회 ");
            assertThat(arguments.guidance()).isNull();
            assertThat(arguments.waitsForResult()).isTrue();
        }
    }


    @Test
    @DisplayName("선택한 보조 브리프와 기존 task 는 따로 남으며 권한 칸과 원문 정보는 들어가지 않는다")
    void acceptsGuidanceAndMasksKnownSecrets() {
        var arguments = read("""
            {"agent_code":"worker","task":" 조회 ","wait":false,
            "brief":{"goal":"합성 자료 확인","constraints":"외부 변경 금지","stop_conditions":"앱 전용이면 종료","expected_result":"합성 요약"}}
            """);
        assertThat(arguments.task()).isEqualTo(" 조회 ");
        assertThat(arguments.handsUserMessage()).isFalse();
        assertThat(arguments.waitsForResult()).isFalse();
        assertThat(arguments.guidance().text()).contains("합성 자료 확인", "외부 변경 금지",
            "앱 전용이면 종료", "합성 요약", "원래 task");
        var sensitive = read("""
            {"agent_code":"worker","task":"조회",
            "brief":{"goal":"연락 test@example.com","constraints":"password=synthetic-test-password","expected_result":"계좌 110123456789"}}
            """);
        assertThat(sensitive.guidance().text()).doesNotContain("test@example.com", "synthetic-test-password", "110123456789");
        assertThat(sensitive.guidance().toString()).doesNotContain("연락", "계좌");
    }


    @Test
    @DisplayName("공백이나 다른 타입, 허용되지 않은 권한·참조·단계는 인자 오류이고 task 는 계속 필수다")
    void rejectsUnsupportedBriefFields() {
        for (String brief : List.of("\"문자열\"", "[]", "{\"goal\":\" \"}", "{\"goal\":null}", "{\"constraints\":3}",
            "{\"goal\":\"" + "가".repeat(513) + "\"}", "{\"steps\":[]}", "{\"authorization\":true}", "{\"file_refs\":[]}", "{\"memory_refs\":[]}")) {
            assertThatThrownBy(() -> read("{\"agent_code\":\"worker\",\"task\":\"조회\",\"brief\":" + brief + "}"))
                .isInstanceOf(McpArgumentsRejected.class);
        }
        assertThatThrownBy(() -> read("{\"agent_code\":\"worker\",\"brief\":{\"goal\":\"조회\"}}"))
            .isInstanceOf(McpArgumentsRejected.class);
    }


    private static AgentDelegateArguments read(String json) {
        return ToolArguments.read(AgentDelegateArguments.class, JSON.readTree(json));
    }
}
