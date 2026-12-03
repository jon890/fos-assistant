package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.connection.application.dto.ConnectorToolSummary;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 연결 화면에 내는 도구 선언이 금융 보호로 여는 도구를 표시하는지 본다. */
class ConnectorToolSummariesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<ConnectorTool> TOOLS = List.of(
        new ConnectorTool("prepare_trade", "READ", "none", "주문 준비", false),
        new ConnectorTool("create_order", "FINANCIAL", "always", "주문 넣기", false),
        new ConnectorTool("cancel_order", "FINANCIAL", "always", "주문 취소하기", false),
        new ConnectorTool("modify_order", "FINANCIAL", "always", "주문 고치기", false),
        new ConnectorTool("create_conditional", "FINANCIAL", "always", "조건주문 넣기", false),
        new ConnectorTool("delete_history", "DESTRUCTIVE", "always", "내역 지우기", false));


    @Test
    @DisplayName("금융 보호 선언이 지금 여는 만들기와 취소 도구만 표시하고 정정 도구, 조건주문, 선언 밖의 도구는 표시하지 않는다")
    void marksOpenedGuardOperations() {
        JsonNode guard = JSON.readTree("""
            {"protocol": "approval-claim-v2", "prepare_tool": "prepare_trade", "scope_fields": [],
             "operations": {"create_order": "CREATE", "cancel_order": "CANCEL", "modify_order": "MODIFY",
                            "create_conditional": "CREATE"},
             "kinds": {"create_conditional": "CONDITIONAL"}}
            """);

        List<ConnectorToolSummary> summaries = ConnectorToolPolicies.summaries(manifest(guard));

        assertThat(summaries).filteredOn(ConnectorToolSummary::guarded).extracting(ConnectorToolSummary::name)
            .containsExactlyInAnyOrder("create_order", "cancel_order");
    }


    @Test
    @DisplayName("금융 보호 선언이 없거나 모양이 틀리면 어떤 도구도 표시하지 않는다")
    void marksNothingWithoutGuard() {
        assertThat(ConnectorToolPolicies.summaries(manifest(null))).noneMatch(ConnectorToolSummary::guarded);
        assertThat(ConnectorToolPolicies.summaries(manifest(JSON.readTree("""
            {"operations": {"create_order": "CREATE"}}
            """)))).noneMatch(ConnectorToolSummary::guarded);
    }


    private static ConnectorManifest manifest(JsonNode guard) {
        return new ConnectorManifest("tossinvest", "토스증권", "", List.of(), null, "tossinvest", 2, TOOLS, List.of(), null,
            false, true, null, guard, "0".repeat(64));
    }
}
