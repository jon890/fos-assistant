package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.agent.domain.type.AgentVisibility;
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
import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.mcp.plan.application.dto.PlanLoginRequested;
import com.bifos.assistant.orchestration.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.domain.WorkPlan.Question;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.plan.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.plan.application.WorkPlans;
import com.bifos.assistant.orchestration.plan.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.plan.application.dto.PlanStep;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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
        Long id = draft(origin, null, mark, false, false);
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
    @DisplayName("이전 방식으로 저장한 구매 계획도 자동 시작해 주문서 준비 권한을 받는다")
    void allowsLegacyPurchasePreparationForAutomaticallyStartedLegacyPlan() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = FALSE WHERE id = ?", origin.id());
        String work = held("[AUTOMATIC-LEGACY-PURCHASE]");
        Long id = purchasePlan(origin, work);

        try {
            assertThat(starts.automatic(dad, origin.conversationId(), id, row(id, 0).createKey()).queued()).isTrue();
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
            assertThat(starts.automatic(dad, origin.conversationId(), id, row(id, 0).createKey()).queued()).isTrue();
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
        Long chosenId = draft(origin, null, chosen, false, false);
        String automaticKey = UUID.randomUUID().toString();
        Long automaticId = drafts.save(dad, origin, automaticKey, new PlanDraft(
            List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, automatic, List.of())), List.of(), List.of(), false, null, "자동 계획")).workId();

        assertThat(start(origin, chosenId, row(chosenId, 0).plannedAt(), Map.of("budget", "30만 원")).getStatus()).isEqualTo(200);
        assertThat(starts.automatic(dad, origin.conversationId(), automaticId, row(automaticId, 0).createKey()).queued()).isTrue();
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
        Long id = draft(origin, null, work, false, false);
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
        Long id = draft(origin, null, "[OLD]", false, false);
        var old = row(id, 0).plannedAt();
        clock.advance(Duration.ofMinutes(1));
        draft(origin, id, "[EDITED]", false, false);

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
        Long id = draft(origin, null, "[OLD-ANSWER]", false, false);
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
        Long id = draft(origin, null, "[NOT-STARTABLE]", false, false);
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
    @DisplayName("대화가 바쁘면 시작 전 그대로이고, 로그인 카드 없이 시작 turn 이 끝나도 다시 누를 수 있다")
    void refusesBusyAndResetsUnfinishedLogin() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[LOGIN-RESET]", true, false);
        var plannedAt = row(id, 0).plannedAt();
        TurnHandle busy = turns.open(dad.id(), origin.conversationId());
        try {
            var conflict = start(origin, id, plannedAt, Map.of("budget", "20만 원"));
            assertThat(conflict.getStatus()).isEqualTo(409);
            assertThat(json.readTree(conflict.getContentAsString()).path("code").asString()).isEqualTo("CONVERSATION_BUSY");
            assertThat(row(id, 0).startRequestedAt()).isNull();
        } finally {
            turns.close(busy);
        }
        CompletableFuture<Instant> onCompletion = new CompletableFuture<>();
        Runnable unsubscribe = events.subscribe(origin.conversationId(), event -> {
            if (event.completesTurn()) {
                onCompletion.complete(row(id, 0).startRequestedAt());
            }
        });
        try {
            var response = start(origin, id, plannedAt, Map.of("budget", "20만 원"));
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(json.readTree(response.getContentAsString()).path("plan").path("state").asString()).isEqualTo("STARTING");
            assertThat(onCompletion.get(10, TimeUnit.SECONDS)).as("종료 사건을 받아 카드를 읽을 때 이미 시작 전이다").isNull();
        } finally {
            unsubscribe.run();
        }
        eventually(() -> !turns.markOf(origin.conversationId()).running(), "로그인 확인 turn 이 끝난다");
        assertThat(stub().received()).anySatisfy(run -> assertThat(run.input()).contains("agent_plan_start", "work_id=" + id));
        assertThat(messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream().filter(msg -> msg.role() == MessageRole.USER))
            .hasSize(1);
    }


    @Test
    @DisplayName("로그인이 필요한 새 계획은 답이 닫힐 때 서버가 확인을 시작하고 로그인 요청 없이 끝나면 다시 진행할 수 있다")
    void automaticallyChecksLoginAfterOriginAnswer() throws Exception {
        AgentExecution origin = originTurn();
        Long conversationId = origin.conversationId();
        String key = UUID.randomUUID().toString();
        var draft = new PlanDraft(List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, "실행되면 안 된다", List.of())),
            List.of(), List.of("한국어"), true, null, "준비 계획");
        Long workId = drafts.save(dad, origin, key, draft).workId();
        var handle = turns.open(dad.id(), conversationId);
        try {
            var login = starts.automatic(dad, conversationId, workId, key + ":0").login();
            assertThat(login).isNotNull();
            assertThat(starts.automatic(dad, conversationId, workId, key + ":0").login()).isNull();
            cards.startAutomatically(new PlanLoginRequested(dad, conversationId, login));
            assertThat(row(workId, 0).startRequestedAt()).isNotNull();
            assertThat(statuses(workId)).containsOnly(SubtaskStatus.PLANNED);
            assertThat(stub().received()).noneMatch(run -> run.input().contains("work_id=" + workId));
            stub().willAnswer(command -> result(command.sessionId(), "completed", "지금 로그인 상태를 확인하지 못했어요."));
        } finally {
            turns.close(handle);
        }

        eventually(() -> !turns.markOf(conversationId).running() && row(workId, 0).startRequestedAt() == null,
            "로그인 확인을 한 번 이어 가고 확인이 끝나면 다시 진행할 수 있다");
        assertThat(stub().received()).filteredOn(run -> run.input().contains("work_id=" + workId)).hasSize(1);
        assertThat(statuses(workId)).containsOnly(SubtaskStatus.PLANNED);
    }


    @Test
    @DisplayName("재시작 정리는 실행에 연결되기 전에 잃어버린 자동 로그인 확인을 다시 진행할 수 있게 한다")
    void recoversUnclaimedAutomaticLogin() {
        AgentExecution origin = originTurn();
        String key = UUID.randomUUID().toString();
        var draft = new PlanDraft(List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, "조건을 비교한다", List.of())),
            List.of(), List.of(), true, null, "준비 계획");
        Long workId = drafts.save(dad, origin, key, draft).workId();
        var pendingLogin = starts.automatic(dad, origin.conversationId(), workId, key + ":0").login();
        assertThat(pendingLogin).isNotNull();

        starts.resetUnclaimedAutomaticLogins();

        assertThat(row(workId, 0).startRequestedAt()).isNull();
        assertThat(statuses(workId)).containsOnly(SubtaskStatus.PLANNED);
        var nextLogin = starts.automatic(dad, origin.conversationId(), workId, key + ":0").login();
        assertThat(nextLogin).isNotNull();
        starts.loginExecution(dad.id(), nextLogin, origin.id());
        starts.resetUnclaimedAutomaticLogins();
        assertThat(row(workId, 0).startRequestedAt()).isNotNull();
    }


    @Test
    @DisplayName("계획 시작 안내는 판매처가 정해지지 않았으면 판매처를 찾는 단계부터 실행하게 하고, 사이트가 정해졌는데 화면이 열리지 않을 때만 시작하지 않고 까닭을 알리게 한다")
    void startsPlanThatDiscoversTheSite() throws Exception {
        AgentExecution origin = originTurn();
        String work = "예산에 맞는 두유 판매처를 찾고 후보를 비교한다";
        Long id = draft(origin, null, work, true, false);
        stub().willAnswer(command -> {
            if (command.input().contains("work_id=" + id)) {
                if (command.input().contains("사이트가 아직 정해지지 않았으면")
                    && command.input().contains("로그인 확인 없이 그 work_id 로 agent_plan_start")
                    && command.input().contains("사이트가 정해져 있는데 그 화면이 열리지 않거나(접속하지 못한 주소, 오류 화면) 로그인 상태를 확인하지 못하면")
                    && command.input().contains("사이트를 되묻거나 짐작해 열지 말고 로그인 확인 없이")) {
                    var loginExecution = executions.findAll().stream()
                        .filter(run -> origin.conversationId().equals(run.conversationId()) && !origin.id().equals(run.id()))
                        .findFirst().orElseThrow();
                    starts.afterLogin(dad, origin.conversationId(), id, loginExecution.id());
                    return result(command.sessionId(), "completed", "판매처를 찾는 일부터 시작했어요.");
                }
                return result(command.sessionId(), "completed", "판매처가 확인되지 않아 로그인 상태를 확인하지 못했어요.");
            }
            return result(command.sessionId(), "completed", "후보를 찾았어요.");
        });

        assertThat(start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원")).getStatus()).isEqualTo(200);
        eventually(() -> !turns.markOf(origin.conversationId()).running(), "계획 시작 답이 끝난다");

        assertThat(messages.findByConversationIdOrderByIdAsc(origin.conversationId())).extracting(ChatMessage::content)
            .doesNotContain("판매처가 확인되지 않아 로그인 상태를 확인하지 못했어요.")
            .contains("판매처를 찾는 일부터 시작했어요.");
        assertThat(statuses(id)).doesNotContain(SubtaskStatus.PLANNED);
        eventually(() -> submitted(work), "판매처를 찾는 하위 작업이 실행된다");
    }


    @Test
    @DisplayName("turn 을 예약하는 사이 기한이 지나면 시작 요청을 기록하지 않는다")
    void refusesPlanThatExpiresWhileReservingTurn() {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[LOGIN-EXPIRES]", true, false);
        Instant plannedAt = row(id, 0).plannedAt();

        assertThatExceptionOfType(ApiException.class)
            .isThrownBy(() -> starts.request(dad, origin.conversationId(), id, plannedAt, Map.of("budget", "20만 원"),
                () -> clock.advance(Duration.ofHours(24))))
            .satisfies(failure -> assertThat(failure.code()).isEqualTo(ErrorCode.PLAN_CLOSED));
        assertThat(row(id, 0).startRequestedAt()).isNull();
    }


    @Test
    @DisplayName("앞 요청이 로그인 turn 을 잡고 기록을 기다리는 동안 온 시작 요청도 바쁨 대신 시작 중 카드를 받는다")
    void serializesConcurrentLoginReservations() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[LOGIN-RACE]", true, false);
        var plannedAt = row(id, 0).plannedAt();
        var choices = Map.of("budget", "20만 원");
        CountDownLatch reserved = new CountDownLatch(1);
        CountDownLatch persist = new CountDownLatch(1);
        CountDownLatch secondCalling = new CountDownLatch(1);
        AtomicReference<TurnHandle> handle = new AtomicReference<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> starts.request(dad, origin.conversationId(), id, plannedAt, choices, () -> {
                handle.set(turns.open(dad.id(), origin.conversationId()));
                reserved.countDown();
                await(persist);
            }));
            try {
                await(reserved);
                var second = executor.submit(() -> {
                    secondCalling.countDown();
                    return start(origin, id, plannedAt, choices);
                });
                await(secondCalling);
                persist.countDown();
                var request = first.get(10, TimeUnit.SECONDS).orElseThrow();
                var response = second.get(10, TimeUnit.SECONDS);
                assertThat(response.getStatus()).isEqualTo(200);
                assertThat(json.readTree(response.getContentAsString()).path("plan").path("state").asString()).isEqualTo("STARTING");
                var whileRunning = start(origin, id, plannedAt, choices);
                assertThat(whileRunning.getStatus()).isEqualTo(200);
                assertThat(row(id, 0).startRequestedAt()).isEqualTo(request.requestedAt());
                starts.reset(dad.id(), request);
            } finally {
                persist.countDown();
                if (handle.get() != null) {
                    turns.close(handle.get());
                }
            }
        }
    }


    @Test
    @DisplayName("계획 고치기 뒤 하위 작업에 첨부되는 원문은 처음 계획을 만든 사용자 메시지다")
    void handsOverOriginalUserMessageAfterEdit() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[ORIGINAL]", false, true);
        var editedTurn = chat.send(dad, origin.conversationId(), "순서만 바꿔 줘", null);
        AgentExecution edit = executions.findById(editedTurn.executionId()).orElseThrow();

        String work = held("[EDITED-WORK]");
        draft(edit, id, work, false, false);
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
    @DisplayName("로그인 카드가 열린 동안 다른 질문의 답을 마쳐도 계획은 시작 중으로 남는다")
    void unrelatedTurnDoesNotResetAnOpenLoginCard() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[LOGIN-OPEN]", true, false);
        stub().willAnswer(command -> {
            if (command.input().contains("agent_plan_start")) {
                Long executionId = turns.markOf(origin.conversationId()).executionId();
                insertAction(executionId, origin.conversationId(), null, "LOGIN", null, null);
            }
            return result(command.sessionId(), "completed", "안내를 마쳤어요");
        });
        var response = start(origin, id, row(id, 0).plannedAt(), Map.of("budget", "20만 원"));
        assertThat(response.getStatus()).isEqualTo(200);
        eventually(() -> !turns.markOf(origin.conversationId()).running(), "로그인 카드가 있는 시작 turn 이 끝난다");
        Instant requestedAt = row(id, 0).startRequestedAt();
        assertThat(requestedAt).isNotNull();

        chat.send(dad, origin.conversationId(), "오늘 날씨도 알려 줘", null);

        assertThat(row(id, 0).startRequestedAt()).isEqualTo(requestedAt);
        assertThat(statuses(id)).containsOnly(SubtaskStatus.PLANNED);
    }


    @Test
    @DisplayName("계획 시작은 승인 줄을 만들지 않고, 하위 작업이 올린 승인 대기 중에는 작업을 이어 가지 않는다")
    void keepsApprovalSeparateFromStartingPlan() throws Exception {
        AgentExecution origin = originTurn();
        String work = held("[PLAN-APPROVAL]");
        Long id = draft(origin, null, work, false, false);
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
        Long first = draft(origin, null, "[FIRST-PLAN]", false, false);
        Long second = draft(origin, null, "[SECOND-PLAN]", false, false);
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
        Long other = draft(originTurn(), null, "[OTHER-PLAN]", false, false);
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
    @DisplayName("공용 에이전트에게 원문을 넘기는 계획은 작성과 고치기에서 거절하고 시작 뒤 권한이 바뀌면 실패 까닭을 남긴다")
    void keepsOriginalWithinPrivateAgents() throws Exception {
        AgentExecution origin = originTurn();
        Long id = draft(origin, null, "[PRIVATE-ORIGINAL]", false, true);
        var first = row(id, 0);
        worker.changeAccess(true, AgentVisibility.GROUP, dad.id());
        agents.saveAndFlush(worker);

        var created = saveDraft(origin, null, "[SHARED]", false, true);
        var edited = saveDraft(origin, id, "[SHARED-EDIT]", false, false);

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
        Long id = draft(origin, null, "[OWN-PLAN]", false, false);
        Instant plannedAt = row(id, 0).plannedAt();
        assertThat(start(another.publicId(), id, plannedAt, Map.of("budget", "20만 원")).getStatus()).isEqualTo(404);

        CurrentUser outsider = new CurrentUser(dad.id() + 1000, "outsider@example.test", "다른 사용자", dad.groupId(), dad.role());
        when(current.require()).thenReturn(outsider);
        var denied = start(origin, id, plannedAt, Map.of("budget", "20만 원"));
        assertThat(denied.getStatus()).isEqualTo(404);
        assertThat(row(id, 0).startRequestedAt()).isNull();
    }


    private Long purchasePlan(AgentExecution origin, String work) {
        var draft = new PlanDraft(List.of(new PlanStep("a", "주문서 준비", "주문서 준비", WORKER, work, List.of())),
            List.of(), List.of(), false, null, "구매 계획");
        var saved = drafts.save(dad, origin, UUID.randomUUID().toString(), draft);
        assertThat(saved.accepted()).as("%s", saved).isTrue();
        var first = row(saved.workId(), 0);
        var plan = plans.read(first).orElseThrow().withPurchasePreparation();
        texts.replacePlan(first, json.writeValueAsString(plan));
        subtasks.saveAndFlush(first);
        return saved.workId();
    }


    private Long draft(AgentExecution origin, Long id, String work, boolean login, boolean original) {
        var saved = saveDraft(origin, id, work, login, original);
        assertThat(saved.accepted()).as("%s", saved).isTrue();
        return saved.workId();
    }


    private WorkCreated saveDraft(AgentExecution origin, Long id, String work, boolean login, boolean original) {
        return drafts.save(dad, origin, UUID.randomUUID().toString(), new PlanDraft(
            List.of(new PlanStep("a", "준비하기", "준비 한 단계", WORKER, work, List.of())),
            List.of(new Question("budget", "예산", List.of("20만 원"))), List.of("한국어"), login, id, "준비 계획", original));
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
