package com.bifos.assistant.mcp;

import java.util.Map;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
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

        assertThat(json.readTree(preview.body()).path("error").path("code").asInt()).as("본문: %s", preview.body()).isEqualTo(-32602);
        assertThat(json.readTree(stop.body()).path("error").path("code").asInt()).as("본문: %s", stop.body()).isEqualTo(-32602);
        assertThat(subtasks.findAll()).isEmpty();

        arguments.put("preview", false);
        ((ObjectNode)arguments.get("steps").get(0)).remove("summary");
        assertThat(result(call("agent_delegate_steps", arguments, root)).path("work_id").asLong()).as("preview: false 는 지금 맡기기다").isPositive();
    }
}
