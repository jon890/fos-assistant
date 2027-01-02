package com.bifos.assistant.mcp;

import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.testsupport.McpInvalidParams;
import com.bifos.assistant.orchestration.work.application.WorkPlans;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 계획 카드를 켠 설정에서 {@code agent_delegate_steps} 의 {@code preview} 가 계획을 만들고 고치며, {@code agent_stop} 의 {@code work_id} 와 인자 없는
 * {@code agent_status} 가 계획을 다루는 것을 실제 {@code /mcp} 경계에서 고정한다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」,
 * 「계획 고치기」, 「계획을 지키는 검사」, 「접기」).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.delegation.plan-preview=true")
class McpPlanToolsTest extends McpPlanToolsSupport {

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    WorkPlans plans;


    @Test
    @DisplayName("마지막 선택 방식으로 시작한 실행은 구매 계획도 자동 시작하고 구매 단계에만 처음 맡긴 범위를 기록한다")
    void optionalPurchaseScope() throws Exception {
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", run.conversationId());
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵 주문서를 준비해 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());
        var steps = json.createArrayNode().add(step("find", "컵 찾기"))
            .add(step("shop", "컵 찾기").put("purchase_scope", "PREPARE"));

        JsonNode plan = result(call("agent_delegate_steps", plan(null, steps, questions(0)), root));
        long id = plan.path("work_id").asLong();

        assertThat(plan.path("status").asString()).isEqualTo("WAITING");
        assertThat(plans.views(user.id(), run.conversationId())).singleElement();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(id)).extracting(DelegatedSubtask::purchaseScope)
            .containsExactly(null, PurchaseScope.PREPARE);
    }


    @Test
    @DisplayName("같은 질문에서 구매를 이미 등록했으면 새 구매 계획의 결과가 구매 권한 없이 만들어졌다고 알린다")
    void planTellsWhenPurchaseIsNotRegistered() throws Exception {
        String root = McpCallSigner.newRoot();
        var run = turn(root);
        var question = messages.saveAndFlush(ChatMessage.fromUser(run.conversationId(), user.id(), "컵을 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), run.id());

        JsonNode first = result(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "LOOKUP"), questions(1)), root));
        JsonNode again = result(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "BUY"), questions(1)), root));

        assertThat(first.path("note").asString()).doesNotContain("구매 권한 없이");
        assertThat(again.path("note").asString()).contains("구매 권한 없이 만들어졌다", "계획");
    }


    @Test
    @DisplayName("기존 구매 방식에서도 주문서 준비 단계가 든 계획은 사람이 단추를 누르지 않아도 바로 대기열에 들어가고 주문 준비를 맡긴 계획으로 남는다")
    void startsPurchasePreparationWithoutApproval() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        jdbc.update("UPDATE agent_execution SET last_choice = FALSE WHERE id = ?", origin.id());
        var steps = json.createArrayNode().add(step("shop", "컵 주문서 준비").put("purchase_scope", "PREPARE"));

        JsonNode planned = result(call("agent_delegate_steps", plan(null, steps, questions(0)), root));

        assertThat(planned.path("status").asString()).isEqualTo("WAITING");
        assertThat(plans.views(user.id(), origin.conversationId())).singleElement();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(planned.path("work_id").asLong())).singleElement().satisfies(row -> {
            assertThat(row.startRequestedAt()).isNotNull();
            assertThat(plans.read(row)).hasValueSatisfying(saved -> {
                assertThat(saved.startedByHuman()).isFalse();
                assertThat(saved.allowsLegacyPurchasePreparation()).isTrue();
            });
        });
    }


    @Test
    @DisplayName("계획을 먼저 보이는 구매도 결제가 확인되지 않은 사이트를 결과에 알린다")
    void planTellsUnpaidSite() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        var steps = json.createArrayNode().add(step("shop", "컵 사기").put("purchase_scope", "BUY").set("purchase_sites", keys("example.com")));

        JsonNode planned = result(call("agent_delegate_steps", plan(null, steps, questions(1)), root));

        assertThat(planned.path("purchase_reach").path("sites").get(0).path("site").asString()).isEqualTo("example.com");
    }


    @Test
    @DisplayName("주문서까지만 맡기는 계획에는 결제가 확인되지 않은 사이트 안내가 없다")
    void preparePlanDoesNotTellSite() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);

        JsonNode planned = result(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "PREPARE"), questions(1)), root));

        assertThat(planned.path("work_id").asLong()).isPositive();
        assertThat(planned.has("purchase_reach")).isFalse();
    }


    @Test
    @DisplayName("계획이 거절되면 사이트 안내를 쓰지 않은 것으로 보고, 고쳐 다시 낸 계획의 결과에 알린다")
    void refusedPlanTellsAgain() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        assertThat(refusal(call("agent_delegate_steps", plan(null, purchase("no-such-agent", "BUY"), questions(1)), root)).path("code").asString())
            .isEqualTo("AGENT_UNAVAILABLE");

        JsonNode planned = result(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "BUY"), questions(1)), root));

        assertThat(planned.path("purchase_reach").path("sites")).hasSize(1);
    }


    @Test
    @DisplayName("계획을 저장한 뒤 시작하다 실패하면 안내가 비서에게 가지 못했으므로, 다시 낸 계획의 결과에 알린다")
    void planFailedToStartTellsAgain() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        var question = messages.saveAndFlush(ChatMessage.fromUser(origin.conversationId(), user.id(), "컵을 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), origin.id());
        jdbc.execute("alter table delegated_subtask add constraint plan_start_failure check (start_requested_at is null)");
        try {
            var failed = json.readTree(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "BUY"), questions(0)), root).body());
            assertThat(failed.has("error") || failed.path("result").path("isError").asBoolean()).as("시작이 실패했다: %s", failed).isTrue();
            assertThat(subtasks.findAll()).as("계획은 저장됐다").isNotEmpty();
        } finally {
            jdbc.execute("alter table delegated_subtask drop constraint plan_start_failure");
        }

        JsonNode planned = result(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "BUY"), questions(1)), root));

        assertThat(planned.path("purchase_reach").path("sites")).hasSize(1);
    }


    @Test
    @DisplayName("알릴 사이트를 저장하지 못해도 계획은 안내 없이 그대로 만들어진다")
    void planSucceedsWhenNoticeIsNotSaved() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.execute("alter table execution_context_source add constraint plan_notice_failure check (execution_id <> " + origin.id() + ")");
        try {
            JsonNode planned = result(call("agent_delegate_steps", plan(null, purchase(TARGET_CODE, "BUY"), questions(1)), root));

            assertThat(planned.path("work_id").asLong()).isPositive();
            assertThat(planned.has("purchase_reach")).isFalse();
        } finally {
            jdbc.execute("alter table execution_context_source drop constraint plan_notice_failure");
        }
    }


    private ArrayNode purchase(String agentCode, String scope) {
        return json.createArrayNode().add(step("shop", "컵 사기").put("agent_code", agentCode).put("purchase_scope", scope)
            .set("purchase_sites", keys("example.com")));
    }


    @Test
    @DisplayName("계획 미리보기에서 알 수 없는 구매 범위는 일을 저장하기 전에 입력 오류로 거절한다")
    void invalidPurchaseScope() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        var steps = json.createArrayNode().add(step("shop", "컵 찾기").put("purchase_scope", "PAY"));

        var response = call("agent_delegate_steps", plan(null, steps, questions(0)), root);

        assertThat(McpInvalidParams.is(json.readTree(response.body()))).isTrue();
        assertThat(subtasks.findAll()).isEmpty();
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
        // 에이전트는 주인만 쓰므로 남의 계획을 세우는 동안만 맡을 에이전트의 주인을 바꾼다
        jdbc.update("UPDATE agent SET owner_user_id = ? WHERE code = ?", other.id(), TARGET_CODE);
        long otherPlan = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(0)).put("plan_only", true), otherRoot)).path("work_id").asLong();
        jdbc.update("UPDATE agent SET owner_user_id = ? WHERE code = ?", user.id(), TARGET_CODE);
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
        assertThat(planned.path("note").asString()).contains("카드의 조건 질문에 답하면");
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
    @DisplayName("조건이 갖춰진 계획은 조건과 단계 번호를 보존하고 시작 요청 없이 차례에 들어간다")
    void startsPlanWithoutUserApproval() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());

        JsonNode result = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(0)), root));

        assertThat(result.path("status").asString()).isEqualTo("WAITING");
        long workId = result.path("work_id").asLong();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(3).allSatisfy(row -> {
            assertThat(row.startRequestedAt()).isNotNull();
            assertThat(row.status()).isNotIn(SubtaskStatus.PLANNED, SubtaskStatus.UNSTARTED);
        });
    }


    @Test
    @DisplayName("구매를 preview 없이 summary 와 known 을 채워 맡겨도 첫 호출에 시작하고, 적은 조건과 주문 준비를 맡긴 표지가 남는다")
    void startsPurchaseWithoutPreview() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        var question = messages.saveAndFlush(ChatMessage.fromUser(origin.conversationId(), user.id(), "컵을 사 줘", Instant.now()));
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, question_message_id = ? WHERE id = ?", question.id(), origin.id());
        ObjectNode arguments = plan(null, purchase(TARGET_CODE, "BUY"), questions(0));
        arguments.remove(List.of("preview", "questions"));

        JsonNode started = result(call("agent_delegate_steps", arguments, root));

        assertThat(started.path("status").asString()).isEqualTo("WAITING");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(started.path("work_id").asLong())).singleElement().satisfies(row -> {
            assertThat(row.purchaseScope()).isEqualTo(PurchaseScope.BUY);
            assertThat(plans.read(row)).hasValueSatisfying(saved -> {
                assertThat(saved.conditions()).isEqualTo("가족 넷");
                assertThat(saved.allowsLegacyPurchasePreparation()).isTrue();
            });
        });
    }


    @Test
    @DisplayName("쇼핑몰 둘의 내역을 모으는 일은 preview 와 summary 없이 known 만 적어도 시작하고, 단계 설명은 지시의 첫 줄로 채운다")
    void startsLookupsWithKnownOnly() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        ArrayNode steps = json.createArrayNode().add(step("a", "첫째 몰 내역")).add(step("b", "둘째 몰 내역"))
            .add(step("sum", "표로 합치기").set("after", keys("a", "b")));
        steps.forEach(step -> ((ObjectNode)step).remove("summary"));
        ObjectNode arguments = plan(null, steps, questions(0));
        arguments.remove("preview");

        JsonNode started = result(call("agent_delegate_steps", arguments, root));

        assertThat(started.path("status").asString()).isEqualTo("WAITING");
        var rows = subtasks.findByWorkIdOrderBySeqAsc(started.path("work_id").asLong());
        assertThat(rows).hasSize(3);
        assertThat(plans.read(rows.getFirst())).hasValueSatisfying(saved -> {
            assertThat(saved.conditions()).isEqualTo("가족 넷");
            assertThat(saved.steps().getFirst().summary()).isEqualTo("첫째 몰 내역 를 한다");
        });
    }


    @Test
    @DisplayName("preview 없이 온 계획도 물을 조건이 있거나 계획만 보여 달라고 했으면 시작하지 않는다")
    void waitsWithoutPreview() throws Exception {
        String root = McpCallSigner.newRoot();
        var origin = turn(root);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", origin.conversationId());
        ObjectNode asking = plan(null, threeSteps(), questions(1));
        ObjectNode planOnly = plan(null, threeSteps(), questions(0)).put("plan_only", true);
        asking.remove("preview");
        planOnly.remove("preview");

        for (ObjectNode arguments : List.of(asking, planOnly)) {
            JsonNode planned = result(call("agent_delegate_steps", arguments, root));

            assertThat(planned.path("status").asString()).isEqualTo("PLANNED");
            assertThat(subtasks.findByWorkIdOrderBySeqAsc(planned.path("work_id").asLong())).extracting(DelegatedSubtask::status)
                .containsOnly(SubtaskStatus.PLANNED);
        }
    }


    @Test
    @DisplayName("preview 없이 work_id 와 계획 칸이 함께 오면 계획을 바꾸지 않고, 고치기와 더하기를 어떻게 부르는지 알려 준다")
    void refusesUnclearWorkId() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        long workId = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(1)), root)).path("work_id").asLong();
        ObjectNode arguments = plan(workId, json.createArrayNode().add(step("a", "하나만")), questions(0));
        arguments.remove("preview");

        JsonNode refused = refusal(call("agent_delegate_steps", arguments, root));

        assertThat(refused.path("message").asString()).contains("work_id", "known", "summary", "preview");
        assertThat(refused.path("next").asString()).contains("preview 를 true 로", "task 에 적는다");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).hasSize(3);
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


    @Test
    @DisplayName("없앤 login_check 를 보내면 받지 않는 인자로 거절하고 계획을 저장하지 않는다")
    void refusesRemovedLoginCheck() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);

        JsonNode refused = refusal(call("agent_delegate_steps", plan(null, threeSteps(), questions(0)).put("login_check", true), root));

        assertThat(refused.path("code").asString()).isEqualTo("invalid_params");
        assertThat(subtasks.findAll()).isEmpty();
    }


    @Test
    @DisplayName("agent_stop 의 work_id 는 시작하지 않은 계획을 접고, 없는 번호는 NOT_FOUND 다")
    void stopWorkFoldsPlan() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root);
        long workId = result(call("agent_delegate_steps", plan(null, threeSteps(), questions(0)).put("plan_only", true), root)).path("work_id").asLong();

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
        ReflectionTestUtils.setField(target, "ownerUserId", user.id());
        agents.saveAndFlush(target);
        String root = McpCallSigner.newRoot();
        turn(root);

        var requested = plan(null, threeSteps(), questions(0)).put("with_user_message", true);
        JsonNode refusal = refusal(call("agent_delegate_steps", requested, root));

        assertThat(refusal.path("code").asString()).isEqualTo("ORIGINAL_UNAVAILABLE");
        assertThat(refusal.path("message").asString()).contains("사용자가 보낸 글", "with_user_message 없이");
        assertThat(subtasks.findAll()).isEmpty();
    }
}
