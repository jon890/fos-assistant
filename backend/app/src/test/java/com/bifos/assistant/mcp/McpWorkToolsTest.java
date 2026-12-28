package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 사람이 있는 대화 turn 의 맡기기 도구가 일을 만들고 묻고 그만두는 것을 실제 {@code /mcp} 경계에서 고정한다(docs/features/agent/multi-task-card/design.md
 * 의 「맡기는 도구」, 스펙 REQ1, REQ7).
 *
 * <p>기다림 상한은 {@code application-test.yml} 의 0 이라 맡긴 답이 기다리지 않는다. 일 단위 기다림은 {@code McpWorkWaitTest} 가 본다.
 */
@BackendIntegrationTest
class McpWorkToolsTest {
    private static final String SHARED = "work-shared";
    private static final String TARGET_CODE = "work-target";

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
    WorkViews views;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final CountDownLatch release = new CountDownLatch(1);
    private AppUser user;
    private String token;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(McpWorkToolsTest::completed);
        agents.findByCode(TARGET_CODE).ifPresent(agents::delete);
        tokenRepository.deleteAll();
        users.deleteAll();
        user = users.save(AppUser.of("work-a@example.com", "가", 1L, UserRole.MEMBER));
        token = tokens.issue(SHARED, "shared").rawToken();
        agents.save(Agent.of(TARGET_CODE, "쇼핑 담당", profileOf(TARGET_CODE), "http://agent-runtime.test/p/" + TARGET_CODE,
            CostMode.API, CredentialScope.DEDICATED, user.id()));
    }


    @AfterEach
    void releaseHeldRuns() throws Exception {
        release.countDown();
        // 이번 검사가 맡긴 하위 작업이 다음 검사 준비에서 줄을 지우기 전에 끝나야 한다.
        awaitTrue(() -> executions.findAll().stream()
            .noneMatch(row -> user.id().equals(row.userId()) && row.status() == ExecutionStatus.RUNNING && row.subtaskId() != null),
            "도는 하위 작업 실행이 끝났다");
    }


    @Autowired
    ChatMessageRepository messages;


    @Test
    @DisplayName("바로 맡기기에서 일반 단계의 구매 범위를 생략해도 되고 구매 단계에만 처음 맡긴 범위를 기록한다")
    void optionalPurchaseScope() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵 주문서를 준비해 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());
        var steps = json.createArrayNode().add(step("find", "컵 찾기", "컵을 찾는다"))
            .add(step("shop", "컵 찾기", "컵을 찾는다").put("purchase_scope", "PREPARE"));

        long id = result(call("agent_delegate_steps", stepsArguments(steps), root)).path("work_id").asLong();

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(id)).extracting(DelegatedSubtask::purchaseScope)
            .containsExactly(null, PurchaseScope.PREPARE);
    }


    @Test
    @DisplayName("결제까지 맡기면 말한 사이트를 결과에 한 번만 알리고, 거절된 맡기기 뒤에는 다시 알리며, 사이트 칸의 모양이 틀려도 그대로 맡긴다")
    void tellsUnpaidSiteWhenBuying() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        var sites = json.createArrayNode().add("www.example.com").add(3);
        var refused = json.createArrayNode().add(step("shop", "컵 사기", "컵을 산다").put("purchase_scope", "BUY").set("purchase_sites", sites));
        ((ObjectNode)refused.get(0)).set("after", json.createArrayNode().add("none"));
        refusal(call("agent_delegate_steps", stepsArguments(refused), root));

        var buy = json.createArrayNode().add(step("shop", "컵 사기", "컵을 산다").put("purchase_scope", "BUY").set("purchase_sites", sites));
        JsonNode told = result(call("agent_delegate_steps", stepsArguments(buy), root)).path("purchase_reach");
        assertThat(told.path("sites")).extracting(site -> site.path("site").asString()).containsExactly("example.com");
        assertThat(told.path("instruction").asString()).isNotBlank();

        assertThat(result(call("agent_delegate_steps", stepsArguments(buy), root)).has("purchase_reach")).isFalse();
        var broken = json.createArrayNode().add(step("shop", "컵 사기", "컵을 산다").put("purchase_scope", "BUY").put("purchase_sites", "example.org"));
        assertThat(result(call("agent_delegate_steps", stepsArguments(broken), root)).has("work_id")).isTrue();
    }


    @Test
    @DisplayName("조회나 주문서 준비까지만 맡기면 사이트를 말해도 알리지 않는다")
    void doesNotTellWithoutBuying() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        for (String scope : List.of("LOOKUP", "PREPARE")) {
            var steps = json.createArrayNode().add(step("shop", "컵 찾기", "컵을 찾는다").put("purchase_scope", scope)
                .set("purchase_sites", json.createArrayNode().add("example.com")));
            assertThat(result(call("agent_delegate_steps", stepsArguments(steps), root)).has("purchase_reach")).as(scope).isFalse();
        }
    }


    @Test
    @DisplayName("바로 맡기기에서 알 수 없는 구매 범위는 일을 저장하기 전에 입력 오류로 거절한다")
    void invalidPurchaseScope() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        var steps = json.createArrayNode().add(step("shop", "컵 찾기", "컵을 찾는다").put("purchase_scope", "PAY"));

        var response = call("agent_delegate_steps", stepsArguments(steps), root);

        assertThat(McpInvalidParams.is(json.readTree(response.body()))).isTrue();
        assertThat(subtasks.findAll()).isEmpty();
    }


    @Test
    @DisplayName("하위 작업 셋을 넘기면 일 하나와 줄 셋이 생기고, 같은 호출을 다시 보내면 같은 일을 돌려준다")
    void stepsMakeOneWorkAndSameCallReturnsSameWork() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        String toolCallId = "call_" + UUID.randomUUID();
        ArrayNode steps = json.createArrayNode()
            .add(step("a", "올리브영 조회", "올리브영 결제 내역을 찾아 줘"))
            .add(step("b", "쿠팡 조회", "쿠팡 결제 내역을 찾아 줘"))
            .add(step("c", "가계부에 넣기", "두 결과를 가계부에 넣어 줘").set("after", json.createArrayNode().add("a").add("b")));

        JsonNode first = result(call("agent_delegate_steps", stepsArguments(steps), root, toolCallId));
        JsonNode again = result(call("agent_delegate_steps", stepsArguments(steps), root, toolCallId));

        long workId = first.path("work_id").asLong();
        assertThat(again.path("work_id").asLong()).isEqualTo(workId);
        assertThat(first.path("subtasks")).hasSize(3);
        assertThat(first.path("subtasks").get(2).path("after")).hasSize(2);
        assertThat(first.path("subtasks")).extracting(line -> line.path("name").asString())
            .containsExactly("올리브영 조회", "쿠팡 조회", "가계부에 넣기");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(3);
        assertThat(subtasks.findAll()).hasSize(3);
        awaitTrue(() -> subtasks.findByWorkIdOrderBySeqAsc(workId).stream()
            .allMatch(row -> row.status() == SubtaskStatus.SUCCEEDED), "세 줄이 끝났다");
    }


    @Test
    @DisplayName("하위 작업이 8개를 넘거나 after 가 순환하면 아무것도 저장하지 않고 고칠 방법을 담아 거절한다")
    void refusesTooManyStepsAndCycleWithoutSaving() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        ArrayNode nine = json.createArrayNode();
        for (int i = 1; i <= 9; i++) {
            nine.add(step("s" + i, "조회 " + i, "찾아 줘 " + i));
        }
        ArrayNode cycle = json.createArrayNode()
            .add(step("a", "앞", "앞 일").set("after", json.createArrayNode().add("b")))
            .add(step("b", "뒤", "뒤 일").set("after", json.createArrayNode().add("a")));

        JsonNode tooMany = refusal(call("agent_delegate_steps", stepsArguments(nine), root));
        JsonNode cyclic = refusal(call("agent_delegate_steps", stepsArguments(cycle), root));

        assertThat(tooMany.path("message").asString()).contains("크게 묶어");
        assertThat(cyclic.path("code").asString()).isNotEmpty();
        assertThat(subtasks.findAll()).isEmpty();
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("하위 작업 실행이 나눠 맡기려 하면 거절하고 agent_delegate 로 맡기라고 안내한다")
    void refusesStepsFromSubtaskRun() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        AgentExecution parent = turn(root);
        long workId = result(call("agent_delegate", delegateArguments("운동화를 찾아 줘"), root)).path("work_id").asLong();
        DelegatedSubtask line = subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
        String subtaskSession = McpCallSigner.newRoot();
        AgentExecution inside = executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(parent.conversationId())
            .parentExecutionId(parent.id())
            .rootExecutionId(parent.id())
            .profileName(SHARED)
            .hermesSessionId(subtaskSession)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), inside.id());

        JsonNode refused = refusal(call("agent_delegate_steps",
            stepsArguments(json.createArrayNode().add(step("a", "조회", "찾아 줘"))), subtaskSession));

        assertThat(refused.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(refused.path("message").asString()).contains("agent_delegate");
        assertThat(subtasks.findAll()).hasSize(1);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", inside.id());
    }


    @Test
    @DisplayName("사람의 turn 이 agent_delegate 로 맡기면 하위 작업 하나인 일이 생기고 응답에 work_id 와 subtask_id 가 있다")
    void delegateFromHumanTurnMakesSingleWork() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution parent = turn(root);

        JsonNode started = result(call("agent_delegate", delegateArguments("운동화를 찾아 줘"), root));

        long workId = started.path("work_id").asLong();
        List<DelegatedSubtask> lines = subtasks.findByWorkIdOrderBySeqAsc(workId);
        assertThat(lines).singleElement().satisfies(line -> {
            assertThat(line.id()).isEqualTo(started.path("subtask_id").asLong());
            assertThat(line.originExecutionId()).isEqualTo(parent.id());
            assertThat(line.conversationId()).isEqualTo(parent.conversationId());
        });
        awaitTrue(() -> subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst().status() == SubtaskStatus.SUCCEEDED, "줄이 끝났다");
    }


    @Test
    @DisplayName("agent_status 는 인자 없이 열린 일 목록을, work_id 로 그 일의 줄을 주고, 다른 대화의 일 번호는 없는 번호와 같다")
    void statusListsOpenWorksAndLinesOfOneWork() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        long workId = result(call("agent_delegate_steps", stepsArguments(json.createArrayNode()
            .add(step("a", "올리브영 조회", "올리브영 결제 내역"))
            .add(step("b", "가계부에 넣기", "가계부에 넣어 줘").set("after", json.createArrayNode().add("a")))), root))
                .path("work_id").asLong();
        String otherRoot = McpCallSigner.newRoot();
        turn(otherRoot);

        JsonNode open = result(call("agent_status", json.createObjectNode(), root));
        JsonNode one = result(call("agent_status", json.createObjectNode().put("work_id", workId), root));
        JsonNode otherConversation = json.readTree(call("agent_status", json.createObjectNode().put("work_id", workId), otherRoot).body());
        JsonNode emptyOther = result(call("agent_status", json.createObjectNode(), otherRoot));

        assertThat(open.path("works")).singleElement().satisfies(work -> assertThat(work.path("work_id").asLong()).isEqualTo(workId));
        assertThat(one.path("subtasks")).extracting(line -> line.path("name").asString()).containsExactly("올리브영 조회", "가계부에 넣기");
        assertThat(one.path("subtasks").get(1).path("status").asString()).isEqualTo("WAITING");
        assertThat(otherConversation.path("result").path("content").get(0).path("text").asString()).contains("NOT_FOUND");
        assertThat(emptyOther.path("works")).isEmpty();
    }


    @Test
    @DisplayName("agent_stop 의 subtask_id 는 그 하위 작업과 그 뒤에 이어지는 하위 작업을 그만둔다")
    void stopSubtaskStopsItAndDependents() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        JsonNode created = result(call("agent_delegate_steps", stepsArguments(json.createArrayNode()
            .add(step("a", "조회", "찾아 줘"))
            .add(step("b", "정리", "정리해 줘").set("after", json.createArrayNode().add("a")))), root));
        long workId = created.path("work_id").asLong();
        long first = created.path("subtasks").get(0).path("subtask_id").asLong();

        JsonNode stopped = result(call("agent_stop", json.createObjectNode().put("subtask_id", first), root));

        assertThat(stopped.path("subtask_id").asLong()).isEqualTo(first);
        assertThat(stopped.path("result").asString()).isEqualTo("STOPPED");
        awaitTrue(() -> subtasks.findByWorkIdOrderBySeqAsc(workId).stream().allMatch(row -> row.status() == SubtaskStatus.STOPPED),
            "두 줄이 그만둠이다");
    }


    @Test
    @DisplayName("다른 사용자나 같은 사용자의 다른 대화는 그 일의 work_id 와 subtask_id 를 없는 번호처럼 받아 묻지도 그만두지도 못한다")
    void otherUserAndOtherConversationCannotReadOrStopWork() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        turn(root);
        JsonNode created = result(call("agent_delegate", delegateArguments("운동화를 찾아 줘"), root));
        long workId = created.path("work_id").asLong();
        long subtaskId = created.path("subtask_id").asLong();
        AppUser other = users.save(AppUser.of("work-b@example.com", "나", 1L, UserRole.MEMBER));
        String otherUserRoot = McpCallSigner.newRoot();
        turn(other, otherUserRoot);
        String otherConversationRoot = McpCallSigner.newRoot();
        turn(otherConversationRoot);

        for (String caller : List.of(otherUserRoot, otherConversationRoot)) {
            JsonNode status = refusal(call("agent_status", json.createObjectNode().put("work_id", workId), caller));
            JsonNode stop = refusal(call("agent_stop", json.createObjectNode().put("subtask_id", subtaskId), caller));
            assertThat(status.path("code").asString()).isEqualTo("NOT_FOUND");
            assertThat(stop.path("code").asString()).isEqualTo("NOT_FOUND");
        }
        assertThat(result(call("agent_status", json.createObjectNode(), otherUserRoot)).path("works")).isEmpty();
        assertThat(subtasks.findById(subtaskId).orElseThrow().status()).isNotEqualTo(SubtaskStatus.STOPPED);
    }


    @Test
    @DisplayName("replaces 를 준 단계는 새 줄을 더하지 않고 그 하위 작업을 같은 자리에서 다시 한다. 다시 하는 줄의 보고는 비고 일 이름은 그대로다")
    void replacesRedoesSameLine() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        AgentExecution origin = turn(root);
        JsonNode created = result(call("agent_delegate_steps", stepsArguments(json.createArrayNode()
            .add(step("a", "조회", "운동화를 찾아 줘"))
            .add(step("b", "정리", "정리해 줘").set("after", json.createArrayNode().add("a")))).put("title", "운동화 고르기"), root));
        long workId = created.path("work_id").asLong();
        long first = created.path("subtasks").get(0).path("subtask_id").asLong();
        jdbc.update("UPDATE delegated_subtask SET report_text = '{\"summary\":\"찾았어요\"}' WHERE id = ?", first);

        ObjectNode edited = step("a2", "조회", "흰 운동화만 찾아 줘").put("replaces", first);
        JsonNode replaced = result(call("agent_delegate_steps",
            stepsArguments(json.createArrayNode().add(edited)).put("work_id", workId), root));

        assertThat(replaced.path("work_id").asLong()).isEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(2);
        assertThat(subtasks.findById(first).orElseThrow().reportText()).isNull();
        assertThat(views.of(user.id(), origin.conversationId())).extracting(WorkSubtaskView::workTitle).containsOnly("운동화 고르기");
    }


    @Test
    @DisplayName("구매 범위를 적어 하던 하위 작업을 바꾸려 하면 바꾸지 않고 거절하며, 앞 작업을 멈추고 새 구매로 맡기면 구매 범위가 남는다")
    void refusesReplacingWithPurchase() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵을 결제까지 해 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());
        JsonNode created = result(call("agent_delegate_steps", stepsArguments(json.createArrayNode().add(step("sheet", "컵 주문서 준비", "주문서를 연다"))), root));
        long workId = created.path("work_id").asLong();
        long subtaskId = created.path("subtasks").get(0).path("subtask_id").asLong();

        for (PurchaseScope scope : PurchaseScope.values()) {
            var replacing = json.createArrayNode().add(step("buy", "컵 구매", "컵을 산다").put("purchase_scope", scope.name()).put("replaces", subtaskId));
            JsonNode refused = refusal(call("agent_delegate_steps", stepsArguments(replacing).put("work_id", workId), root));
            assertThat(refused.path("code").asString()).as(scope.name()).isEqualTo("PURCHASE_NOT_REPLACEABLE");
            assertThat(refused.toString()).as(scope.name()).contains("agent_stop", "subtask_id", "새 일");
        }
        var kept = subtasks.findById(subtaskId).orElseThrow();
        assertThat(kept.status()).as("거절하면 하던 작업을 그대로 둔다").isNotIn(SubtaskStatus.STOPPED, SubtaskStatus.WAITING);
        assertThat(kept.editKeys()).isEmpty();

        result(call("agent_stop", json.createObjectNode().put("subtask_id", subtaskId), root));
        var buying = json.createArrayNode().add(step("buy", "컵 구매", "컵을 산다").put("purchase_scope", "BUY"));
        long bought = result(call("agent_delegate_steps", stepsArguments(buying), root)).path("work_id").asLong();
        assertThat(bought).isNotEqualTo(workId);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(bought)).extracting(DelegatedSubtask::purchaseScope).containsExactly(PurchaseScope.BUY);
    }


    @ParameterizedTest
    @EnumSource(PurchaseScope.class)
    @DisplayName("한 질문에서 조회로 맡긴 뒤에도 다시 맡긴 구매는 등록되지 않고, 결과가 구매 권한 없이 만들어졌다고 알린다")
    void tellsWhenPurchaseIsNotRegistered(PurchaseScope first) throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵을 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());

        JsonNode registered = result(delegateScoped(root, first));
        JsonNode again = result(delegateScoped(root, PurchaseScope.BUY));

        assertThat(registered.path("note").asString()).as("등록한 일").doesNotContain("구매 권한 없이");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(again.path("work_id").asLong())).extracting(DelegatedSubtask::purchaseScope).containsOnlyNulls();
        assertThat(again.path("note").asString()).contains("구매 권한 없이 만들어졌다", "구매를 다시 부탁해 달라고");
    }


    @Test
    @DisplayName("한 번에 맡긴 단계에서 앞의 조회가 등록을 쓰면 뒤의 구매 단계는 권한이 없다고 알린다")
    void tellsWhenLookupStepTakesRegistration() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵을 찾아서 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());

        JsonNode created = result(delegateScoped(root, PurchaseScope.LOOKUP, PurchaseScope.BUY));

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(created.path("work_id").asLong())).extracting(DelegatedSubtask::purchaseScope)
            .containsExactly(PurchaseScope.LOOKUP, null);
        assertThat(created.path("note").asString()).contains("구매 권한 없이 만들어졌다");
    }


    @ParameterizedTest
    @EnumSource(value = PurchaseScope.class, names = {"PREPARE", "BUY"})
    @DisplayName("한 번에 맡긴 구매 단계가 둘이면 첫 단계만 등록하고, 결과가 등록한 단계의 이름과 나머지 단계로는 결제하지 못한다는 것을 알린다. 조회 단계는 세지 않는다")
    void tellsWhichPurchaseStepIsRegistered(PurchaseScope second) throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵이랑 접시를 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());

        JsonNode created = result(delegateScoped(root, PurchaseScope.BUY, second));

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(created.path("work_id").asLong())).extracting(DelegatedSubtask::purchaseScope)
            .containsExactly(PurchaseScope.BUY, null);
        assertThat(created.path("note").asString()).contains("「컵 구매」 단계에만 등록했다", "나머지 구매 단계로는", "도는 동안에는 다시 부탁해 달라고 하지 않는다").doesNotContain("구매 권한 없이");
    }


    @Test
    @DisplayName("구매 단계와 조회 단계를 함께 맡겨 구매를 등록했으면 빠진 구매 단계가 있다고 알리지 않는다")
    void keepsQuietWhenOnlyLookupStepIsUnregistered() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵을 사고 접시를 찾아 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());

        JsonNode created = result(delegateScoped(root, PurchaseScope.BUY, PurchaseScope.LOOKUP));

        assertThat(created.path("note").asString()).doesNotContain("단계에만 등록했다", "구매 권한 없이");
    }


    private HttpResponse<String> delegateScoped(String root, PurchaseScope... scopes) throws Exception {
        var steps = json.createArrayNode();
        for (PurchaseScope scope : scopes) {
            steps.add(step("s" + steps.size(), "컵 구매", "컵을 살펴본다").put("purchase_scope", scope.name()));
        }
        return call("agent_delegate_steps", stepsArguments(steps), root);
    }


    @Test
    @DisplayName("title 을 준 일은 줄마다 일 이름을 적고 work_id 로 더한 줄도 같은 이름이다. title 이 없는 하나인 일은 이름이 없다")
    void titleNamesWorkAndAddedLinesShareIt() throws Exception {
        holdRuns();
        String root = McpCallSigner.newRoot();
        AgentExecution origin = turn(root);
        long workId = result(call("agent_delegate_steps", stepsArguments(json.createArrayNode()
            .add(step("a", "조회", "운동화를 찾아 줘"))
            .add(step("b", "비교", "값을 비교해 줘"))).put("title", "운동화 고르기"), root)).path("work_id").asLong();
        result(call("agent_delegate_steps", stepsArguments(json.createArrayNode().add(step("c", "정리", "정리해 줘")))
            .put("work_id", workId).put("title", "다른 이름"), root));
        String singleRoot = McpCallSigner.newRoot();
        AgentExecution single = turn(singleRoot);
        result(call("agent_delegate", delegateArguments("운동화를 찾아 줘"), singleRoot));

        assertThat(views.of(user.id(), origin.conversationId())).hasSize(3)
            .extracting(WorkSubtaskView::workTitle).containsOnly("운동화 고르기");
        assertThat(views.of(user.id(), single.conversationId())).singleElement()
            .satisfies(line -> assertThat(line.workTitle()).isNull());
    }


    private AgentExecution turn(String root) {
        return turn(user, root);
    }


    private AgentExecution turn(AppUser owner, String root) {
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), "맡기기", agentId, Instant.now()));
        return McpCallSigner.running(executions, owner.id(), conversation.id(), SHARED, root);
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


    private ObjectNode step(String key, String name, String task) {
        return json.createObjectNode().put("key", key).put("name", name).put("agent_code", TARGET_CODE).put("task", task);
    }


    private ObjectNode stepsArguments(ArrayNode steps) {
        ObjectNode arguments = json.createObjectNode();
        arguments.set("steps", steps);
        return arguments;
    }


    private ObjectNode delegateArguments(String task) {
        return json.createObjectNode().put("agent_code", TARGET_CODE).put("task", task);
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


    private JsonNode refusal(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isTrue();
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
}
