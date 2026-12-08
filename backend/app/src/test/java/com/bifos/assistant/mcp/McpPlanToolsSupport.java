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
 * 계획 도구 통합 테스트가 함께 쓰는 사용자, 에이전트, turn 과 {@code /mcp} 호출이다. 계획 보이기 설정은 테스트 클래스가 정한다.
 */
abstract class McpPlanToolsSupport {
    static final String SHARED = "plan-shared";
    static final String TARGET_CODE = "plan-target";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRepository;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    final HttpClient client = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    final CountDownLatch release = new CountDownLatch(1);
    AppUser user;
    String token;


    @BeforeEach
    void setUp() {
        ((StubHermesRunsClient)hermes).reset();
        // 시작한 일의 실행이 끝을 받아 RUNNING 으로 남지 않게 한다. 남으면 같은 DB 를 쓰는 다음 테스트 클래스의 정리가 기다리다 실패한다
        ((StubHermesRunsClient)hermes).willAnswer(command -> HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "completed",
            "맡은 일의 답", "example-model", "example-provider", new TokenUsage(3L, 0L, 2L, 5L)));
        jdbc.update("DELETE FROM delegated_subtask");
        McpCallSigner.clearRuns(jdbc, List.of(SHARED, profileOf(TARGET_CODE)));
        agents.findByCode(TARGET_CODE).ifPresent(agents::delete);
        tokenRepository.deleteAll();
        users.deleteAll();
        user = users.save(AppUser.of("plan-a@example.com", "가", 1L, UserRole.MEMBER));
        token = tokens.issue(SHARED, "shared").rawToken();
        agents.save(Agent.of(TARGET_CODE, "쇼핑 담당", profileOf(TARGET_CODE), "http://agent-runtime.test/p/" + TARGET_CODE,
            CostMode.API, CredentialScope.DEDICATED, AgentVisibility.GROUP, user.id()));
    }


    @AfterEach
    void foldPlans() throws Exception {
        release.countDown();
        // 하위 작업 실행은 가상 스레드에서 돈다. 다음 검사의 준비가 줄을 지우기 전에 끝나야 한다
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (executions.findAll().stream().anyMatch(row -> row.status() == ExecutionStatus.RUNNING && row.subtaskId() != null)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("도는 하위 작업 실행이 10초 안에 끝나지 않았다");
            }
            Thread.sleep(20);
        }
        jdbc.update("DELETE FROM delegated_subtask");
    }


    AgentExecution turn(String root) {
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "계획", agentId, Instant.now()));
        return McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
    }


    ArrayNode threeSteps() {
        return json.createArrayNode()
            .add(step("find", "숙소 찾고 비교하기"))
            .add(step("book", "예약 직전까지 진행").set("after", keys("find")))
            .add(step("note", "정리해 알리기").set("after", keys("book")));
    }


    ObjectNode step(String key, String name) {
        return json.createObjectNode().put("key", key).put("name", name).put("summary", name + " 한 줄").put("agent_code", TARGET_CODE)
            .put("task", name + " 를 한다");
    }


    ArrayNode keys(String... values) {
        ArrayNode array = json.createArrayNode();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }


    ArrayNode questions(int count) {
        ArrayNode array = json.createArrayNode();
        for (int index = 0; index < count; index++) {
            ObjectNode question = json.createObjectNode().put("key", "q" + index).put("label", "질문 " + index);
            question.set("chips", keys("예", "상관없음"));
            array.add(question);
        }
        return array;
    }


    ObjectNode plan(Long workId, ArrayNode steps, ArrayNode questions) {
        ObjectNode arguments = json.createObjectNode().put("preview", true);
        arguments.set("steps", steps);
        arguments.set("questions", questions);
        arguments.set("known", keys("가족 넷"));
        if (workId != null) {
            arguments.put("work_id", workId);
        }
        return arguments;
    }


    HttpResponse<String> call(String tool, ObjectNode arguments, String root) throws Exception {
        ObjectNode sent = arguments.deepCopy();
        sent.set("_fos_ctx", McpCallSigner.context(token, tool, root, root, "call_" + UUID.randomUUID()));
        ObjectNode params = json.createObjectNode();
        params.put("name", tool);
        params.set("arguments", sent);
        ObjectNode request = json.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);
        return client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }


    JsonNode result(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", response.body()).isFalse();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    JsonNode refusal(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", response.body()).isTrue();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    static String profileOf(String code) {
        return "profile-of-" + code;
    }
}
