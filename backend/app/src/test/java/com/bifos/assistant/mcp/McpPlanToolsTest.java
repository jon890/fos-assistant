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
 * 계획 카드를 켠 설정에서 {@code agent_delegate_steps} 의 {@code preview} 가 계획을 만들고 고치며, {@code agent_stop} 의 {@code work_id} 와 인자 없는
 * {@code agent_status} 가 계획을 다루는 것을 실제 {@code /mcp} 경계에서 고정한다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」,
 * 「계획 고치기」, 「계획을 지키는 검사」, 「접기」).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.delegation.plan-preview=true")
class McpPlanToolsTest {
    private static final String SHARED = "plan-shared";
    private static final String TARGET_CODE = "plan-target";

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

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final CountDownLatch release = new CountDownLatch(1);
    private AppUser user;
    private String token;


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


    @Test
    @DisplayName("agent_stop 의 work_id 는 preview 없이 시작한 일 전체를 그만두고 결과 답이 열리지 않게 그만둔 시각을 적는다")
    void stopWorkStopsStartedWork() throws Exception {
        ((StubHermesRunsClient)hermes).beforeAwait(() -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        String root = McpCallSigner.newRoot();
        turn(root);
        ObjectNode started = json.createObjectNode();
        started.set("steps", json.createArrayNode().add(json.createObjectNode().put("key", "a").put("name", "숙소 찾기")
            .put("agent_code", TARGET_CODE).put("task", "숙소를 찾아 줘")));
        long workId = result(call("agent_delegate_steps", started, root)).path("work_id").asLong();

        JsonNode stopped = result(call("agent_stop", json.createObjectNode().put("work_id", workId), root));

        assertThat(stopped.path("result").asString()).isEqualTo("STOPPED");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).allSatisfy(row -> {
            assertThat(row.status()).isEqualTo(SubtaskStatus.STOPPED);
            assertThat(row.workStoppedAt()).as("결과 답을 열지 않는 그만둔 일이다").isNotNull();
        });
    }


    @Test
    @DisplayName("다른 사용자의 실제 계획 번호로 agent_stop 과 고치기를 부르면 없는 번호와 같고 그 계획은 그대로다")
    void otherUsersPlanIsNotFound() throws Exception {
        AppUser other = users.save(AppUser.of("plan-b@example.com", "나", 1L, UserRole.MEMBER));
        String otherRoot = McpCallSigner.newRoot();
        Conversation otherConversation = conversations.save(Conversation.startedBy(other.id(), "남의 계획",
            agents.findByCode(TARGET_CODE).orElseThrow().id(), Instant.now()));
        McpCallSigner.running(executions, other.id(), otherConversation.id(), SHARED, otherRoot);
        long otherPlan = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(0)), otherRoot)).path("work_id").asLong();
        String root = McpCallSigner.newRoot();
        turn(root);

        JsonNode stop = refusal(call("agent_stop", json.createObjectNode().put("work_id", otherPlan), root));
        JsonNode edit = refusal(call("agent_delegate_steps", plan(otherPlan, threeSteps(), questions(0)), root));

        assertThat(stop.path("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(edit.path("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(otherPlan)).hasSize(3).extracting(DelegatedSubtask::status)
            .containsOnly(SubtaskStatus.PLANNED);
    }


    @Test
    @DisplayName("preview 로 셋을 넘기면 줄이 PLANNED 로 저장되고 실행 없이 계획을 보였다는 note 를 돌려준다")
    void previewSavesPlanWithoutRunning() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);

        JsonNode planned = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(2)), root));

        long workId = planned.path("work_id").asLong();
        assertThat(planned.path("status").asString()).isEqualTo("PLANNED");
        assertThat(planned.path("note").asString()).contains("이대로 시작");
        assertThat(planned.path("subtasks")).hasSize(3);
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        assertThat(rows).extracting(DelegatedSubtask::status).containsOnly(SubtaskStatus.PLANNED);
        assertThat(planned.path("subtasks")).extracting(line -> line.path("subtask_id").asLong())
            .containsExactlyElementsOf(rows.stream().map(DelegatedSubtask::id).toList());
        assertThat(((StubHermesRunsClient)hermes).received()).as("맡은 에이전트에게 아무것도 가지 않는다").isEmpty();

        JsonNode status = result(call("agent_status", json.createObjectNode(), root));
        assertThat(status.path("works")).singleElement()
            .satisfies(work -> assertThat(work.path("subtasks").get(0).path("status").asString()).isEqualTo("PLANNED"));
    }


    @Test
    @DisplayName("질문이 넷인 계획은 아무것도 저장하지 않고 고칠 칸을 담아 거절한다")
    void refusesFourQuestions() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);

        JsonNode refused = refusal(call("agent_delegate_steps", plan(null, threeSteps(), questions(4)), root));

        assertThat(refused.path("code").asString()).isEqualTo("INVALID_STEPS");
        assertThat(refused.path("message").asString()).contains("questions");
        assertThat(subtasks.findAll()).isEmpty();
    }


    @Test
    @DisplayName("같은 work_id 와 preview 로 고치면 같은 일 번호이고, preview 없는 work_id 더하기는 PLAN_NOT_STARTED 로 거절한다")
    void editsPlanAndRefusesPlainAppend() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        long workId = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(1)), root)).path("work_id").asLong();
        ArrayNode two = json.createArrayNode().add(step("a", "숙소 한 곳만 보기")).add(step("b", "예약 직전까지").set("after", keys("a")));

        JsonNode edited = result(call("agent_delegate_steps", plan(workId, two, questions(1)), root));
        ObjectNode append = json.createObjectNode();
        append.set("steps", json.createArrayNode().add(json.createObjectNode().put("key", "c").put("name", "하나 더").put("agent_code", TARGET_CODE)
            .put("task", "하나 더 한다")));
        append.put("work_id", workId);
        JsonNode refused = refusal(call("agent_delegate_steps", append, root));

        assertThat(edited.path("work_id").asLong()).isEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(2).extracting(DelegatedSubtask::status)
            .containsOnly(SubtaskStatus.PLANNED);
        assertThat(refused.path("code").asString()).isEqualTo("PLAN_NOT_STARTED");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(2);
    }


    @Autowired
    WorkPlanStarts starts;


    @Test
    @DisplayName("agent_plan_start 는 단추를 누르기 전에는 거절하고 누른 뒤에는 두 번 불러도 한 번만 시작한다")
    void startsOnlyAfterUserRequest() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        var planned = plan(null, threeSteps(), questions(0)).put("login_check", true);
        long workId = result(call("agent_delegate_steps", planned, root)).path("work_id").asLong();
        var request = json.createObjectNode().put("work_id", workId);

        var refused = refusal(call("agent_plan_start", request, root));
        assertThat(refused.path("code").asString()).isEqualTo("PLAN_CLOSED");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::status).containsOnly(SubtaskStatus.PLANNED);

        var owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        var plannedAt = subtasks.findById(workId).orElseThrow().plannedAt();
        starts.request(owner, origin.conversationId(), workId, plannedAt, Map.of(), () -> {
        });
        assertThat(result(call("agent_plan_start", request, root)).path("work_id").asLong()).isEqualTo(workId);
        assertThat(result(call("agent_plan_start", request, root)).path("work_id").asLong()).isEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).noneMatch(row -> row.status() == SubtaskStatus.PLANNED);
    }


    @Test
    @DisplayName("agent_stop 의 work_id 는 시작하지 않은 계획을 접고, 없는 번호는 NOT_FOUND 다")
    void stopWorkFoldsPlan() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        long workId = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(0)), root)).path("work_id").asLong();

        JsonNode stopped = result(call("agent_stop", json.createObjectNode().put("work_id", workId), root));
        JsonNode missing = refusal(call("agent_stop", json.createObjectNode().put("work_id", workId + 100_000), root));

        assertThat(stopped.path("result").asString()).isEqualTo("STOPPED");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::status).containsOnly(SubtaskStatus.UNSTARTED);
        assertThat(missing.path("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(result(call("agent_status", json.createObjectNode(), root)).path("works")).isEmpty();
    }


    @Test
    @DisplayName("agent_code 를 비운 단계는 계획을 만든 turn 의 에이전트가 맡는다")
    void emptyAgentCodeMeansTurnAgent() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution origin = turn(root);
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        jdbc.update("UPDATE agent_execution SET agent_id = ? WHERE id = ?", agentId, origin.id());
        ObjectNode self = json.createObjectNode().put("key", "cart").put("name", "장바구니 담기").put("summary", "두유 한 박스를 담는다")
            .put("task", "두유 한 박스를 장바구니에 담는다");

        long workId = result(call("agent_delegate_steps", plan(null, json.createArrayNode().add(self), questions(0)), root))
            .path("work_id").asLong();

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).singleElement()
            .satisfies(row -> assertThat(row.agentId()).isEqualTo(agentId));
    }


    @Test
    @DisplayName("사용자 메시지가 없는 실행에서 원문을 요청하면 계획을 저장하지 않고 고칠 방법을 준다")
    void refusesOriginalWithoutUserMessage() throws Exception {
        var target = agents.findByCode(TARGET_CODE).orElseThrow();
        target.changeAccess(true, AgentVisibility.PRIVATE, user.id());
        agents.saveAndFlush(target);
        String root = McpCallSigner.newRoot();
        turn(root);

        var requested = plan(null, threeSteps(), questions(0)).put("with_user_message", true);
        JsonNode refusal = refusal(call("agent_delegate_steps", requested, root));

        assertThat(refusal.path("code").asString()).isEqualTo("ORIGINAL_UNAVAILABLE");
        assertThat(refusal.path("message").asString()).contains("사용자가 보낸 글", "with_user_message 없이");
        assertThat(subtasks.findAll()).isEmpty();
    }


    private AgentExecution turn(String root) {
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "계획", agentId, Instant.now()));
        return McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
    }


    private ArrayNode threeSteps() {
        return json.createArrayNode()
            .add(step("find", "숙소 찾고 비교하기"))
            .add(step("book", "예약 직전까지 진행").set("after", keys("find")))
            .add(step("note", "정리해 알리기").set("after", keys("book")));
    }


    private ObjectNode step(String key, String name) {
        return json.createObjectNode().put("key", key).put("name", name).put("summary", name + " 한 줄").put("agent_code", TARGET_CODE)
            .put("task", name + " 를 한다");
    }


    private ArrayNode keys(String... values) {
        ArrayNode array = json.createArrayNode();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }


    private ArrayNode questions(int count) {
        ArrayNode array = json.createArrayNode();
        for (int index = 0; index < count; index++) {
            ObjectNode question = json.createObjectNode().put("key", "q" + index).put("label", "질문 " + index);
            question.set("chips", keys("예", "상관없음"));
            array.add(question);
        }
        return array;
    }


    private ObjectNode plan(Long workId, ArrayNode steps, ArrayNode questions) {
        ObjectNode arguments = json.createObjectNode().put("preview", true);
        arguments.set("steps", steps);
        arguments.set("questions", questions);
        arguments.set("known", keys("가족 넷"));
        if (workId != null) {
            arguments.put("work_id", workId);
        }
        return arguments;
    }


    private HttpResponse<String> call(String tool, ObjectNode arguments, String root) throws Exception {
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


    private JsonNode result(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", response.body()).isFalse();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private JsonNode refusal(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", response.body()).isTrue();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private static String profileOf(String code) {
        return "profile-of-" + code;
    }
}
