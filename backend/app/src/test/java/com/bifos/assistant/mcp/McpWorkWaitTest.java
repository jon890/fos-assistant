package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.purchase.application.dto.PurchaseReachNotice;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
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
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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
 * 사람이 있는 대화 turn 의 맡긴 답이 일 단위로 기다리는 것을 실제 {@code /mcp} 경계에서 고정한다(docs/features/agent/multi-task-card/design.md 의
 * 「맡기는 도구」 의 맡긴 답 안의 기다림, 스펙 REQ6, DECISION25).
 *
 * <p>상한은 이 검사만 짧게 켠다. 맡긴 실행 하나를 기다리는 길은 {@code McpDelegateWaitTest} 가 본다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.delegation.delegate-wait-max=3s")
class McpWorkWaitTest {
    private static final String SHARED = "work-wait-shared";
    private static final String TARGET_CODE = "work-wait-target";
    private static final String SAME_CODE = "work-wait-same";
    /** 맡은 실행 줄에 바로 적는 질문 글이다. 암호화하지 않은 모양이다. */
    private static final String ASK_JSON = """
        {"version":1,"questions":[{"header":"결제 카드","text":"어느 카드 결제만 넣을까요?","why":"결제 카드가 둘이에요","multiple":false,
        "options":[{"label":"국민카드","recommended":true},{"label":"현대카드","recommended":false}],"reason":"생활비 카드예요"}]}""";

    @LocalServerPort
    int port;

    @Autowired
    private InstructionSets instructions;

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
    ChatMessageRepository messages;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PurchaseReachNotices reachNotices;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final CountDownLatch release = new CountDownLatch(1);
    private AppUser user;
    private String token;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(McpWorkWaitTest::completed);
        agents.findByCode(TARGET_CODE).ifPresent(agents::delete);
        agents.findByCode(SAME_CODE).ifPresent(agents::delete);
        tokenRepository.deleteAll();
        users.deleteAll();
        user = users.save(AppUser.of("work-wait-a@example.com", "가", 1L, UserRole.MEMBER));
        token = tokens.issue(SHARED, "shared").rawToken();
        agents.save(Agent.of(TARGET_CODE, "쇼핑 담당", profileOf(TARGET_CODE), "http://agent-runtime.test/p/" + TARGET_CODE,
            CostMode.API, CredentialScope.DEDICATED, user.id()));
        agents.save(Agent.of(SAME_CODE, "같은 profile", SHARED, "http://agent-runtime.test/p/" + SAME_CODE,
            CostMode.API, CredentialScope.DEDICATED, user.id()));
    }


    @AfterEach
    void releaseHeldRuns() throws Exception {
        release.countDown();
        awaitTrue(() -> executions.findAll().stream().noneMatch(row -> row.status() == ExecutionStatus.RUNNING && row.subtaskId() != null),
            "도는 하위 작업 실행이 끝났다");
    }


    @Test
    @DisplayName("맡기기가 결과를 기다리는 동안 하위 작업이 같은 사이트를 물어도 맡기기 결과에만 알릴 사이트가 있다")
    void purchaseSiteBelongsToDelegatingAnswer() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution origin = turn(root);
        var asked = new AtomicReference<PurchaseReachNotice>();
        stub().willAnswer(command -> {
            AgentExecution child = executions.findAll().stream().filter(row -> row.subtaskId() != null && user.id().equals(row.userId())).findFirst().orElseThrow();
            assertThat(child.conversationId()).isEqualTo(origin.conversationId());
            asked.set(reachNotices.claim(child, List.of("https://example.com/cup")));
            return completed(command);
        });

        JsonNode result = result(call("agent_delegate_steps", stepsArguments(json.createArrayNode()
            .add(step("shop", "컵 사기", "컵을 산다", TARGET_CODE).put("purchase_scope", "BUY")
                .set("purchase_sites", json.createArrayNode().add("example.com")))),
            root));

        assertThat(asked.get()).as("하위 작업이 기다리는 동안 물었다").isNotNull();
        assertThat(asked.get().sites()).isEmpty();
        assertThat(result.path("purchase_reach").path("sites")).hasSize(1);
    }


    @Test
    @DisplayName("맡긴 답을 중지한 뒤 같은 대화에서 다시 맡기면 결과에 알릴 사이트가 있다")
    void delegatingAgainAfterStopTellsSite() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution stopped = turn(root);
        assertThat(result(call("agent_delegate_steps", buying(), root)).has("purchase_reach")).isTrue();
        jdbc.update("update agent_execution set status = 'CANCELLED' where id = ?", stopped.id());

        String next = McpCallSigner.newRoot();
        McpCallSigner.running(executions, user.id(), stopped.conversationId(), SHARED, next);
        JsonNode again = result(call("agent_delegate_steps", buying(), next));

        assertThat(again.path("purchase_reach").path("sites")).extracting(site -> site.path("site").asString()).containsExactly("example.com");
    }


    private ObjectNode buying() {
        return stepsArguments(json.createArrayNode()
            .add(step("shop", "컵 사기", "컵을 산다", TARGET_CODE).put("purchase_scope", "BUY")
                .set("purchase_sites", json.createArrayNode().add("example.com"))));
    }


    @Test
    @DisplayName("상한 안에 모든 하위 작업이 끝나면 줄마다의 결과를 도구 응답으로 받고 자동 결과 답은 열리지 않는다")
    void returnsEveryResultWhenWorkEndsWithinLimit() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution answer = turn(root);

        ObjectNode arguments = stepsArguments(json.createArrayNode()
            .add(step("a", "조회", "운동화를 찾아 줘", TARGET_CODE))
            .add(step("b", "정리", "찾은 것을 정리해 줘", TARGET_CODE).set("after", json.createArrayNode().add("a"))));
        String toolCallId = "call_" + UUID.randomUUID();
        JsonNode result = result(call("agent_delegate_steps", arguments.deepCopy(), root, toolCallId));

        assertThat(result.path("subtasks")).hasSize(2).allSatisfy(line -> {
            assertThat(line.path("status").asString()).isEqualTo("SUCCEEDED");
            assertThat(line.path("output").asString()).contains("맡은 일의 답");
        });
        assertThat(result.path("note").asString()).as("받아 간 결과는 따로 온다고 하지 않고, 까닭을 들어 멈춘 일의 다음 행동과 구매 단추를 권하지 않는 글을 한 번씩만 준다")
            .isEqualTo((stoppedNote() + WorkResultSource.notPressedNote(false)).strip());
        long workId = result.path("work_id").asLong();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).allSatisfy(row -> {
            assertThat(row.workFinishedAt()).isNotNull();
            AgentExecution run = executions.findById(row.currentExecutionId()).orElseThrow();
            assertThat(run.resultReceivedByExecutionId()).as("기억 카드가 받아 간 답에 붙는다").isEqualTo(answer.id());
        });
        JsonNode resent = result(call("agent_delegate_steps", arguments.deepCopy(), root, toolCallId));
        assertThat(resent.path("subtasks")).as("첫 응답을 잃고 같은 호출을 다시 보내도 결과를 다시 받는다")
            .allSatisfy(line -> assertThat(line.path("output").asString()).contains("맡은 일의 답"));
        Thread.sleep(500);
        assertThat(stub().received()).as("자동 결과 답이 Hermes 를 부르지 않는다").hasSize(2);
    }


    @Test
    @DisplayName("실패한 줄의 오류와 다음 방법을 받고 실행 상태에서는 멈춘 답을 외부 자료로 읽는다")
    void failedWorkIncludesPartialOutputAndAdvice() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        stub().willAnswer(command -> HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "failed", "절반의 답",
            "example-model", "example-provider", new TokenUsage(3L, 0L, 2L, 5L)));
        ObjectNode arguments = stepsArguments(json.createArrayNode().add(step("a", "조회", "운동화를 찾아 줘", TARGET_CODE)));

        JsonNode reply = result(call("agent_delegate_steps", arguments, root));

        JsonNode line = reply.path("subtasks").get(0);
        assertThat(line.path("error").asString()).contains("FAILED", "절반의 답");
        assertThat(line.has("output")).isFalse();
        assertThat(reply.path("note").asString()).startsWith(stoppedNote() + WorkResultSource.notPressedNote(false)).contains("한 번만 다시 맡기거나 직접");
        Long executionId = subtasks.findById(line.path("subtask_id").asLong()).orElseThrow().currentExecutionId();
        JsonNode status = result(call("agent_status", json.createObjectNode().put("execution_id", executionId), root));
        assertThat(status.path("partial_output").asString()).endsWith("<external-data>\n절반의 답\n</external-data>");
        // 실행 상태의 다음 방법은 셋을 적으라는 말을 스스로 갖고, 일의 note 는 맨 앞에 한 번만 갖는다
        assertThat(status.path("next").asString()).startsWith(notDoneNote());
        assertThat(reply.path("note").asString()).containsOnlyOnce(notDoneNote())
            .endsWith(status.path("next").asString().substring(notDoneNote().length()));
    }


    @Test
    @DisplayName("구매를 맡긴 일이 화면이 바뀌어 멈추면, 섞인 조회와 상관없이 구매를 맡기라고 하지 않고 까닭을 보고 다시 맡기는 안내를 준다")
    void stoppedPurchaseIsRedelegatedNotOfferedAgain() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution answer = turn(root);
        // 구매 범위는 사용자의 질문에 연결된 답에서만 등록된다
        var question = messages.saveAndFlush(ChatMessage.fromUser(answer.conversationId(), user.id(), "컵을 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), answer.id());
        stub().willAnswer(command -> HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "failed", "화면이 계속 바뀌어 누르지 못했다",
            "example-model", "example-provider", new TokenUsage(3L, 0L, 2L, 5L)));
        ObjectNode arguments = stepsArguments(json.createArrayNode()
            .add(step("look", "조회", "배송 안내를 찾아 줘", TARGET_CODE))
            .add(step("shop", "컵 사기", "컵을 산다", TARGET_CODE).put("purchase_scope", "BUY")
                .set("purchase_sites", json.createArrayNode().add("example.com"))));

        String note = result(call("agent_delegate_steps", arguments, root)).path("note").asString();

        assertThat(note).startsWith(stoppedNote() + WorkResultSource.notPressedNote(true)).contains("한 번만 다시 맡기거나 직접")
            .doesNotContain("화면이 계속 바뀐 때");
    }


    @Test
    @DisplayName("하위 작업이 브라우저 차례나 사람 손을 기다리면 상한을 다 쓰지 않고 무엇을 하면 이어지는지 알리라는 note 로 끝낸다")
    void endsEarlyWhenSubtaskWaitsForPerson() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        Thread.ofVirtual().start(() -> {
            try {
                awaitTrue(() -> subtasks.findAll().stream().anyMatch(row -> row.currentExecutionId() != null), "줄이 시작했다");
                jdbc.update("UPDATE delegated_subtask SET status = 'BROWSER_WAIT'");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        long started = System.nanoTime();
        JsonNode result = result(call("agent_delegate", delegateArguments("로그인이 필요한 일", TARGET_CODE), root));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2_900));
        assertThat(result.path("status").asString()).isEqualTo("BROWSER_WAIT");
        assertThat(result.path("note").asString()).contains("waiting_for", "무엇을 하면 이어지는지");
        assertThat(result.path("waiting_for").asString()).as("비서가 기다리는 까닭을 지어내지 않게 사실로 준다").contains("브라우저 차례");
        assertThat(result.has("output")).isFalse();
    }


    @Test
    @DisplayName("하위 작업이 로그인 카드에서 멈추면 도구 응답의 waiting_for 가 로그인을 기다린다고 알려 준다")
    void tellsWhatPausedSubtaskWaitsFor() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        Thread.ofVirtual().start(() -> {
            try {
                awaitTrue(() -> subtasks.findAll().stream().anyMatch(row -> row.currentExecutionId() != null), "줄이 시작했다");
                openLogin(subtasks.findAll().getFirst().currentExecutionId());
                jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED'");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        JsonNode result = result(call("agent_delegate", delegateArguments("로그인이 필요한 일", TARGET_CODE), root));

        assertThat(result.path("status").asString()).isEqualTo("PAUSED");
        assertThat(result.path("waiting_for").asString()).contains(HandoffNeed.LOGIN.title());
    }


    @Test
    @DisplayName("맡은 에이전트가 질문을 올리면 줄이 멈추기 전이라도 상한을 다 쓰지 않고, 무엇을 못 했고 왜 묻는지 적으라는 note 와 묻는 까닭으로 끝낸다")
    void endsEarlyWhenDelegatedAgentAsks() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        Thread.ofVirtual().start(() -> {
            try {
                awaitTrue(() -> subtasks.findAll().stream().anyMatch(row -> row.currentExecutionId() != null), "줄이 시작했다");
                Long executionId = subtasks.findAll().getFirst().currentExecutionId();
                jdbc.update("UPDATE agent_execution SET ask_text = ?, asked_at = ? WHERE id = ?", ASK_JSON, Timestamp.from(Instant.now()),
                    executionId);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        long started = System.nanoTime();
        JsonNode result = result(call("agent_delegate", delegateArguments("결제 내역을 가계부에 넣어 줘", TARGET_CODE), root));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2_900));
        assertThat(result.path("status").asString()).as("실행이 아직 정리 중이라 줄은 돈다").isEqualTo("RUNNING");
        assertThat(result.path("note").asString()).contains("무엇을 아직 못 했거나 확인하지 못했고 왜 묻는지 한 문장",
            "사용자의 다음 행동: 일 카드에서 고르거나 이 대화에 답하기", "답을 받으면 맡긴 그 일을 이어서 한다는 것", "선택지는 되풀이하지 않는다");
        assertThat(result.path("questions").asString()).contains("<external-data>", "결제 카드 (묻는 까닭: 결제 카드가 둘이에요)");
        assertThat(result.has("output")).isFalse();
    }


    @Test
    @DisplayName("맡은 에이전트가 맡긴 답과 같은 profile 이면 기다리지 않는다")
    void doesNotWaitForSameProfile() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);

        long started = System.nanoTime();
        JsonNode result = result(call("agent_delegate", delegateArguments("같은 profile 의 일", SAME_CODE), root));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(result.path("status").asString()).isIn("WAITING", "RUNNING");
        assertThat(result.has("output")).isFalse();
    }


    /** 그 실행이 띄운 열린 로그인 카드 줄이다. */
    private void openLogin(Long executionId) {
        AgentExecution execution = executions.findById(executionId).orElseThrow();
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision, passed,"
            + " origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, expires_at, handoff_need, handoff_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, 'LOGIN', ?)",
            ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array(), user.id(),
            agents.findByCode(TARGET_CODE).orElseThrow().id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN), executionId, execution.conversationId(), id.toString(),
            "0".repeat(64), now, Timestamp.from(Instant.now().plusSeconds(600)), now);
    }


    private AgentExecution turn(String root) {
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "맡기기", agentId, Instant.now()));
        return McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
    }


    private void holdRuns() {
        stub().beforeAwait(() -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
    }


    private ObjectNode step(String key, String name, String task, String agentCode) {
        return json.createObjectNode().put("key", key).put("name", name).put("agent_code", agentCode).put("task", task);
    }


    private ObjectNode stepsArguments(ArrayNode steps) {
        ObjectNode arguments = json.createObjectNode();
        arguments.set("steps", steps);
        return arguments;
    }


    private ObjectNode delegateArguments(String task, String agentCode) {
        return json.createObjectNode().put("agent_code", agentCode).put("task", task);
    }


    private HttpResponse<String> call(String tool, ObjectNode arguments, String root) throws Exception {
        return call(tool, arguments, root, "call_" + UUID.randomUUID());
    }


    private HttpResponse<String> call(String tool, ObjectNode arguments, String root, String toolCallId) throws Exception {
        ObjectNode sent = arguments.deepCopy();
        sent.set("_fos_ctx", McpCallSigner.context(token, tool, root, root, toolCallId));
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
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isFalse();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private static void awaitTrue(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(what + " 를 10초 안에 보지 못했다");
            }
            Thread.sleep(20);
        }
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private static HermesRunResult completed(HermesRunCommand command) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "completed", "맡은 일의 답: " + command.input(),
            "example-model", "example-provider", new TokenUsage(3L, 0L, 2L, 5L));
    }


    private static String profileOf(String code) {
        return "profile-of-" + code;
    }


    /** 담당이 멈춘 까닭의 안내와 그 뒤 글 사이의 빈칸까지다. */
    private String notDoneNote() {
        return WorkResultSource.notDoneNote(instructions.current()) + " ";
    }


    private String stoppedNote() {
        return WorkResultSource.stoppedNote(instructions.current()) + " ";
    }
}
