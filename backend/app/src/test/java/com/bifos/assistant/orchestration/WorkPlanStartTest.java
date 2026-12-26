package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.HistoricalChatMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PlanChoice;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.plan.application.StartWorkPlans;
import com.bifos.assistant.connector.plan.presentation.StartWorkPlanController;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan.Question;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.work.application.WorkPlans;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@BackendIntegrationTest
class WorkPlanStartTest extends SubtaskTestSupport {

    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    ConversationAccess access;

    @Autowired
    WorkPlanDrafts drafts;

    @Autowired
    WorkPlanStarts starts;

    @Autowired
    WorkPlans plans;

    @Autowired
    SubtaskTexts texts;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    PurchaseOrigins purchases;

    @Autowired
    StartWorkPlans cards;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ConversationEventHub events;

    @Autowired
    TestClock clock;

    @Autowired
    PendingMessageService pending;

    private MockMvc mvc;
    private final CurrentUserProvider current = mock(CurrentUserProvider.class);

    @Autowired
    WorkViews views;

    @Autowired
    WorkDelegations works;


    @BeforeEach
    void openApi() {
        when(current.require()).thenReturn(dad);
        mvc = MockMvcBuilders.standaloneSetup(new StartWorkPlanController(access, current, cards))
            .setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(ChatResponseContract.matches()).build();
    }


    @AfterEach
    void foldRemainingPlans() {
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
        clock.reset();
    }


    @Test
    @DisplayName("배포 전에 저장한 구매 표시 없는 계획도 사람이 시작하면 기존 구매 준비를 이어 간다")
    void startsSavedLegacyPlanWithPurchasePreparation() throws Exception {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = FALSE WHERE id = ?", origin.id());
        String mark = held("[LEGACY-PLAN]");
        Long id = draft(origin, null, mark, false);
        var before = row(id, 0);
        texts.replacePlan(before, """
            {"v":1,"questions":[],"known":[],"steps":[{"summary":"주문서 준비"}],
             "loginCheck":false,"conditions":null,"withUserMessage":false,"loginExecutionId":null}
            """);
        subtasks.saveAndFlush(before);

        assertThat(start(origin, id, before.plannedAt(), Map.of()).getStatus()).isEqualTo(200);
        eventually(() -> submitted(mark), "사람이 시작한 하위 작업이 실행된다");
        var started = row(id, 0);
        assertThat(plans.read(started)).hasValueSatisfying(plan -> {
            assertThat(plan.startedByHuman()).isTrue();
            assertThat(plan.purchasePreparation()).isNull();
        });
        assertThat(purchases.startedPlan(started.currentExecutionId())).isTrue();
    }


    @Test
    @DisplayName("계획을 저장하고 시작하고 단계 설명을 고칠 때마다 같은 일의 모든 줄에 정한 모양의 계획 JSON 이 남는다")
    void storesSamePlanJsonOnEveryRow() {
        AgentExecution origin = originTurn();
        String first = held("[PLAN-JSON-A]");
        String second = held("[PLAN-JSON-B]");
        Long id = drafts.save(dad, origin, UUID.randomUUID().toString(), new PlanDraft(
            List.of(
                new PlanStep("a", "찾기", "후보를 찾는다", WORKER, first, List.of()),
                new PlanStep("b", "정리", "표로 정리한다", WORKER, second, List.of("a"))),
            List.of(new Question("budget", "예산", List.of("20만 원"))), List.of("한국어"), null, "JSON 계획")).workId();

        try {
            assertThat(planJson(id)).containsOnly("""
                {"v":1,"questions":[{"key":"budget","label":"예산","chips":["20만 원"]}],"known":["한국어"],\
                "steps":[{"summary":"후보를 찾는다"},{"summary":"표로 정리한다"}],"conditions":null,\
                "withUserMessage":false,"startedByHuman":null,"purchasePreparation":false}""").hasSize(2);

            starts.request(dad, origin.conversationId(), id, row(id, 0).plannedAt(), Map.of("budget", "30만 원"));
            assertThat(planJson(id)).containsOnly("""
                {"v":1,"questions":[{"key":"budget","label":"예산","chips":["20만 원"]}],"known":["한국어"],\
                "steps":[{"summary":"후보를 찾는다"},{"summary":"표로 정리한다"}],"conditions":"한국어, 예산 30만 원",\
                "withUserMessage":false,"startedByHuman":true,"purchasePreparation":false}""").hasSize(2);

            transactions.executeWithoutResult(status -> plans.replaceStepSummaries(id, Map.of(1, "글로 정리한다")));
            assertThat(planJson(id)).containsOnly("""
                {"v":1,"questions":[{"key":"budget","label":"예산","chips":["20만 원"]}],"known":["한국어"],\
                "steps":[{"summary":"후보를 찾는다"},{"summary":"글로 정리한다"}],"conditions":"한국어, 예산 30만 원",\
                "withUserMessage":false,"startedByHuman":true,"purchasePreparation":false}""").hasSize(2);
        } finally {
            release(first);
            release(second);
        }
    }


    private List<String> planJson(Long workId) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().map(row -> texts.plan(row).orElseThrow()).toList();
    }


    @Test
    @DisplayName("이전 방식으로 저장한 구매 계획도 자동 시작해 주문서 준비 권한을 받는다")
    void allowsLegacyPurchasePreparationForAutomaticallyStartedLegacyPlan() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = FALSE WHERE id = ?", origin.id());
        String work = held("[AUTOMATIC-LEGACY-PURCHASE]");
        Long id = purchasePlan(origin, work);

        try {
            assertThat(starts.automatic(dad, origin.conversationId(), id, row(id, 0).createKey())).isTrue();
            eventually(() -> submitted(work), "자동으로 시작한 하위 작업이 실행된다");
            var started = row(id, 0);
            assertThat(plans.read(started)).hasValueSatisfying(plan -> {
                assertThat(plan.startedByHuman()).isFalse();
                assertThat(plan.purchasePreparation()).isTrue();
            });
            assertThat(purchases.startedPlan(started.currentExecutionId())).isTrue();
        } finally {
            release(work);
        }
    }


    @Test
    @DisplayName("새 구매 방식에서 자동으로 시작한 구매 계획에는 이전 방식의 주문서 준비 권한이 생기지 않는다")
    void deniesLegacyPurchasePreparationAfterAutomaticStart() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE WHERE id = ?", origin.id());
        String work = held("[AUTOMATIC-PURCHASE]");
        Long id = purchasePlan(origin, work);

        try {
            assertThat(starts.automatic(dad, origin.conversationId(), id, row(id, 0).createKey())).isTrue();
            eventually(() -> submitted(work), "자동으로 시작한 하위 작업이 실행된다");
            var started = row(id, 0);
            assertThat(plans.read(started)).hasValueSatisfying(plan -> {
                assertThat(plan.startedByHuman()).isFalse();
                assertThat(plan.purchasePreparation()).isTrue();
            });
            assertThat(purchases.startedPlan(started.currentExecutionId())).isFalse();
        } finally {
            release(work);
        }
    }


    @Test
    @DisplayName("보기만 하는 실행이 만든 계획은 사람이 카드에서 시작한 뒤의 쓰기도 거절되고 할 일 카드로 제안한다. 자동으로 시작해도, 실패해 다시 해도 같다")
    void startingViewOnlyPlanDoesNotOpenWrites() throws Exception {
        bindNotes();
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE, view_only = TRUE WHERE id = ?", origin.id());
        String chosen = held("[CHOSEN]");
        String automatic = held("[AUTOMATIC]");
        Long chosenId = draft(origin, null, chosen, false);
        String automaticKey = UUID.randomUUID().toString();
        Long automaticId = drafts.save(dad, origin, automaticKey, new PlanDraft(
            List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, automatic, List.of())), List.of(), List.of(), null, "자동 계획")).workId();

        assertThat(start(origin, chosenId, row(chosenId, 0).plannedAt(), Map.of("budget", "30만 원")).getStatus()).isEqualTo(200);
        assertThat(starts.automatic(dad, origin.conversationId(), automaticId, row(automaticId, 0).createKey())).isTrue();
        eventually(() -> submitted(chosen) && submitted(automatic), "두 계획의 하위 작업이 실행된다");

        assertOnlyViews(row(chosenId, 0).currentExecutionId(), "사람이 시작한 계획");
        assertOnlyViews(row(automaticId, 0).currentExecutionId(), "사람이 시작하지 않은 계획");
        Long first = row(chosenId, 0).currentExecutionId();
        failing.add(chosen);
        release(chosen);
        eventually(() -> row(chosenId, 0).status().terminal() && !first.equals(row(chosenId, 0).currentExecutionId()), "실패한 하위 작업을 다시 한다");
        assertThat(executions.findById(row(chosenId, 0).currentExecutionId()).orElseThrow().viewOnly()).as("다시 한 실행").isTrue();
        assertThat(stub().received()).filteredOn(command -> instructionOf(command.input()).contains(chosen))
            .allSatisfy(command -> assertThat(command.instructions()).contains("follow_up_propose"));
    }


    @Test
    @DisplayName("두 기기가 동시에 시작해도 같은 일 카드가 오고 확인한 조건으로 하위 작업 한 벌만 실행된다")
    void startsOnceWithConfirmedConditions() throws Exception {
        AgentExecution origin = originTurn();
        String work = held("[PLAN-WORK]");
        Long id = draft(origin, null, work, false);
        var plannedAt = row(id, 0).plannedAt();
        CountDownLatch go = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = executor.submit(() -> {
                await(go);
                return start(origin, id, plannedAt, Map.of("budget", "30만 원"));
            });
            var two = executor.submit(() -> {
                await(go);
                return start(origin, id, plannedAt, Map.of("budget", "30만 원"));
            });
            go.countDown();
            for (var future : List.of(one, two)) {
                var response = future.get(10, TimeUnit.SECONDS);
                assertThat(response.getStatus()).isEqualTo(200);
                var card = json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
                assertThat(card.path("workId").asLong()).isEqualTo(id);
                assertThat(card.path("plan").path("state").asString()).isEqualTo("STARTED");
                assertThat(card.path("conditions").asString()).contains("예산 30만 원", "한국어");
            }
        }
        eventually(() -> submitted(work), "하위 작업 실행이 제출된다");
        assertThat(stub().received().stream().filter(run -> instructionOf(run.input()).contains(work)))
            .singleElement().satisfies(run -> {
                assertThat(run.input()).contains("사용자가 시작 전에 정한 조건", "예산 30만 원", "한국어");
                assertThat(run.instructions()).as("맡은 하위 작업은 계획을 다시 만들지 않으므로 나눠 맡기는 구역을 받지 않는다").doesNotContain("# 일을 나눠 맡기기");
            });
    }


    @Test
    @DisplayName("고치기 전 시각이나 접힌 계획으로 시작하면 409 와 현재 카드가 오고 실행되지 않는다")
    void rejectsChangedAndFoldedCards() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[OLD]", false);
        var old = row(id, 0).plannedAt();
        clock.advance(Duration.ofMinutes(1));
        draft(origin, id, "[EDITED]", false);

        var changed = start(origin, id, old, Map.of("budget", "20만 원"));
        assertThat(changed.getStatus()).isEqualTo(409);
        assertThat(json.readTree(changed.getContentAsString()).path("code").asString()).isEqualTo("PLAN_CHANGED");
        assertThat(json.readTree(changed.getContentAsString()).path("card").path("plan").path("state").asString()).isEqualTo("PLANNED");

        scheduler.stopWork(dad.id(), origin.conversationId(), id);
        var closed = start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원"));
        assertThat(closed.getStatus()).isEqualTo(409);
        assertThat(json.readTree(closed.getContentAsString()).path("code").asString()).isEqualTo("PLAN_CLOSED");
        assertThat(statuses(id)).containsOnly(SubtaskStatus.UNSTARTED);
    }


    @Test
    @DisplayName("다시 만든 답의 이전 계획은 시작 요청을 받아도 PLANNED 그대로다")
    void refusesPreviousAnswer() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[OLD-ANSWER]", false);
        var answer = messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(origin.conversationId(), List.of(origin.id()),
            MessageRole.ASSISTANT).getFirst();
        messages.saveAndFlush(HistoricalChatMessages.regeneratedAnswer(origin.conversationId(), "다시 만든 답", null, answer.id(), clock.instant()));
        var closed = start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원"));
        assertThat(closed.getStatus()).isEqualTo(409);
        assertThat(json.readTree(closed.getContentAsString()).path("code").asString()).isEqualTo("PLAN_CLOSED");
        assertThat(row(id, 0).startRequestedAt()).isNull();
    }


    @Test
    @DisplayName("보관함에 있는 대화의 계획과 질문에 답하지 않은 계획은 시작하지 않는다")
    void refusesReadOnlyOrMissingChoices() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[NOT-STARTABLE]", false);
        var plannedAt = row(id, 0).plannedAt();
        var missing = start(origin, id, plannedAt, Map.of());
        assertThat(missing.getStatus()).isEqualTo(400);
        jdbc.update("UPDATE conversation SET purpose = 'CHAT' WHERE id = ?", origin.conversationId());

        var archived = start(origin, id, plannedAt, Map.of("budget", "20만 원"));
        assertThat(archived.getStatus()).isEqualTo(409);
        assertThat(json.readTree(archived.getContentAsString()).path("code").asString()).isEqualTo("PLAN_CLOSED");
        assertThat(row(id, 0).startRequestedAt()).isNull();
    }


    @Test
    @DisplayName("대화에서 다른 답이 도는 중에 시작해도 로그인 확인을 기다리지 않고 하위 작업이 바로 대기열에 들어간다")
    void startsWhileConversationIsBusy() throws Exception {
        AgentExecution origin = originTurn();
        String work = held("[BUSY-START]");
        Long id = draft(origin, null, work, false);
        TurnHandle busy = turns.open(dad.id(), origin.conversationId());
        try {
            var response = start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원"));
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(json.readTree(response.getContentAsString()).path("plan").path("state").asString()).isEqualTo("STARTED");
            eventually(() -> submitted(work), "앞 답이 끝나기 전에 하위 작업이 제출된다");
        } finally {
            turns.close(busy);
            release(work);
        }
    }


    @Test
    @DisplayName("로그인 확인을 기다리다 배포된 옛 계획도 시작하면 바로 대기열에 들어간다")
    void startsPlanLeftWaitingForLoginCheck() throws Exception {
        AgentExecution origin = originTurn();
        String work = held("[LEFT-CHECK]");
        Long id = draft(origin, null, work, false);
        jdbc.update("UPDATE delegated_subtask SET start_requested_at = planned_at WHERE work_id = ?", id);
        try {
            assertThat(start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원")).getStatus()).isEqualTo(200);
            eventually(() -> submitted(work), "옛 계획의 하위 작업이 제출된다");
        } finally {
            release(work);
        }
    }


    @Test
    @DisplayName("만든 지 24시간이 지난 계획은 시작하지 않고 시작 시각도 남기지 않는다")
    void refusesExpiredPlan() {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[EXPIRED]", false);
        Instant plannedAt = row(id, 0).plannedAt();
        clock.advance(Duration.ofHours(24));

        assertThatExceptionOfType(ApiException.class)
            .isThrownBy(() -> starts.request(dad, origin.conversationId(), id, plannedAt, Map.of("budget", "20만 원")))
            .satisfies(failure -> assertThat(failure.code()).isEqualTo(ErrorCode.PLAN_CLOSED));
        assertThat(row(id, 0).startRequestedAt()).isNull();
    }


    @Test
    @DisplayName("계획 고치기 뒤 하위 작업에 첨부되는 원문은 처음 계획을 만든 사용자 메시지다")
    void handsOverOriginalUserMessageAfterEdit() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[ORIGINAL]", true);
        var editedTurn = chat.send(dad, origin.conversationId(), "순서만 바꿔 줘", null);
        AgentExecution edit = executions.findById(editedTurn.executionId()).orElseThrow();

        String work = held("[EDITED-WORK]");
        draft(edit, id, work, false);
        assertThat(start(edit, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원")).getStatus()).isEqualTo(200);
        eventually(() -> submitted(work), "원문을 받을 하위 작업이 제출된다");
        assertThat(stub().received().stream().filter(run -> instructionOf(run.input()).contains(work)))
            .singleElement().satisfies(run -> assertThat(run.input()).contains("사용자가 보낸 글의 원문 파일"));
        assertThat(row(id, 0).originExecutionId()).isEqualTo(origin.id());
        // 다른 테스트도 같은 이름의 원문 파일을 남기므로 이 대화의 메시지에 붙은 것만 본다
        assertThat(jdbc.queryForList("SELECT a.message_id FROM chat_attachment a JOIN chat_message m ON m.id = a.message_id"
            + " WHERE a.original_name = ? AND m.conversation_id = ?", Long.class, "보낸 글.txt", origin.conversationId()))
                .containsExactly(messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream()
                    .filter(msg -> msg.role() == MessageRole.USER).findFirst().orElseThrow().id());
    }


    @Test
    @DisplayName("계획 시작은 승인 줄을 만들지 않고, 하위 작업이 올린 승인 대기 중에는 작업을 이어 가지 않는다")
    void keepsApprovalSeparateFromStartingPlan() throws Exception {
        AgentExecution origin = originTurn();
        String work = held("[PLAN-APPROVAL]");
        Long id = draft(origin, null, work, false);
        assertThat(start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원")).getStatus()).isEqualTo(200);
        eventually(() -> row(id, 0).currentExecutionId() != null, "하위 작업 실행이 연결된다");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE conversation_id = ?", Long.class,
            origin.conversationId())).isZero();
        UUID approval = insertAction(row(id, 0).currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);
        release(work);
        eventually(() -> row(id, 0).status() == SubtaskStatus.PAUSED, "하위 작업이 승인을 기다린다");
        assertThat(jdbc.queryForObject("SELECT status FROM connector_action WHERE public_id = ?", String.class, bytes(approval))).isEqualTo("PENDING");
        scheduler.stopWork(dad.id(), origin.conversationId(), id);
    }


    @Test
    @DisplayName("바로 보낸 계획 조건과 대기 글마다 고른 조건은 실행 입력에만 붙는다")
    void passesChoicesOnlyInTheHermesInput() {
        AgentExecution origin = originTurn();
        Long conversationId = origin.conversationId();
        chat.send(dad, conversationId, "첫 단계만 해 줘", null, List.of(), null, new PlanEdit(null, List.of(new PlanChoice("일정", "토요일"))));
        TurnHandle busy = turns.open(dad.id(), conversationId);
        try {
            pending.enqueue(dad, conversationId, "두 번째 글", false, null, new PlanEdit(null, List.of(new PlanChoice("예산", "20만 원"))));
            pending.enqueue(dad, conversationId, "세 번째 글", false, null, new PlanEdit(null, List.of(new PlanChoice("조식", "포함"))));
        } finally {
            turns.close(busy);
        }
        eventually(() -> submitted("세 번째 글") && !turns.markOf(conversationId).running(), "대기 글을 함께 보낸 turn 이 끝난다");

        assertThat(stub().received()).anySatisfy(run -> assertThat(run.input()).contains("첫 단계만 해 줘", "일정: 토요일"));
        assertThat(stub().received()).anySatisfy(run -> assertThat(run.input()).contains("보낸 글 1", "예산: 20만 원", "보낸 글 2", "조식: 포함"));
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).filteredOn(message -> message.role() == MessageRole.USER)
            .extracting(ChatMessage::content).noneMatch(text -> text.contains("토요일") || text.contains("20만 원") || text.contains("조식"));
        assertThat(pending.queue(dad, conversationId).items()).isEmpty();
    }


    @Test
    @DisplayName("한 답에 계획이 둘이면 고칠게요를 누른 계획의 번호가 바로 보낸 글과 대기 글의 실행 입력에만 붙는다")
    void passesThePickedPlanOnlyInTheHermesInput() {
        AgentExecution origin = originTurn();
        Long conversationId = origin.conversationId();
        Long first = draft(origin, null, "[FIRST-PLAN]", false);
        Long second = draft(origin, null, "[SECOND-PLAN]", false);
        assertThat(second).isNotEqualTo(first);

        chat.send(dad, conversationId, "둘째를 고쳐 줘", null, List.of(), null, new PlanEdit(second, List.of()));
        TurnHandle busy = turns.open(dad.id(), conversationId);
        try {
            pending.enqueue(dad, conversationId, "첫째도 고쳐 줘", false, null, new PlanEdit(first, List.of()));
        } finally {
            turns.close(busy);
        }
        eventually(() -> submitted("첫째도 고쳐 줘") && !turns.markOf(conversationId).running(), "대기 글을 보낸 turn 이 끝난다");

        assertThat(stub().received()).anySatisfy(run -> assertThat(run.input())
            .contains("둘째를 고쳐 줘", "사용자가 고칠게요를 누른 계획: work_id=" + second));
        assertThat(stub().received()).anySatisfy(run -> assertThat(run.input())
            .contains("첫째도 고쳐 줘", "사용자가 고칠게요를 누른 계획: work_id=" + first));
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).extracting(ChatMessage::content)
            .noneMatch(text -> text.contains("work_id="));
    }


    @Test
    @DisplayName("다른 대화의 계획이나 없는 계획을 고친다는 글은 보내지도 대기 줄에 넣지도 않는다")
    void refusesPlansOutsideTheConversation() {
        AgentExecution origin = originTurn();
        Long conversationId = origin.conversationId();
        Long other = draft(originTurn(), null, "[OTHER-PLAN]", false);
        Conversation another = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", null, clock.instant()));
        jdbc.update("UPDATE delegated_subtask SET conversation_id = ? WHERE work_id = ?", another.id(), other);
        int before = messages.findByConversationIdOrderByIdAsc(conversationId).size();

        for (Long workId : List.of(other, Long.MAX_VALUE)) {
            PlanEdit edit = new PlanEdit(workId, List.of());
            assertThatThrownBy(() -> chat.send(dad, conversationId, "고쳐 줘", null, List.of(), null, edit))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> pending.enqueue(dad, conversationId, "고쳐 줘", false, null, edit))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        }

        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).hasSize(before);
        assertThat(pending.queue(dad, conversationId).items()).isEmpty();
    }


    @Test
    @DisplayName("원문을 넘긴 계획의 끝난 단계를 원문을 붙여 다시 맡기면 새 원문 안내만 한 번 받는다")
    void redoWithOriginalKeepsSingleNotice() throws Exception {
        AgentExecution origin = originTurn();
        Long id = originalPlanWithFirstStepDone(origin, held("[STILL-RUNNING]"));
        String notice = SentTextHandover.ofFile("/workspace/attachments/다시 보낸 글.txt").prefix();

        WorkCreated redone = redoFirstStep(origin, id, "[REDO-ORIGINAL]", List.of(), notice);

        assertThat(redone.accepted()).as("%s", redone).isTrue();
        eventually(() -> submitted("[REDO-ORIGINAL]"), "다시 맡긴 단계가 제출된다");
        assertThat(stub().received().stream().filter(run -> run.input().contains("[REDO-ORIGINAL]")))
            .singleElement().satisfies(run -> assertThat(run.input())
                .containsOnlyOnce(notice + "[REDO-ORIGINAL]").containsOnlyOnce("사용자가 보낸 글의 원문 파일"));
    }


    @Test
    @DisplayName("원문을 붙여 다시 맡긴 계획 단계가 기다리는 동안 에이전트가 공용이 되면 실행하지 않고 까닭을 남긴다")
    void redoWithOriginalStaysWithinPrivateAgents() throws Exception {
        AgentExecution origin = originTurn();
        String running = held("[REDO-WAITS-FOR]");
        Long id = originalPlanWithFirstStepDone(origin, running);
        WorkCreated redone = redoFirstStep(origin, id, "[REDO-SHARED]", List.of(row(id, 1).id()),
            SentTextHandover.ofFile("/workspace/attachments/다시 보낸 글.txt").prefix());
        assertThat(redone.accepted()).as("%s", redone).isTrue();

        worker.changeAccess(true, AgentVisibility.GROUP, dad.id());
        agents.saveAndFlush(worker);
        release(running);

        eventually(() -> row(id, 0).status() == SubtaskStatus.FAILED, "권한이 바뀐 단계를 실행하지 않고 끝낸다");
        assertThat(views.report(row(id, 0))).hasValueSatisfying(report -> assertThat(report.summary()).contains("비공개 에이전트"));
        assertThat(submitted("[REDO-SHARED]")).isFalse();
    }


    @Test
    @DisplayName("공용 에이전트에게 원문을 넘기는 계획은 작성과 고치기에서 거절하고 시작 뒤 권한이 바뀌면 실패 까닭을 남긴다")
    void keepsOriginalWithinPrivateAgents() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[PRIVATE-ORIGINAL]", true);
        var first = row(id, 0);
        worker.changeAccess(true, AgentVisibility.GROUP, dad.id());
        agents.saveAndFlush(worker);

        var created = saveDraft(origin, null, "[SHARED]", true);
        var edited = saveDraft(origin, id, "[SHARED-EDIT]", false);

        assertThat(created.refusal()).isEqualTo(WorkCreated.Refusal.ORIGINAL_UNAVAILABLE);
        assertThat(created.detail()).contains("비공개 에이전트");
        assertThat(edited.refusal()).isEqualTo(WorkCreated.Refusal.ORIGINAL_UNAVAILABLE);
        assertThat(row(id, 0).plannedAt()).isEqualTo(first.plannedAt());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_attachment WHERE conversation_id = ? AND original_name = ?",
            Long.class, origin.conversationId(), "보낸 글.txt")).isZero();

        assertThat(start(origin, id, first.plannedAt(), Map.of("budget", "20만 원")).getStatus()).isEqualTo(200);
        eventually(() -> row(id, 0).status() == SubtaskStatus.FAILED, "권한이 바뀐 작업을 실행하지 않고 끝낸다");
        assertThat(views.report(row(id, 0))).hasValueSatisfying(report -> assertThat(report.summary()).contains("비공개 에이전트"));
        assertThat(submitted("[PRIVATE-ORIGINAL]")).isFalse();
    }


    @Test
    @DisplayName("다른 사용자의 대화 또는 다른 대화에 속한 일 번호로 시작하면 찾을 수 없다고 답한다")
    void hidesPlansOutsideTheRequestersConversation() throws Exception {
        AgentExecution origin = originTurn();
        Conversation another = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", null, clock.instant()));
        Long id = draft(origin, null, "[OWN-PLAN]", false);
        Instant plannedAt = row(id, 0).plannedAt();
        assertThat(start(another.publicId(), id, plannedAt, Map.of("budget", "20만 원")).getStatus()).isEqualTo(404);

        CurrentUser outsider = new CurrentUser(dad.id() + 1000, "outsider@example.test", "다른 사용자", dad.groupId(), dad.role());
        when(current.require()).thenReturn(outsider);
        var denied = start(origin, id, plannedAt, Map.of("budget", "20만 원"));
        assertThat(denied.getStatus()).isEqualTo(404);
        assertThat(row(id, 0).startRequestedAt()).isNull();
    }


    /** 원문을 넘긴 두 단계 계획을 시작해 첫 단계만 끝낸다. {@code running} 단계가 아직 돌아야 일이 열려 있어 끝난 단계를 다시 맡길 수 있다. */
    private Long originalPlanWithFirstStepDone(AgentExecution origin, String running) throws Exception {
        var saved = drafts.save(dad, origin, UUID.randomUUID().toString(), new PlanDraft(
            List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, "[FIRST-ORIGINAL]", List.of()),
                new PlanStep("b", "살펴보기", "살펴볼 단계", WORKER, running, List.of())),
            List.of(), List.of(), null, "준비 계획", true));
        assertThat(saved.accepted()).as("%s", saved).isTrue();
        Long id = saved.workId();
        assertThat(start(origin, id, row(id, 0).plannedAt(), Map.of()).getStatus()).isEqualTo(200);
        eventually(() -> row(id, 0).status() == SubtaskStatus.SUCCEEDED, "계획의 단계가 끝난다");
        return id;
    }


    private WorkCreated redoFirstStep(AgentExecution origin, Long id, String work, List<Long> after, String notice) {
        return works.create(dad, origin, UUID.randomUUID().toString(), List.of(
            new WorkStep("a", "다시 준비", WORKER, work, List.of(), after, row(id, 0).id())), null, null, Map.of(WORKER, notice));
    }


    private Long purchasePlan(AgentExecution origin, String work) {
        var draft = new PlanDraft(List.of(new PlanStep("a", "주문서 준비", "주문서 준비", WORKER, work, List.of())),
            List.of(), List.of(), null, "구매 계획");
        var saved = drafts.save(dad, origin, UUID.randomUUID().toString(), draft);
        assertThat(saved.accepted()).as("%s", saved).isTrue();
        var first = row(saved.workId(), 0);
        var plan = plans.read(first).orElseThrow().withPurchasePreparation();
        texts.replacePlan(first, json.writeValueAsString(plan));
        subtasks.saveAndFlush(first);
        return saved.workId();
    }


    private Long draft(AgentExecution origin, Long id, String work, boolean original) {
        var saved = saveDraft(origin, id, work, original);
        assertThat(saved.accepted()).as("%s", saved).isTrue();
        return saved.workId();
    }


    private WorkCreated saveDraft(AgentExecution origin, Long id, String work, boolean original) {
        return drafts.save(dad, origin, UUID.randomUUID().toString(), new PlanDraft(
            List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, work, List.of())),
            List.of(new Question("budget", "예산", List.of("20만 원"))), List.of("한국어"), id, "준비 계획", original));
    }


    private MockHttpServletResponse start(AgentExecution origin, Long id, Instant plannedAt, Map<String, String> choices) throws Exception {
        return start(access.requireOwn(dad, origin.conversationId()).publicId(), id, plannedAt, choices);
    }


    private MockHttpServletResponse start(UUID conversation, Long id, Instant plannedAt, Map<String, String> choices) throws Exception {
        return mvc.perform(post("/api/v1/chat/conversations/{conversationId}/works/{workId}/start", conversation, id)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("plannedAt", plannedAt.toString(), "choices", choices))))
            .andReturn().getResponse();
    }
}
