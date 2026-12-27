package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.HistoricalChatMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan.Question;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlans;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 비서가 넘긴 계획을 시작하지 않는 일로 저장하고, 같은 일 번호로 고치고, 지금 길(더하기, 다시 하기, 그만두기, 훑기)이 계획을 시작시키지 못하게 하는 것을 고정한다
 * (docs/features/agent/plan-preview/design.md 의 「계획 만들기」, 「계획 고치기」, 「계획을 지키는 검사」, 「기한」, 「열린 계획」).
 */
@BackendIntegrationTest
class WorkPlanDraftsTest extends SubtaskTestSupport {

    @Autowired
    WorkPlanDrafts drafts;

    @Autowired
    WorkPlans plans;

    @Autowired
    WorkDelegations works;

    @Autowired
    WorkViews views;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TestClock clock;

    @Autowired
    SubtaskTexts texts;


    @BeforeEach
    void fixClock() {
        clock.set(Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }


    /** 남은 계획 줄을 접어 공통 정리가 끝 상태를 기다리다 멈추지 않게 한다. 하위 클래스의 정리가 먼저 돈다. */
    @AfterEach
    void foldLeftPlans() {
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
        checks.deleteAll();
        clock.reset();
    }


    @Test
    @DisplayName("저장해 둔 옛 계획은 구매와 시작 주체 칸이 없어도 조건과 단계를 읽는다")
    void readsLegacyPlanWithoutPurchaseFields() {
        AgentExecution origin = originTurn();
        WorkCreated saved = save(origin, "legacy-plan", draft(null, List.of(step("look", "비교", List.of())), List.of()));
        Long workId = saved.workId();
        var legacy = row(workId, 0);
        texts.replacePlan(legacy, """
            {"v":1,"questions":[],"known":["예산 30만 원"],"steps":[{"summary":"후보 비교"}],
             "loginCheck":false,"conditions":"예산 30만 원","withUserMessage":false,"loginExecutionId":null}
            """);
        subtasks.saveAndFlush(legacy);

        assertThat(plans.read(row(workId, 0))).hasValueSatisfying(plan -> {
            assertThat(plan.known()).containsExactly("예산 30만 원");
            assertThat(plan.conditions()).isEqualTo("예산 30만 원");
            assertThat(plan.steps().getFirst().summary()).isEqualTo("후보 비교");
            assertThat(plan.purchasePreparation()).isNull();
            assertThat(plan.startedByHuman()).isNull();
        });
    }


    @Test
    @DisplayName("셋으로 만든 계획은 줄 셋이 PLANNED 이고 차례 정하기와 훑기 뒤에도 실행이 없으며 4자리 셈에 들지 않는다")
    void savesPlanWithoutStarting() {
        AgentExecution origin = originTurn();

        WorkCreated created = save(origin, "plan-1", draft(null,
            List.of(step("book", "[PB]", List.of("olive")), step("olive", "[PO]", List.of()), step("pay", "[PP]", List.of("book"))),
            List.of(new Question("budget", "예산(1박)", List.of("20만 원까지", "30만 원까지", "상관없음")))));

        assertThat(created.accepted()).as("결과: %s", created).isTrue();
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(created.workId());
        assertThat(rows).extracting(DelegatedSubtask::status).containsOnly(SubtaskStatus.PLANNED).hasSize(3);
        assertThat(rows).extracting(store::name).as("after 를 따른 순서가 줄 순번이다").containsExactly("[PO] 이름", "[PB] 이름", "[PP] 이름");
        assertThat(created.subtaskIds()).containsExactlyElementsOf(rows.stream().map(DelegatedSubtask::id).toList());
        assertThat(rows.get(1).dependsOn()).containsExactly(rows.get(0).id());
        scheduler.schedule(dad.id());
        scheduler.sweepOnce();
        assertThat(statuses(created.workId())).containsOnly(SubtaskStatus.PLANNED);
        assertThat(rows).allSatisfy(row -> assertThat(subtasks.findById(row.id()).orElseThrow().currentExecutionId()).isNull());
        assertThat(subtasks.countRunningSlots(dad.id())).isZero();
        assertThat(submitted("[PO]") || submitted("[PB]") || submitted("[PP]")).as("대역 Hermes 에 지시가 가지 않는다").isFalse();

        WorkPlanView.Plan plan = planOf(origin, created.workId());
        assertThat(plan.state()).isEqualTo(WorkPlanView.State.PLANNED);
        assertThat(plan.questions()).extracting(Question::label).containsExactly("예산(1박)");
        assertThat(plan.steps()).extracting(WorkPlanView.Step::summary).containsExactly("[PO] 를 찾는다", "[PB] 를 찾는다", "[PP] 를 찾는다");
    }


    @Test
    @DisplayName("질문 넷, 칩 일곱, 41자 칩, 빈 단계 설명은 아무것도 저장하지 않고 고칠 칸을 담아 거절한다")
    void refusesPlanOverLimits() {
        AgentExecution origin = originTurn();
        long before = subtasks.count();
        List<PlanStep> one = List.of(step("a", "[X]", List.of()));
        List<Question> four = IntStream.range(0, 4).mapToObj(index -> new Question("q" + index, "질문", List.of("예"))).toList();

        assertRefused(origin, draft(null, one, four), Refusal.INVALID_STEPS);
        assertRefused(origin, draft(null, one, List.of(new Question("q", "질문", List.of("1", "2", "3", "4", "5", "6", "7")))),
            Refusal.INVALID_STEPS);
        assertRefused(origin, draft(null, one, List.of(new Question("q", "질문", List.of("가".repeat(41))))), Refusal.INVALID_STEPS);
        assertRefused(origin, draft(null, List.of(new PlanStep("a", "[X] 이름", " ", WORKER, "[X] 를 한다", List.of())), List.of()),
            Refusal.INVALID_STEPS);
        List<PlanStep> nine = IntStream.range(0, 9).mapToObj(index -> step("k" + index, "[N" + index + "]", List.of())).toList();
        assertRefused(origin, draft(null, nine, List.of()), Refusal.TOO_MANY_STEPS);

        assertThat(subtasks.count()).isEqualTo(before);
    }


    @Test
    @DisplayName("같은 work_id 로 고치면 일 번호가 같고 줄이 줄거나 늘며 계획 시각이 새로 적히고, 같은 고침 요청은 한 번만 고친다")
    void editsSameWorkInPlace() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "edit-1", draft(null,
            List.of(step("a", "[E1]", List.of()), step("b", "[E2]", List.of("a")), step("c", "[E3]", List.of("b"))), List.of())).workId();
        Instant firstPlanned = row(workId, 0).plannedAt();
        clock.advance(Duration.ofHours(1));

        WorkCreated shrunk = save(origin, "edit-2", draft(workId, List.of(step("a", "[F1]", List.of()), step("b", "[F2]", List.of("a"))), List.of()));
        WorkCreated replay = save(origin, "edit-2", draft(workId, List.of(step("a", "[G1]", List.of())), List.of()));

        assertThat(shrunk.accepted()).as("결과: %s", shrunk).isTrue();
        assertThat(shrunk.workId()).isEqualTo(workId);
        assertThat(replay.subtaskIds()).isEqualTo(shrunk.subtaskIds());
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        assertThat(rows).extracting(store::name).containsExactly("[F1] 이름", "[F2] 이름");
        assertThat(rows).allSatisfy(row -> assertThat(row.plannedAt()).isAfter(firstPlanned));
        assertThat(rows.get(1).dependsOn()).containsExactly(workId);

        WorkCreated grown = save(origin, "edit-3", draft(workId, List.of(step("a", "[H1]", List.of()), step("b", "[H2]", List.of("a")),
            step("c", "[H3]", List.of("a")), step("d", "[H4]", List.of("b", "c"))), List.of()));

        rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        assertThat(grown.workId()).isEqualTo(workId);
        assertThat(rows).extracting(DelegatedSubtask::seq).containsExactly(0, 1, 2, 3);
        assertThat(rows).extracting(store::name).containsExactly("[H1] 이름", "[H2] 이름", "[H3] 이름", "[H4] 이름");
        assertThat(rows).extracting(DelegatedSubtask::status).containsOnly(SubtaskStatus.PLANNED);
        assertThat(rows.get(3).dependsOn()).containsExactly(rows.get(1).id(), rows.get(2).id());
        assertThat(planOf(origin, workId).steps()).extracting(WorkPlanView.Step::summary)
            .containsExactly("[H1] 를 찾는다", "[H2] 를 찾는다", "[H3] 를 찾는다", "[H4] 를 찾는다");
    }


    @Test
    @DisplayName("23시간째 고친 계획은 그때부터 24시간 열려 있고, 기한 뒤 고치기는 PLAN_CLOSED, 훑기 뒤 UNSTARTED 로 접혀 열린 일 목록에서 빠진다")
    void expiresTwentyFourHoursAfterLastEdit() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "ttl-1", draft(null, List.of(step("a", "[T1]", List.of())), List.of())).workId();

        clock.advance(Duration.ofHours(23));
        assertThat(save(origin, "ttl-2", draft(workId, List.of(step("a", "[T2]", List.of())), List.of())).accepted()).isTrue();
        clock.advance(Duration.ofHours(23));
        assertThat(save(origin, "ttl-3", draft(workId, List.of(step("a", "[T3]", List.of())), List.of())).accepted())
            .as("고친 때부터 23시간이라 아직 열려 있다").isTrue();
        clock.advance(Duration.ofHours(25));
        WorkCreated late = save(origin, "ttl-4", draft(workId, List.of(step("a", "[T4]", List.of())), List.of()));
        assertThat(views.open(dad.id(), origin.conversationId())).as("기한이 지난 계획은 agent_status 목록에 없다").isEmpty();
        assertThat(planOf(origin, workId).state()).isEqualTo(WorkPlanView.State.EXPIRED);

        scheduler.sweepOnce();

        assertThat(late.refusal()).isEqualTo(Refusal.PLAN_CLOSED);
        assertThat(late.detail()).contains("24시간");
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.UNSTARTED);
        assertThat(row(workId, 0).workFinishedAt()).isNotNull();
        assertThat(planOf(origin, workId).state()).isEqualTo(WorkPlanView.State.UNSTARTED);
    }


    @Test
    @DisplayName("같은 대화의 다른 turn 이 끝나거나 다른 답이 멈춰도 계획은 그대로다")
    void otherTurnsLeavePlanAlone() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "talk-1", draft(null, List.of(step("a", "[K1]", List.of())), List.of())).workId();

        AgentExecution other = originTurn();
        assertThat(other.conversationId()).isEqualTo(origin.conversationId());
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", other.id());
        scheduler.sweepOnce();

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.PLANNED);
    }


    @Test
    @DisplayName("예약 작업, 먼저 살펴보기, 위임의 자식, 하위 작업 안의 실행은 계획을 만들지 못하고 줄이 생기지 않는다")
    void refusesUnattendedOrigins() {
        AgentExecution scheduled = originTurn();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", scheduled.id());
        AgentExecution check = originTurn();
        ProactiveCheck started = ProactiveCheck.started(dad.id(), check.agentId(), check.conversationId(), CheckTrigger.MANUAL, false,
            clock.instant());
        started.attachRoot(check.id(), "check-root-session");
        checks.saveAndFlush(started);
        AgentExecution child = originTurn();
        jdbc.update("UPDATE agent_execution SET delegation_key = ? WHERE id = ?", "tool:child-" + UUID.randomUUID(), child.id());
        AgentExecution origin = originTurn();
        Long running = create(origin, step(held("[IN1]")));
        eventually(() -> row(running, 0).currentExecutionId() != null, "하위 작업 실행이 생긴다");
        AgentExecution inside = executions.findById(row(running, 0).currentExecutionId()).orElseThrow();
        long before = subtasks.count();

        for (AgentExecution unattended : List.of(executions.findById(scheduled.id()).orElseThrow(), check,
            executions.findById(child.id()).orElseThrow())) {
            WorkCreated refused = save(unattended, "plain-" + unattended.id(), draft(null, List.of(step("a", "[U1]", List.of())), List.of()));
            assertThat(refused.refusal()).as("실행 %s", unattended.id()).isEqualTo(Refusal.NOT_ALLOWED);
        }
        WorkCreated insideRefused = save(inside, "inside-plan", draft(null, List.of(step("a", "[U2]", List.of())), List.of()));

        assertThat(insideRefused.refusal()).isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(insideRefused.detail()).contains("하위 작업 안에서는 계획 없이");
        assertThat(subtasks.count()).isEqualTo(before);
        release("[IN1]");
    }


    @Test
    @DisplayName("계획에 work_id 더하기와 replaces 는 PLAN_NOT_STARTED 로 거절되고, 줄 그만두기와 만든 답 멈추기는 계획 전체를 접는다")
    void guardsPlanFromCurrentPaths() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "guard-1", draft(null, List.of(step("a", "[GA]", List.of()), step("b", "[GB]", List.of())), List.of()))
            .workId();
        Long second = row(workId, 1).id();

        WorkCreated added = works.create(dad, origin, "guard-add", List.of(new WorkStep("c", "[GC] 이름", WORKER, "[GC] 를 한다", List.of(),
            List.of(), null)), workId, null, Map.of());
        WorkCreated redone = works.create(dad, origin, "guard-redo", List.of(new WorkStep("b", "[GD] 이름", WORKER, "[GD] 를 한다", List.of(),
            List.of(), second)), null, null, Map.of());

        assertThat(added.refusal()).isEqualTo(Refusal.PLAN_NOT_STARTED);
        assertThat(added.detail()).contains("preview");
        assertThat(redone.refusal()).isEqualTo(Refusal.PLAN_NOT_STARTED);
        WorkCreated buying = works.create(dad, origin, "guard-buy", List.of(new WorkStep("b", "[GH] 이름", WORKER, "[GH] 를 한다", List.of(),
            List.of(), second, PurchaseScope.BUY)), null, null, Map.of());
        assertThat(buying.refusal()).as("구매를 적어도 시작하지 않은 계획이라는 답이 먼저다").isEqualTo(Refusal.PLAN_NOT_STARTED);
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.PLANNED, SubtaskStatus.PLANNED);

        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, second);
        assertThat(statuses(workId)).as("줄 하나만이 아니라 계획 전체를 접는다").containsExactly(SubtaskStatus.UNSTARTED, SubtaskStatus.UNSTARTED);
        WorkCreated foldedEdit = save(origin, "guard-edit", draft(workId, List.of(step("a", "[GF]", List.of())), List.of()));
        assertThat(foldedEdit.refusal()).isEqualTo(Refusal.PLAN_CLOSED);
        assertThat(foldedEdit.detail()).as("접힌 까닭을 단정하지 않는다").startsWith("접힌 계획이다").doesNotContain("24시간");

        AgentExecution stoppedAnswer = originTurn();
        Long stoppedPlan = save(stoppedAnswer, "guard-2", draft(null, List.of(step("a", "[GE]", List.of())), List.of())).workId();
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", stoppedAnswer.id());
        scheduler.sweepOnce();
        assertThat(statuses(stoppedPlan)).as("계획을 만든 답을 멈추면 접힌다").containsExactly(SubtaskStatus.UNSTARTED);
    }


    @Test
    @DisplayName("계획을 만든 답을 다시 만들었거나 쓸 수 없는 대화의 계획, 다른 대화의 work_id 는 고치지 못한다")
    void refusesEditOutsideOpenPlace() {
        AgentExecution origin = originTurn();
        Long regenerated = save(origin, "open-1", draft(null, List.of(step("a", "[O1]", List.of())), List.of())).workId();
        ChatMessage answer = messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(origin.conversationId(), List.of(origin.id()),
            MessageRole.ASSISTANT).getFirst();
        messages.saveAndFlush(HistoricalChatMessages.regeneratedAnswer(origin.conversationId(), "다시 만든 답", null, answer.id(), clock.instant()));

        WorkCreated stale = save(origin, "open-2", draft(regenerated, List.of(step("a", "[O2]", List.of())), List.of()));

        assertThat(stale.refusal()).isEqualTo(Refusal.PLAN_CLOSED);
        assertThat(store.name(row(regenerated, 0))).isEqualTo("[O1] 이름");

        AgentExecution later = originTurn();
        Long readOnly = save(later, "open-3", draft(null, List.of(step("a", "[O3]", List.of())), List.of())).workId();
        jdbc.update("UPDATE conversation SET purpose = 'CHAT' WHERE id = ?", later.conversationId());
        assertThat(save(later, "open-4", draft(readOnly, List.of(step("a", "[O4]", List.of())), List.of())).refusal())
            .isEqualTo(Refusal.PLAN_CLOSED);
        jdbc.update("UPDATE conversation SET purpose = 'ROOM' WHERE id = ?", later.conversationId());

        jdbc.update("UPDATE delegated_subtask SET conversation_id = conversation_id + 1000000 WHERE work_id = ?", readOnly);
        assertThat(save(later, "open-5", draft(readOnly, List.of(step("a", "[O5]", List.of())), List.of())).refusal())
            .isEqualTo(Refusal.NOT_FOUND);
    }


    @Test
    @DisplayName("agent_code 를 비운 단계는 계획을 만든 turn 의 에이전트가 맡는다")
    void emptyAgentCodeMeansTurnAgent() {
        AgentExecution origin = originTurn();

        WorkCreated created = save(origin, "self-1", draft(null,
            List.of(new PlanStep("cart", "[S1] 이름", "장바구니에 담는다", null, "[S1] 를 한다", List.of())), List.of()));

        assertThat(created.accepted()).as("결과: %s", created).isTrue();
        assertThat(row(created.workId(), 0).agentId()).isEqualTo(origin.agentId());
    }


    @Test
    @DisplayName("계획으로 시작한 줄을 replaces 로 고치면 새 설명을 담은 계획 JSON 을 읽을 수 있다")
    void redoKeepsUpdatedPlanTextReadable() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "redo-plan-1", draft(null, List.of(step("a", "[RP1]", List.of())), List.of())).workId();
        // 시작한 계획의 대기 줄을 만든다. 실행 정리와 경합하지 않고 계획 글을 고치는 동작을 확인한다
        jdbc.update("UPDATE delegated_subtask SET status = 'WAITING' WHERE work_id = ?", workId);

        WorkCreated redone = works.create(dad, origin, "redo-plan-2", List.of(new WorkStep("a", "[RP2] 이름", WORKER, "[RP2] 를 한다",
            List.of(), List.of(), row(workId, 0).id())), null, null, Map.of());

        assertThat(redone.accepted()).as("결과: %s", redone).isTrue();
        assertThat(texts.plan(row(workId, 0))).hasValueSatisfying(json -> assertThat(json).contains("[RP2] 를 한다").doesNotContain("[RP1] 를 찾는다"));
    }


    private WorkPlanView.Plan planOf(AgentExecution origin, Long workId) {
        return plans.views(dad.id(), origin.conversationId()).stream()
            .filter(view -> view.workId().equals(workId))
            .findFirst()
            .orElseThrow()
            .plan();
    }


    @Test
    @DisplayName("사람이 만든 계획을 예약 지시를 다시 시도한 답이 고치면 남은 단계와 더한 단계가 모두 사람이 시작하지 않은 일이 된다")
    void unattendedEditMarksWholePlan() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "human-plan", draft(null, List.of(step("a", "[U1]", List.of())), List.of())).workId();
        List<PlanStep> two = List.of(step("a", "[U1]", List.of()), step("b", "[U2]", List.of("a")));

        assertThat(save(originTurn(), "human-edit", draft(workId, two, List.of())).accepted()).isTrue();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::unattendedEdit).containsExactly(false, false);

        AgentExecution retried = originTurn();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", retried.id());
        List<PlanStep> three = List.of(two.getFirst(), two.getLast(), step("c", "[U3]", List.of("b")));
        assertThat(save(retried, "retried-edit", draft(workId, three, List.of())).accepted()).isTrue();

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::unattendedEdit).containsExactly(true, true, true);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(store::name).containsExactly("[U1] 이름", "[U2] 이름", "[U3] 이름");
    }


    @Test
    @DisplayName("구매를 맡긴 계획은 구매 단계를 그대로 두면 고칠 수 있고, 구매를 새로 더하거나 옮기면 아무것도 바꾸지 않고 거절한다")
    void refusesNewPurchaseInPlanEdit() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE WHERE id = ?", origin.id());
        Long workId = save(origin, "buy-plan", draft(null, List.of(purchase("buy", "[B1]")), List.of())).workId();
        assertThat(row(workId, 0).purchaseScope()).isEqualTo(PurchaseScope.BUY);

        assertThat(save(origin, "buy-edit", draft(workId, List.of(purchase("buy", "[B2]"), step("note", "[B3]", List.of("buy"))), List.of())).accepted()).isTrue();
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(DelegatedSubtask::purchaseScope).containsExactly(PurchaseScope.BUY, null);

        assertRefused(origin, draft(workId, List.of(purchase("buy", "[B4]"), purchase("more", "[B5]")), List.of()), Refusal.PURCHASE_NOT_REPLACEABLE);
        assertRefused(origin, draft(workId, List.of(step("find", "[B6]", List.of()), purchase("buy", "[B7]")), List.of()), Refusal.PURCHASE_NOT_REPLACEABLE);

        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).extracting(store::name).containsExactly("[B2] 이름", "[B3] 이름");
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.PLANNED, SubtaskStatus.PLANNED);
        assertThat(row(workId, 0).purchaseScope()).isEqualTo(PurchaseScope.BUY);
    }


    private WorkCreated save(AgentExecution origin, String key, PlanDraft draft) {
        return drafts.save(dad, origin, key, draft);
    }


    private void assertRefused(AgentExecution origin, PlanDraft draft, Refusal refusal) {
        WorkCreated result = save(origin, "refused-" + UUID.randomUUID(), draft);
        assertThat(result.refusal()).as("결과: %s", result).isEqualTo(refusal);
        assertThat(result.detail()).isNotBlank();
    }


    private static PlanDraft draft(Long workId, List<PlanStep> steps, List<Question> questions) {
        return new PlanDraft(steps, questions, List.of(), workId, null);
    }


    private static PlanStep purchase(String key, String mark) {
        return new PlanStep(key, mark + " 이름", mark + " 를 산다", WORKER, mark + " 를 한다", List.of(), PurchaseScope.BUY, List.of(), null);
    }


    private static PlanStep step(String key, String mark, List<String> after) {
        return new PlanStep(key, mark + " 이름", mark + " 를 찾는다", WORKER, mark + " 를 한다", after);
    }
}
