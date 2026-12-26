package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/**
 * 계획 보이기 설정을 끈 배포에서 계획 인자와 시작 도구가 없는 것을 고정한다. 운영 기본값은 켜짐이고, 웹이 계획 카드를 그리지 못하는 이전 배포로
 * 되돌릴 때 설정을 꺼 지금 맡기기로 돌아가는 길이다(docs/features/agent/plan-preview/design.md 의 「비서의 지시」).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.delegation.plan-preview=false")
class McpPlanPreviewOffTest extends McpPlanToolsSupport {

    @Test
    @DisplayName("계획 보이기를 끄면 preview 와 agent_stop 의 work_id 는 인자 오류이고 계획 줄이 생기지 않으며, preview: false 는 지금 맡기기와 같다")
    void planArgumentsAreUnknownWhenPlanPreviewIsOff() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        ObjectNode arguments = json.createObjectNode().put("preview", true);
        arguments.set("steps", json.createArrayNode().add(step("find", "숙소 찾기")));

        HttpResponse<String> preview = call("agent_delegate_steps", arguments, root);
        HttpResponse<String> stop = call("agent_stop", json.createObjectNode().put("work_id", 1L), root);

        assertThat(McpInvalidParams.is(json.readTree(preview.body()))).as("본문: %s", preview.body()).isTrue();
        assertThat(McpInvalidParams.is(json.readTree(stop.body()))).as("본문: %s", stop.body()).isTrue();
        assertThat(subtasks.findAll()).isEmpty();

        arguments.put("preview", false);
        ((ObjectNode)arguments.get("steps").get(0)).remove("summary");
        assertThat(result(call("agent_delegate_steps", arguments, root)).path("work_id").asLong()).as("preview: false 는 지금 맡기기다").isPositive();
    }


    @Test
    @DisplayName("계획 보이기를 끄면 preview 없이 온 known 도 버리지 않고 거절하며, 조건을 task 에 적어 다시 부르라고 알린다")
    void refusesKnownWithWayToKeepIt() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        ObjectNode arguments = plan(null, json.createArrayNode().add(step("find", "숙소 찾기")), questions(0));
        arguments.remove("preview");

        var refused = refusal(call("agent_delegate_steps", arguments, root));

        assertThat(refused.path("message").asString()).contains("known", "summary");
        assertThat(refused.path("next").asString()).contains("task 에 적는다");
        assertThat(subtasks.findAll()).isEmpty();
    }
}
