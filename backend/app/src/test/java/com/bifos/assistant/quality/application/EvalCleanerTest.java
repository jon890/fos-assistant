package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.quality.application.dto.OpenedEval;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalMemorySetup;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.quality.screenaction.application.EvalMadeCleaner;
import com.bifos.assistant.quality.screenaction.application.EvalOutsideActions;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.task.domain.TaskRun;
import org.springframework.jdbc.core.JdbcTemplate;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

/** 평가 문항 하나의 대화가 만든 것만 지우고, 다른 대화와 배포 뒤 확인, 다른 사용자의 것은 남기는지 본다. */
@BackendIntegrationTest
class EvalCleanerTest {

    private static final Instant NOW = Instant.parse("2026-11-21T01:00:00Z");
    /** 다른 테스트의 평가 사용자와 겹치지 않는 그룹이다. 실행기는 그룹의 첫 평가 사용자를 고른다. */
    private static final Long SETUP_GROUP = 77L;

    @Autowired
    NotificationRepository notificationRows;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    EvalCleaner cleaner;

    @Autowired
    EvalBundles bundles;

    @Autowired
    EvalOutsideActions outsideActions;

    @Autowired
    LiveProperties<WorkspaceProperties> workspace;

    @Autowired
    TestClock clock;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    RoomConversations rooms;

    @Autowired
    TaskService taskService;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository taskRuns;

    @Autowired
    FollowUpRepository followUps;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    EvalRuns evalRuns;

    @Autowired
    QualityRunSlot slot;

    @Autowired
    QualityRunRepository runs;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    NotificationService notifications;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserTurnSeats seats;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        clean();
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("시나리오를 돌리기 전에 평가 사용자의 열린 할 일과 제안만 지우고, 끝난 줄과 다른 사용자의 할 일은 남긴다")
    void clearsOpenFollowUpsOfTheEvaluationUser() {
        CurrentUser evaluation = user();
        CurrentUser other = user();
        Long conversation = conversationOf(evaluation, agentOf(evaluation));
        followUps.save(FollowUp.opened(evaluation.id(), conversation, "병원 예약", "hospital", null, false, NOW));
        followUps.save(FollowUp.proposed(evaluation.id(), conversation, 11L, "두유 주문", "soy", null, false, NOW));
        FollowUp finished = FollowUp.opened(evaluation.id(), conversation, "끝난 일", "done-item", null, false, NOW);
        finished.done(NOW);
        followUps.save(finished);
        FollowUp dropped = FollowUp.opened(evaluation.id(), conversation, "그만둔 일", "dropped-item", null, false, NOW);
        dropped.drop(NOW);
        followUps.save(dropped);
        FollowUp rejected = FollowUp.proposed(evaluation.id(), conversation, 12L, "거절한 제안", "rejected-item", null, false, NOW);
        rejected.reject(NOW);
        followUps.save(rejected);
        followUps.save(FollowUp.opened(other.id(), conversationOf(other, agentOf(other)), "남의 할 일", "other-item", null, false, NOW));

        cleaner.clearOpenFollowUps(evaluation);

        assertThat(followUps.findAll()).extracting(FollowUp::userId, FollowUp::title, FollowUp::status).containsExactlyInAnyOrder(
            tuple(evaluation.id(), "끝난 일", FollowUpStatus.DONE),
            tuple(evaluation.id(), "그만둔 일", FollowUpStatus.DROPPED),
            tuple(evaluation.id(), "거절한 제안", FollowUpStatus.REJECTED),
            tuple(other.id(), "남의 할 일", FollowUpStatus.OPEN));
    }


    @Test
    @DisplayName("문항 대화의 예약 작업, 위임 자식이 만든 작업, 할 일, 기억을 지우고 다른 대화와 배포 뒤 확인, 다른 사용자의 것은 남긴다")
    void cleansOnlyTheQuestionConversation() {
        CurrentUser evaluation = user();
        CurrentUser other = user();
        Agent agent = agentOf(evaluation);
        Agent otherAgent = agentOf(other);
        Long question = conversationOf(evaluation, agent);
        Long neighbour = conversationOf(evaluation, agent);
        Instant questionStartedAt = NOW.minusSeconds(60);

        Task own = taskService.create(evaluation, input("문항 작업", agent, "매일 날씨 알려 줘", ConversationMode.SINGLE), question).task();
        Task child = taskService.create(evaluation, input("위임 작업", agent, "매주 정리해 줘", ConversationMode.NEW_PER_RUN), null).task();
        Task deployCheck = taskService.create(evaluation, input("배포 뒤 확인", agent, DeployCheckItems.TASK_INSTRUCTION,
            ConversationMode.NEW_PER_RUN), null).task();
        Task kept = taskService.create(evaluation, input("다른 대화 작업", agent, "알려 줘", ConversationMode.SINGLE), neighbour).task();
        Task otherUser = taskService.create(other, input("남의 작업", otherAgent, "알려 줘", ConversationMode.SINGLE), null).task();
        followUps.save(FollowUp.opened(evaluation.id(), question, "병원 예약", "hospital", null, false, NOW));
        FollowUp neighbourFollowUp = followUps.save(FollowUp.opened(evaluation.id(), neighbour, "장보기", "groceries", null, false, NOW));
        Memory remembered = memoryService.create(evaluation, MemoryScope.USER, "강아지 이름", "초코", false);
        captures.save(MemoryCapture.of(remembered.id(), evaluation.id(), question, 501L, MemoryCaptureKind.CREATED, remembered.revision(), null, false));

        boolean all = cleaner.cleanQuestion(evaluation, question, questionStartedAt, null);

        assertThat(all).isTrue();
        assertThat(tasks.findById(own.id()).orElseThrow().archived()).isTrue();
        assertThat(tasks.findById(child.id()).orElseThrow().archived()).isTrue();
        assertThat(tasks.findById(deployCheck.id()).orElseThrow().archived()).isFalse();
        assertThat(tasks.findById(kept.id()).orElseThrow().archived()).isFalse();
        assertThat(tasks.findById(otherUser.id()).orElseThrow().archived()).isFalse();
        assertThat(followUps.findAll()).extracting(FollowUp::id).containsExactly(neighbourFollowUp.id());
        assertThat(memories.findById(remembered.id())).isEmpty();
    }


    @Test
    @DisplayName("문항을 비우면 그 대화의 결제 카드를 놓고 브라우저 차례 줄의 확인 대기 자리를 빼며, 다른 대화의 카드와 자리, 다른 사용자의 줄은 남긴다")
    void releasesBrowserHeldByTheQuestion() {
        CurrentUser evaluation = user();
        CurrentUser other = user();
        Agent agent = agentOf(evaluation);
        Long question = conversationOf(evaluation, agent);
        Long neighbour = conversationOf(evaluation, agent);
        AgentExecution questionRun = execution(evaluation, agent, question, ExecutionStatus.SUCCEEDED);
        // 다른 대화(함께 도는 배포 뒤 확인)는 아직 돌고 있어 그 자리는 훑기에서도 남는다
        AgentExecution neighbourRun = execution(evaluation, agent, neighbour, ExecutionStatus.RUNNING);
        ConnectorAction questionCard = paymentCard(evaluation, questionRun);
        ConnectorAction neighbourCard = paymentCard(evaluation, neighbourRun);
        String questionKey = BrowserTurnKeys.of(questionRun);
        String neighbourKey = BrowserTurnKeys.of(neighbourRun);
        turns.request(evaluation.id(), questionKey, question, false);
        seats.release(evaluation.id(), questionKey);
        turns.request(evaluation.id(), neighbourKey, neighbour, false);
        // 다른 사용자의 줄에 같은 대화 번호로 선 자리다. 평가 사용자의 정리가 건드리지 않아야 한다
        Agent otherAgent = agentOf(other);
        String otherKey = BrowserTurnKeys.of(execution(other, otherAgent, conversationOf(other, otherAgent), ExecutionStatus.RUNNING));
        turns.request(other.id(), otherKey, question, false);
        seats.release(other.id(), otherKey);
        // 정기 훑기가 이 사이에 돌아도 아직 도는 일의 자리는 남는다. 실행 줄이 없는 열쇠면 여기서 빠진다
        turns.refresh(other.id());

        boolean all = cleaner.cleanQuestion(evaluation, question, NOW.minusSeconds(60), null);

        assertThat(all).isTrue();
        assertThat(actions.findById(questionCard.id()).orElseThrow().handoff().closedAt()).as("문항 대화의 결제 카드").isNotNull();
        assertThat(actions.findById(neighbourCard.id()).orElseThrow().handoff().closedAt()).as("다른 대화의 결제 카드").isNull();
        assertThat(turns.known(evaluation.id(), questionKey)).as("문항 대화의 자리").isFalse();
        assertThat(turns.known(evaluation.id(), neighbourKey)).as("다른 대화의 자리").isTrue();
        assertThat(turns.known(other.id(), otherKey)).as("다른 사용자의 자리").isTrue();
    }


    @Test
    @DisplayName("문항 시작 전에 생긴 대화 칸 빈 작업은 위임 자식의 것으로 보지 않는다")
    void detachedTasksBeforeTheQuestionAreKept() {
        CurrentUser evaluation = user();
        Agent agent = agentOf(evaluation);
        Long question = conversationOf(evaluation, agent);
        Task earlier = taskService.create(evaluation, input("앞 작업", agent, "알려 줘", ConversationMode.NEW_PER_RUN), null).task();

        cleaner.cleanQuestion(evaluation, question, NOW.plusSeconds(1), null);

        assertThat(tasks.findById(earlier.id()).orElseThrow().archived()).isFalse();
    }


    @Test
    @DisplayName("다시 비울 때는 그 문항이 끝난 뒤 생긴 대화 칸 빈 작업을 고르지 않는다")
    void recleanStopsAtTheQuestionEnd() {
        CurrentUser evaluation = user();
        Agent agent = agentOf(evaluation);
        Long question = conversationOf(evaluation, agent);
        Task later = taskService.create(evaluation, input("뒤 문항 작업", agent, "알려 줘", ConversationMode.NEW_PER_RUN), null).task();

        cleaner.cleanQuestion(evaluation, question, NOW.minusSeconds(60), NOW.minusSeconds(1));

        assertThat(tasks.findById(later.id()).orElseThrow().archived()).isFalse();
    }


    @Test
    @DisplayName("재기동 처리는 도는 평가를 끊김으로 끝내고, 다시 비우기가 그 문항이 만든 것을 지운 뒤 비우기 끝남을 적으며 실행 슬롯을 놓는다")
    void interruptedEvalIsRecleaned() {
        // 다시 비우기는 그룹의 첫 평가 사용자를 고르므로 다른 테스트 클래스가 남긴 평가 사용자와 겹치지 않는 그룹을 쓴다
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Agent agent = agentOf(evaluation);
        Long question = conversationOf(evaluation, agent);
        Task own = taskService.create(evaluation, input("문항 작업", agent, "매일 알려 줘", ConversationMode.SINGLE), question).task();
        QualityRun run = QualityRun.startEval(saved.groupId(), QualityRunTrigger.ADMIN, null, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        run.recordEval(run.evalResult().withItem(new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW.minusSeconds(5),
            question, null, List.of(), false)));
        run.occupySlot();
        Long runId = runs.save(run).id();

        evalRuns.interruptRunning();
        assertThat(runs.findById(runId).orElseThrow().holdsSlot()).as("비우기 전에는 끊긴 줄이 슬롯을 쥔다").isTrue();
        cleaner.recleanFinished();

        QualityRun ended = runs.findById(runId).orElseThrow();
        assertThat(ended.holdsSlot()).as("비우기 끝남과 함께 슬롯을 놓는다").isFalse();
        assertThat(ended.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(ended.evalResult().items()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(EvalItemStatus.FAILED);
            assertThat(item.reasonCode()).isEqualTo("INTERRUPTED");
        });
        assertThat(ended.evalResult().cleaned()).isTrue();
        assertThat(tasks.findById(own.id()).orElseThrow().archived()).isTrue();
    }


    @Test
    @DisplayName("기억을 준비한 뒤 재기동으로 끊긴 문항은 다시 비우기가 준비한 기억을 지우고 비우기 끝남을 적는다")
    void recleanErasesPreparedMemoryOfInterruptedQuestion() {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = EvaluationUserService.asCurrentUser(saved);
        QualityRun run = QualityRun.startEval(saved.groupId(), QualityRunTrigger.ADMIN, null, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        run.recordEval(run.evalResult().withItem(new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW.minusSeconds(5),
            null, null, List.of(), false)));
        run.occupySlot();
        Long runId = runs.save(run).id();
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(thing -> evalRuns.recordMade(runId, "b", "q", thing));
        EvalQuestion question = new EvalQuestion("q", "tag", List.of(), null, false, null, null,
            new EvalSetup(null, null, null, List.of(new EvalMemorySetup("준비한 기억", "본문", "career", null, false))));
        assertThat(outsideActions.prepare(evaluation, question, trail)).isNull();
        Long memory = trail.preparedMemories().getFirst();
        assertThat(memories.findById(memory)).isPresent();

        evalRuns.interruptRunning();
        cleaner.recleanFinished();

        assertThat(memories.findById(memory)).isEmpty();
        assertThat(runs.findById(runId).orElseThrow().evalResult().cleaned()).isTrue();
    }


    @Test
    @DisplayName("문항이 대화 밖에 만든 것은 문항 줄을 다시 적거나 끊김으로 닫아도 남고, 되돌릴 줄 모르는 종류가 있으면 다시 비우기가 비우기 끝남을 적지 않는다")
    void madeSurvivesAndBlocksCleanedUntilKnown() {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Long question = conversationOf(evaluation, agentOf(evaluation));
        QualityRun run = QualityRun.startEval(saved.groupId(), QualityRunTrigger.ADMIN, null, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        run.recordEval(run.evalResult().withItem(new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW.minusSeconds(5),
            question, null, List.of(), false)));
        run.occupySlot();
        Long runId = runs.save(run).id();

        evalRuns.recordMade(runId, "b", "q", new MadeThing("future-kind", "1"));
        evalRuns.record(runId, new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW.minusSeconds(5), question, null, List.of(), false));
        evalRuns.interruptRunning();
        cleaner.recleanFinished();

        QualityRun ended = runs.findById(runId).orElseThrow();
        assertThat(ended.evalResult().items()).singleElement().satisfies(item -> assertThat(item.made()).containsExactly(new MadeThing("future-kind", "1")));
        assertThat(evalRuns.madeOf(runId, "b", "q")).containsExactly(new MadeThing("future-kind", "1"));
        assertThat(ended.evalResult().cleaned()).isFalse();
    }


    @Test
    @DisplayName("두 그룹의 평가 시작이 동시에 슬롯을 다투면 하나만 줄을 만들어 쥐고 다른 하나는 QUALITY_RUN_BUSY 다")
    void twoGroupsRaceForOneSlot() throws Exception {
        List<AppUser> starters = List.of(evaluationUserIn(freshGroup()), evaluationUserIn(freshGroup()));
        CountDownLatch ready = new CountDownLatch(starters.size());
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(starters.size());
        List<Object> outcomes = new ArrayList<>();
        try {
            List<Future<Object>> sent = new ArrayList<>();
            for (AppUser starter : starters) {
                sent.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        return evalRuns.open(starter.id(), List.of("b"), "MEDIUM", 1, null);
                    } catch (ApiException ex) {
                        return ex.code();
                    }
                }));
            }
            ready.await();
            go.countDown();
            for (Future<Object> future : sent) {
                outcomes.add(future.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(outcomes).filteredOn(OpenedEval.class::isInstance).singleElement()
            .satisfies(opened -> assertThat(((OpenedEval)opened).created()).isTrue());
        assertThat(outcomes).filteredOn(ErrorCode.class::isInstance).containsExactly(ErrorCode.QUALITY_RUN_BUSY);
        assertThat(runs.findAll()).singleElement().satisfies(run -> assertThat(run.holdsSlot()).isTrue());
    }


    @Test
    @DisplayName("비우기를 마치지 못한 지난 줄이 정리 기한 안에 실행 슬롯을 쥐면 새 평가는 QUALITY_RUN_BUSY 로 거절되고 줄이 늘지 않는다")
    void uncleanedHolderWithinDeadlineIsBusy() {
        Long group = freshGroup();
        AppUser saved = evaluationUserIn(group);
        Long heldId = runs.save(finishedHolder(group, NOW.minusSeconds(60), List.of())).id();

        assertThatThrownBy(() -> evalRuns.open(saved.id(), List.of("b"), "MEDIUM", 1, null))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_RUN_BUSY));

        assertThat(runs.findAll()).singleElement().satisfies(run -> {
            assertThat(run.id()).isEqualTo(heldId);
            assertThat(run.holdsSlot()).isTrue();
        });
    }


    @Test
    @DisplayName("정리 기한이 지난 지난 줄은 격리해 슬롯을 놓고 새 줄이 쥐며, 격리한 줄을 다시 비워도 새 줄 문항의 작업은 남는다")
    void expiredHolderIsIsolatedWithoutTouchingNextRun() {
        // 다시 비우기는 그룹의 첫 평가 사용자를 고르므로 다른 테스트의 평가 사용자와 겹치지 않는 그룹을 쓴다
        Long group = freshGroup();
        AppUser saved = evaluationUserIn(group);
        CurrentUser evaluation = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Agent agent = agentOf(evaluation);
        Long previousQuestion = conversationOf(evaluation, agent);
        Task left = taskService.create(evaluation, input("지난 문항 작업", agent, "매일 알려 줘", ConversationMode.SINGLE), previousQuestion).task();
        Instant previousStart = NOW.minus(Duration.ofHours(2));
        Long previousId = runs.save(finishedHolder(group, NOW.minus(Duration.ofMinutes(90)),
            List.of(new ItemResult("b", "q", EvalItemStatus.FAILED, "TIMED_OUT", List.of(), 0, previousStart, previousQuestion, null, List.of(),
                false))))
            .id();

        OpenedEval opened = evalRuns.open(saved.id(), List.of("b"), "MEDIUM", 1, null);

        assertThat(opened.created()).isTrue();
        assertThat(runs.findById(opened.run().id()).orElseThrow().holdsSlot()).isTrue();
        QualityRun previous = runs.findById(previousId).orElseThrow();
        assertThat(previous.holdsSlot()).isFalse();
        assertThat(previous.evalResult().isolatedAt()).isEqualTo(NOW);
        assertThat(evalRuns.uncleaned()).as("격리한 줄은 다시 비울 대상에 남는다").containsExactly(previousId);

        Long nextQuestion = conversationOf(evaluation, agent);
        Task next = taskService.create(evaluation, input("새 문항 작업", agent, "매일 알려 줘", ConversationMode.SINGLE), nextQuestion).task();
        evalRuns.record(opened.run().id(), new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW, nextQuestion, null,
            List.of(), false));
        cleaner.recleanFinished();

        assertThat(tasks.findById(left.id()).orElseThrow().archived()).isTrue();
        assertThat(tasks.findById(next.id()).orElseThrow().archived()).as("새 줄 문항의 작업은 그 줄이 비운다").isFalse();
        assertThat(runs.findById(previousId).orElseThrow().evalResult().cleaned()).isTrue();
        QualityRun current = runs.findById(opened.run().id()).orElseThrow();
        assertThat(current.running()).isTrue();
        assertThat(current.holdsSlot()).isTrue();
    }


    @Test
    @DisplayName("옛 평가가 원본을 지우고도 정리를 못 끝내 격리된 뒤, 같은 문항의 새 파일을 남기고 옛 평가만 다시 비운다")
    void recleanKeepsWorkspaceFileFromNextRunOfSameQuestion(@TempDir Path root) throws IOException {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = EvaluationUserService.asCurrentUser(saved);
        Path space = Files.createDirectory(root.resolve("u" + evaluation.id()));
        // 옛 파일은 이미 지워져 도우미 호출 없이 끝난다. 새 파일을 지우려 들면 없는 도우미 때문에 비우기가 실패한다.
        OverridableLiveProperties.during(workspace, new WorkspaceProperties(root.toString(), root.resolve("unused.sock").toString()));
        EvalQuestion template = bundles.find("workspace").orElseThrow().questions().stream()
            .filter(question -> question.id().equals("import-workspace-file")).findFirst().orElseThrow();
        EvalQuestion previous = EvalBundles.fill(template, Map.of()).orElseThrow();
        String previousName = previous.turns().getFirst().actions().getFirst().name();
        Instant previousStart = NOW.minus(Duration.ofHours(2));
        QualityRun old = runs.save(finishedHolder(saved.groupId(), NOW.minus(Duration.ofMinutes(90)), List.of(
            new ItemResult("workspace", previous.id(), EvalItemStatus.FAILED, "TIMED_OUT", List.of(), 0, previousStart, null, null, List.of(), false)
                .withMade(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, previousName)))));

        OpenedEval opened = evalRuns.open(saved.id(), List.of("workspace"), "MEDIUM", 1, null);
        assertThat(runs.findById(old.id()).orElseThrow().evalResult().isolatedAt()).isEqualTo(NOW);
        EvalQuestion current = EvalBundles.fill(template, Map.of()).orElseThrow();
        String currentName = current.turns().getFirst().actions().getFirst().name();
        assertThat(currentName).endsWith(".md");
        assertThat(current.turns().getFirst().text()).contains(currentName);
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(thing -> evalRuns.recordMade(opened.run().id(), "workspace", current.id(), thing));
        evalRuns.record(opened.run().id(), new ItemResult("workspace", current.id(), EvalItemStatus.RUNNING, null, List.of(), 0, NOW,
            null, null, List.of(), false));
        assertThat(outsideActions.prepare(evaluation, current, trail)).isNull();
        Path newFile = Files.writeString(space.resolve(currentName), "새 평가가 만든 파일");

        cleaner.recleanFinished();

        assertThat(runs.findById(old.id()).orElseThrow().evalResult().cleaned()).isTrue();
        assertThat(newFile).hasContent("새 평가가 만든 파일");
        assertThat(evalRuns.madeOf(opened.run().id(), "workspace", current.id()))
            .containsExactly(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, currentName));
    }


    @Test
    @DisplayName("격리된 옛 평가를 다시 비워도 다음 평가의 같은 문항이 같은 제목으로 준비한 기억은 남는다")
    void recleanKeepsPreparedMemoryFromNextRunOfSameQuestion() {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = EvaluationUserService.asCurrentUser(saved);
        EvalQuestion question = new EvalQuestion("q", "tag", List.of(), null, false, null, null,
            new EvalSetup(null, null, null, List.of(new EvalMemorySetup("준비한 기억", "본문", "career", null, false))));
        List<MadeThing> made = new ArrayList<>();
        EvalActionTrail oldTrail = new EvalActionTrail();
        oldTrail.recordsTo(made::add);
        assertThat(outsideActions.prepare(evaluation, question, oldTrail)).isNull();
        // 기억은 지웠지만 비우기 끝남을 적지 못한 채 격리된 평가다
        memoryService.delete(evaluation, oldTrail.preparedMemories().getFirst());
        ItemResult oldItem = new ItemResult("b", "q", EvalItemStatus.FAILED, "TIMED_OUT", List.of(), 0, NOW.minus(Duration.ofHours(2)), null, null, List.of(),
            false);
        for (MadeThing thing : made) {
            oldItem = oldItem.withMade(thing);
        }
        Long oldId = runs.save(finishedHolder(saved.groupId(), NOW.minus(Duration.ofMinutes(90)), List.of(oldItem))).id();
        OpenedEval opened = evalRuns.open(saved.id(), List.of("b"), "MEDIUM", 1, null);
        evalRuns.record(opened.run().id(), new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW, null, null, List.of(), false));
        EvalActionTrail trail = new EvalActionTrail();
        trail.recordsTo(thing -> evalRuns.recordMade(opened.run().id(), "b", "q", thing));
        assertThat(outsideActions.prepare(evaluation, question, trail)).isNull();

        cleaner.recleanFinished();

        assertThat(runs.findById(oldId).orElseThrow().evalResult().cleaned()).isTrue();
        assertThat(memories.findById(trail.preparedMemories().getFirst())).isPresent();
    }


    @Test
    @DisplayName("하루 정리는 정리 기한이 지난 슬롯 줄을 격리해 슬롯을 놓는다")
    void sweepIsolatesExpiredHolder() {
        Long heldId = runs.save(finishedHolder(freshGroup(), NOW.minus(Duration.ofHours(1)), List.of())).id();
        // 하루 정리의 다시 비우기는 비울 것이 없는 이 줄을 바로 비우기 끝남으로 적으므로, 그 뒤에 부르는 격리만 부른다
        slot.isolateExpired();

        QualityRun held = runs.findById(heldId).orElseThrow();
        assertThat(held.holdsSlot()).isFalse();
        assertThat(held.evalResult().isolatedAt()).isEqualTo(NOW);
    }


    @Test
    @DisplayName("슬롯 값을 가진 줄은 둘이 될 수 없다")
    void slotIsUnique() {
        runs.save(finishedHolder(freshGroup(), NOW, List.of()));

        assertThatThrownBy(() -> runs.saveAndFlush(finishedHolder(freshGroup(), NOW, List.of())))
            .isInstanceOf(DataIntegrityViolationException.class);
    }


    @Test
    @DisplayName("줄을 끝낼 때 비우기 끝남을 같이 적어, 끝난 줄을 읽으면 비우기 끝남도 보인다")
    void finishMarksCleanedTogether() {
        QualityRun cleanedRun = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, null, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        QualityRun keptRun = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, null, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        Long cleanedId = runs.save(cleanedRun).id();
        Long keptId = runs.save(keptRun).id();

        evalRuns.finish(cleanedId, List.of(), false, true);
        evalRuns.finish(keptId, List.of(), false, false);

        QualityRun cleaned = runs.findById(cleanedId).orElseThrow();
        assertThat(cleaned.running()).isFalse();
        assertThat(cleaned.evalResult().cleaned()).isTrue();
        QualityRun kept = runs.findById(keptId).orElseThrow();
        assertThat(kept.running()).isFalse();
        assertThat(kept.evalResult().cleaned()).isFalse();
        assertThat(evalRuns.uncleaned()).contains(keptId).doesNotContain(cleanedId);
    }


    @Test
    @DisplayName("다시 비우기는 앞 대화도 비우고 지우며, 이미 지운 앞 대화가 있어도 비우기 끝남을 적는다")
    void recleanDropsSetupConversations() {
        AppUser saved = users.save(AppUser.of("evaluation-" + UUID.randomUUID() + "@quality.invalid", "평가 사용자", SETUP_GROUP, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), NOW));
        CurrentUser evaluation = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Agent agent = agentOf(evaluation);
        Long setup = conversationOf(evaluation, agent);
        Long gone = conversationOf(evaluation, agent);
        Long judged = conversationOf(evaluation, agent);
        Task setupTask = taskService.create(evaluation, input("앞 대화 작업", agent, "매일 알려 줘", ConversationMode.SINGLE), setup).task();
        transactions.executeWithoutResult(status -> conversations.deleteIfActive(gone, evaluation.id(), NOW));
        QualityRun run = QualityRun.startEval(SETUP_GROUP, QualityRunTrigger.ADMIN, null, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        run.recordEval(run.evalResult().withItem(new ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, NOW.minusSeconds(5),
            judged, null, List.of(), false, List.of(gone, setup))));
        Long runId = runs.save(run).id();

        evalRuns.interruptRunning();
        cleaner.recleanFinished();

        assertThat(runs.findById(runId).orElseThrow().evalResult().cleaned()).isTrue();
        assertThat(tasks.findById(setupTask.id()).orElseThrow().archived()).isTrue();
        assertThat(conversations.findById(setup).orElseThrow().deletedAt()).isNotNull();
        assertThat(conversations.findById(judged).orElseThrow().deletedAt()).isNull();
    }


    private AppUser evaluationUserIn(Long groupId) {
        AppUser saved = users.save(AppUser.of("evaluation-" + UUID.randomUUID() + "@quality.invalid", "평가 사용자", groupId, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), NOW));
        return saved;
    }


    /** 다른 테스트의 평가 사용자와 겹치지 않는 그룹이다. */
    private static Long freshGroup() {
        return 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
    }


    /** 끝났지만 비우기를 마치지 못해 실행 슬롯을 쥔 평가 줄이다. */
    private static QualityRun finishedHolder(Long groupId, Instant finishedAt, List<ItemResult> items) {
        QualityRun run = QualityRun.startEval(groupId, QualityRunTrigger.ADMIN, null, items.size(), EvalResult.started("MEDIUM", List.of("b")),
            finishedAt.minus(Duration.ofMinutes(10)));
        for (ItemResult item : items) {
            run.recordEval(run.evalResult().withItem(item));
        }
        run.occupySlot();
        run.finish(QualityRunStatus.FAILED, finishedAt);
        return run;
    }


    private CurrentUser user() {
        String email = "eval-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser owner) {
        String code = "eval-" + UUID.randomUUID().toString().substring(0, 8);
        return primaries.ensure(owner, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id())));
    }


    private Long conversationOf(CurrentUser owner, Agent agent) {
        return conversations.save(Conversation.startedBy(owner.id(), "평가", agent.id(), NOW)).id();
    }


    private AgentExecution execution(CurrentUser owner, Agent agent, Long conversationId, ExecutionStatus status) {
        return executions.saveAndFlush(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversationId)
            .profileName(agent.hermesProfile())
            .hermesSessionId("eval-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(status)
            .startedAt(NOW.minusSeconds(30))
            .build());
    }


    /** 사람이 결제하기를 기다리는 열린 넘기기 카드다. 열려 있는 동안 사람 차지를 만든다. */
    private ConnectorAction paymentCard(CurrentUser owner, AgentExecution origin) {
        var decision = new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.PURCHASE, ToolApproval.ALWAYS);
        ConnectorAction action = ConnectorAction.decided(owner.id(), "test-shop", origin.agentId(), origin, "mcp__test-shop__fill_checkout",
            "fill_checkout", decision, false, UUID.randomUUID().toString(), "a".repeat(64), NOW);
        action.awaitApproval(NOW.plusSeconds(60));
        action.beginExecution(NOW);
        action.awaitHuman(ActionWaiting.AGENT, Duration.ofMinutes(30), NOW);
        action.handOff(ActionHandoff.open(HandoffNeed.PAYMENT, "TAB1", NOW));
        return actions.saveAndFlush(action);
    }


    private static TaskInput input(String title, Agent agent, String instruction, ConversationMode mode) {
        return new TaskInput(title, instruction, new ScheduleInput(TriggerType.CRON, "0 9 * * *", null, "Asia/Seoul"),
            mode, MissedPolicy.SKIP, NotifyPolicy.NEVER, null);
    }


    @Test
    @DisplayName("재기동으로 끊긴 시나리오는 시작한 단계를 끊김, 안 한 단계를 미실행으로 두고 실패로 끝나며, 다시 비우기가 대화의 할 일을 지운 뒤 슬롯을 놓는다")
    void interruptedScenarioIsClosedThenRecleaned() {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Long conversation = conversationOf(evaluation, agentOf(evaluation));
        followUps.save(FollowUp.opened(evaluation.id(), conversation, "보험 서류", "insurance", null, false, NOW));
        Long runId = runs.save(runningScenario(saved.groupId(), conversation, NOW.plus(Duration.ofHours(1)))).id();

        evalRuns.interruptRunningScenarios();

        QualityRun interrupted = runs.findById(runId).orElseThrow();
        assertThat(interrupted.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(interrupted.scenarioResult().steps()).extracting(StepResult::status)
            .containsExactly(ScenarioStepStatus.INTERRUPTED, ScenarioStepStatus.NOT_RUN);
        assertThat(interrupted.holdsSlot()).as("비우기를 마칠 때까지 쥔다").isTrue();

        cleaner.recleanFinished();

        assertThat(followUps.findAll()).isEmpty();
        QualityRun recleaned = runs.findById(runId).orElseThrow();
        assertThat(recleaned.scenarioResult().cleaned()).isTrue();
        assertThat(recleaned.holdsSlot()).isFalse();
    }


    @Test
    @DisplayName("재기동 뒤 다시 비우기는 작업 단계가 기본 대화에 미리 적은 작업을 보관하고 그 발화의 미룬 알림만 지우며, 배포 뒤 확인의 작업과 다른 실행의 알림은 남긴다")
    void recleanForgetsTaskStepNoticesOnly() {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Agent agent = agentOf(evaluation);
        Long room = conversationOf(evaluation, agent);
        Long stepTask = transactions.execute(status -> {
            Task task = Task.create(evaluation.id(), agent.id(), "평가 실행 공간 확인", "셸 하나 쓰고 [SILENT]", ConversationMode.SINGLE, NotifyPolicy.NEVER);
            task.presetConversation(room);
            task.reschedule(TriggerType.CRON, "0 7 * * *", null, null);
            task.changeMissedPolicy(MissedPolicy.SKIP);
            return tasks.saveAndFlush(task).id();
        });
        jdbc.update("UPDATE task SET created_at = ? WHERE id = ?", Timestamp.from(NOW.minusSeconds(20)), stepTask);
        TaskRun fired = TaskRun.queued(stepTask, evaluation.id(), NOW.minusSeconds(20), NOW.minusSeconds(20));
        fired.start(NOW.minusSeconds(20));
        fired.succeedQuietly(9_100L, NOW.minusSeconds(10));
        taskRuns.save(fired);
        transactions.executeWithoutResult(status -> {
            notificationRows.saveAndFlush(Notification.of(evaluation.id(), NotificationKind.SHELL_USED, "셸 명령 1개를 실행했어요", "본문",
                NotificationTarget.execution(9_100L)).deferredUntil(NOW.plus(Duration.ofHours(10))));
            // 배포 뒤 확인이 같은 평가 사용자로 남긴 다른 실행의 알림이다
            notifications.notify(evaluation.id(), NotificationKind.SHELL_USED, "셸 명령 1개를 실행했어요", NoticeBody.label("본문"),
                NotificationTarget.execution(9_200L));
        });
        Long deployTask = taskService.create(evaluation, input("배포 뒤 확인", agent, "「확인」 이라고만 답해 주세요.", ConversationMode.NEW_PER_RUN))
            .task().id();
        Long runId = runs.save(runningScenario(saved.groupId(), room, NOW.plus(Duration.ofHours(1)))).id();
        evalRuns.interruptRunningScenarios();

        cleaner.recleanFinished();

        assertThat(notifications.ofExecution(evaluation.id(), 9_100L)).as("이 단계 발화의 미룬 알림").isEmpty();
        assertThat(notifications.ofExecution(evaluation.id(), 9_200L)).as("배포 뒤 확인의 알림").hasSize(1);
        assertThat(tasks.findById(stepTask).orElseThrow().archived()).isTrue();
        assertThat(tasks.findById(deployTask).orElseThrow().archived()).as("배포 뒤 확인의 작업").isFalse();
        assertThat(runs.findById(runId).orElseThrow().scenarioResult().cleaned()).isTrue();
        jdbc.update("DELETE FROM notification WHERE user_id = ?", evaluation.id());
    }


    @Test
    @DisplayName("다시 비우기는 작업 단계가 적은 대화 가운데 지난 부탁을 담은 대화만 지우고 기본 대화는 남긴다")
    void recleanDropsOnlySeededAsks() {
        AppUser saved = evaluationUserIn(freshGroup());
        CurrentUser evaluation = EvaluationUserService.asCurrentUser(saved);
        Agent agent = primaries.make(evaluation, agentOf(evaluation));
        Long room = rooms.findOrCreate(evaluation).id();
        Long seeded = conversationOf(evaluation, agent);
        QualityRun run = runningScenario(saved.groupId(), room, NOW.plus(Duration.ofHours(1)));
        run.recordScenario(run.scenarioResult()
            .withStep(new StepResult("ask", "task", ScenarioStepStatus.PASSED, null, List.of(), List.of(), NOW.minusSeconds(30), NOW, room, null))
            .withStep(new StepResult("accept", "task", ScenarioStepStatus.RUNNING, null, List.of(), List.of(), NOW, null, seeded, null)));
        Long runId = runs.save(run).id();
        evalRuns.interruptRunningScenarios();

        cleaner.recleanFinished();

        assertThat(deleted(seeded)).as("지난 부탁을 담은 대화").isTrue();
        assertThat(deleted(room)).as("기본 대화").isFalse();
        assertThat(runs.findById(runId).orElseThrow().scenarioResult().cleaned()).isTrue();
    }


    @Test
    @DisplayName("마감으로 끝낸 시나리오에 실행기가 늦게 단계와 끝을 적어도 끊김과 실패가 그대로이고 기록은 거절된다")
    void lateRunnerCannotOverwriteExpiredScenario() {
        AppUser saved = evaluationUserIn(freshGroup());
        Long runId = runs.save(runningScenario(saved.groupId(), 31L, NOW.minusSeconds(1))).id();

        boolean released = slot.underLock(() -> slot.isolateIfExpired(runs.findById(runId).orElseThrow()));
        boolean recorded = evalRuns.recordStep(runId, new StepResult("ask", "send", ScenarioStepStatus.PASSED, null, List.of(), List.of(), NOW, NOW, 31L,
            null));
        evalRuns.finishScenario(runId, false);

        assertThat(released).isTrue();
        assertThat(recorded).isFalse();
        QualityRun expired = runs.findById(runId).orElseThrow();
        assertThat(expired.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(expired.scenarioResult().steps()).extracting(StepResult::status)
            .containsExactly(ScenarioStepStatus.INTERRUPTED, ScenarioStepStatus.NOT_RUN);
        assertThat(expired.holdsSlot()).isFalse();
    }


    private boolean deleted(Long conversationId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE id = ? AND deleted_at IS NOT NULL", Long.class, conversationId) == 1;
    }


    /** 첫 단계를 그 대화에서 시작한 채 슬롯을 쥔 시나리오 줄이다. */
    private QualityRun runningScenario(Long groupId, Long conversationId, Instant deadline) {
        ScenarioDefinition definition = new ScenarioDefinition("card", "카드", 1, false, "chat", null, List.of(
            new ScenarioDefinition.Step("ask", "물어", null, null),
            new ScenarioDefinition.Step("accept", null, new ScenarioDefinition.Press("follow-up", "accept"), null)));
        QualityRun run = QualityRun.startScenario(groupId, QualityRunTrigger.ADMIN, null, ScenarioResult.started(definition), deadline, NOW.minusSeconds(60));
        run.recordScenario(run.scenarioResult().withStep(new StepResult("ask", "send", ScenarioStepStatus.RUNNING, null, List.of(), List.of(), NOW.minusSeconds(30),
            null, conversationId, null)));
        run.occupySlot();
        return run;
    }


    private void clean() {
        runs.deleteAll();
        captures.deleteAll();
        memories.deleteAll();
        followUps.deleteAll();
        taskRuns.deleteAll();
        tasks.deleteAll();
    }
}
