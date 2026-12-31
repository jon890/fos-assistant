package com.bifos.assistant.mcp.registry.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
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
    @DisplayName("자연스러운 괄호 안내와 일반 멈춤 조건은 보존하되 기존 비밀값 규칙을 적용한다")
    void preservesNaturalHeading() {
        var arguments = read("""
            {"agent_code":"worker","task":" 기존 조회 ","wait":false,
            "brief":{"goal":"{참고} 화면을 확인","constraints":"[필수] 외부 변경 금지",
            "stop_conditions":"[필수] 결제 화면에 도달하면 멈춘다","expected_result":"{요약} 결과를 알린다"}}
            """);
        assertThat(arguments.task()).isEqualTo(" 기존 조회 ");
        assertThat(arguments.waitsForResult()).isFalse();
        assertThat(arguments.guidance().text()).contains("{참고} 화면을 확인", "[필수] 외부 변경 금지",
            "[필수] 결제 화면에 도달하면 멈춘다", "{요약} 결과를 알린다");

        var sensitive = read("""
            {"agent_code":"worker","task":"조회","brief":{
            "goal":"[참고] 연락 test@example.com",
            "constraints":"{주의} password=synthetic-test-password",
            "stop_conditions":"[필수] 계좌 110123456789 확인 후 멈춤",
            "expected_result":"{Summary note} https://example.test/?token=synthetic-url-token"}}
            """);
        assertThat(sensitive.guidance().text())
            .contains("[참고] 연락", "{주의}", "[필수]", "{Summary note}")
            .doesNotContain("test@example.com", "synthetic-test-password", "110123456789", "synthetic-url-token");
        assertThat(ToolDetailRedactor.redactFailedNaturalHeading("[참고] curl -u synthetic-user:synthetic-pass https://example.test"))
            .contains("[참고]", "https://example.test").doesNotContain("synthetic-user", "synthetic-pass");
        assertThat(ToolDetailRedactor.redactFailedArguments("[필수] password=synthetic-test-password", null))
            .isEqualTo("[가림]");
    }


    @Test
    @DisplayName("구조나 비밀 이름 쌍이 모호하면 성공적으로 읽은 자유 글도 예전 가림보다 더 드러내지 않는다")
    void retainsConservativeRedaction() {
        for (String text : List.of(
            "[필수] {\"name\":\"Authorization\",\"value\":\"synthetic marker\"}",
            "{\"name\":\"Authorization\",\"value\":\"synthetic marker\"} 이어서",
            "[참고] [[\"Authorization\",\"synthetic marker\"]]",
            "{ \"key\":\"cookie\",\"content\":\"synthetic marker\" } {참고}",
            "[필수] {\"name\":\"Authorization\",\"value\":\"synthetic marker",
            "[필수] {name:Authorization,value:synthetic marker}",
            "[필수] [Authorization,synthetic marker]",
            "[필수] [,\"Authorization\",\"synthetic marker\"]",
            "[필수] {오류 , \"name\":\"Authorization\",\"value\":\"synthetic marker\"}",
            "[필수] {foo:1, \"n\\u0061me\":\"Authorization\",\"value\":\"synthetic marker\"}",
            "[필수] {foo:1, name:\"Auth\\u006frization\", value:\"synthetic marker\"}",
            "[필수] [noise, \"Authorization\", \"synthetic marker\"]",
            "[필수] {foo:1, \"name\":\"Authorization\"}, \"value\":\"synthetic marker\"",
            "[필수] {foo:1, \"n\\u0061me\":\"Authorization\"}, \"v\\u0061lue\":\"synthetic marker\"",
            "[필수] {foo:1, \"n\\u0061me\":\"Authorization\"} 결과 \"v\\u0061lue\":\"synthetic marker\"",
            "[필수] [\"noise\",\"Authorization\",\"synthetic marker\"]",
            "[필수] [\"Authorization\",\"cookie\",\"synthetic marker\"]",
            "[필수] name=\"Auth\\u006frization\"; value=\"synthetic marker\"",
            "[필수] \"n\\u0061me\":\"Authorization\", \"value\":\"synthetic marker\"",
            "[필수] name=Authorization; value=synthetic marker",
            "[필수] n%61me=Authorization; v%61lue=synthetic marker",
            "[Authorization header] synthetic marker",
            "{참고} [\"title\",\"url\"] 외부 공유 금지",
            "[필수] {\"limit\":3} 절대 결제하지 않는다")) {
            String old = ToolDetailRedactor.redactFailedArguments(text, null);
            assertThat(ToolDetailRedactor.redactFailedNaturalHeading(text)).isEqualTo(old);
            assertThat(old).doesNotContain("synthetic marker");
        }
        for (String text : List.of("일반 문장", "일반 password=synthetic-test-password", "{\"limit\":3}",
            "{\"name\":\"Authorization\",\"value\":\"synthetic marker\"}", "일반 [필수] 두 번 확인")) {
            assertThat(ToolDetailRedactor.redactFailedNaturalHeading(text))
                .isEqualTo(ToolDetailRedactor.redactFailedArguments(text, null));
        }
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
