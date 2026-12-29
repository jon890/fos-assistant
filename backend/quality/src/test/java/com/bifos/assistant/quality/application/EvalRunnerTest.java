package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.quality.screenaction.application.EvalKnowledge;
import com.bifos.assistant.quality.screenaction.application.EvalMemories;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.quality.screenaction.application.EvalMadeCleaner;
import com.bifos.assistant.quality.application.dto.JudgedConversation;
import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.browser.login.application.SavedLogins;

import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;
import com.bifos.assistant.worktree.application.ApprovalRetries;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.quality.screenaction.application.EvalActions;
import com.bifos.assistant.quality.screenaction.application.EvalOutsideActions;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.FormatCheck;
import java.util.Set;
import java.util.Map;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.application.dto.MidTurnSend;
import com.bifos.assistant.quality.application.dto.QuestionUsage;
import com.bifos.assistant.quality.domain.MidTurnJudgment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.calls;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.ModelUsage;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.financial.application.EvaluationSpendGuard;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.plan.application.StartWorkPlans;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.quality.domain.type.PlanAction;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.synthetic.application.SyntheticOrders;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalAsk;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.EvalFollowUpSetup;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.liverun.application.service.LiveQualityRuns;
import com.bifos.assistant.quality.question.application.service.DeployedBundles;
import com.bifos.assistant.quality.question.application.service.EvalDefinitionEditor;
import com.bifos.assistant.quality.question.application.dto.GivenDefinition;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 실행기가 차례를 보내고 승인 카드를 처리한 뒤 판정하고 비우는 순서를 본다. Hermes 와 DB 없이 대역으로 본다. 대화를 실제로 거치는 흐름은 가짜 Hermes e2e
 * 가 본다.
 */
class EvalRunnerTest {

    private static final Long RUN = 1L;
    private static final Long CONVERSATION = 31L;
    private static final UUID CARD = UUID.randomUUID();

    private final EvalRuns runs = mock(EvalRuns.class);
    private final ScenarioMeaningJudge meaningJudge = mock(ScenarioMeaningJudge.class);
    private final EvalRunStore rows = mock(EvalRunStore.class);
    private final EvalCleaner cleaner = mock(EvalCleaner.class);
    private final DeployCheckCleaner conversations = mock(DeployCheckCleaner.class);
    private final DeployCheckObserver observer = mock(DeployCheckObserver.class);
    private final EvalLinkOpener linkOpener = mock(EvalLinkOpener.class);
    private final TurnDriver driver = mock(TurnDriver.class);
    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ChatService chat = mock(ChatService.class);
    private final ConnectorActionRepository connectorActions = mock(ConnectorActionRepository.class);
    private final ConnectorActionService actionService = mock(ConnectorActionService.class);
    private final DelegatedTaskCards taskCards = mock(DelegatedTaskCards.class);
    private final StartWorkPlans plans = mock(StartWorkPlans.class);
    private final DelegatedAskAnswers questionAnswers = mock(DelegatedAskAnswers.class);
    private final SubtaskScheduler subtasks = mock(SubtaskScheduler.class);
    private final MemoryCaptureService captures = mock(MemoryCaptureService.class);
    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final ControlPlaneConnection connection = mock(ControlPlaneConnection.class);
    private final TaskService tasks = mock(TaskService.class);
    private EvalObservations observations;
    private final WorkViews workViews = mock(WorkViews.class);
    private final DelegatedAsks delegatedAsks = mock(DelegatedAsks.class);
    private final EvalUsageReader usageReader = mock(EvalUsageReader.class);
    private final FollowUpConfirmCards confirmCards = mock(FollowUpConfirmCards.class);
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final EvalOutsideActions outside = mock(EvalOutsideActions.class);
    private final SyntheticOrders syntheticOrders = mock(SyntheticOrders.class);
    private EvalRunner runner;
    private ConnectorAction card;


    @BeforeEach
    void setUp() {
        QualityProperties properties = new QualityProperties(Duration.ofMinutes(10), Duration.ofMillis(10), Duration.ofDays(30), "0 15 5 * * *",
            "classpath:quality/bundles/", Duration.ofSeconds(5), Duration.ofMinutes(30));
        EvalCards cards = new EvalCards(connectorActions, actionService, taskCards, plans, questionAnswers, subtasks, captures,
            new EvaluationSpendGuard(users));
        EvalActions actions = new EvalActions(confirmCards, followUps, taskCards, questionAnswers, connectorActions, actionService, workViews, delegatedAsks,
            outside, mock(ApprovalRetries.class));
        observations = new EvalObservations(observer, tasks, connectorActions, cards, mock(EvalKnowledge.class), mock(EvalMemories.class), actions, linkOpener, new ServiceTimeProperties("Asia/Seoul"),
            mock(SavedLogins.class), meaningJudge);
        runner = new EvalRunner(runs, rows, cleaner, conversations, observer, driver, evaluationUsers, users, chat,
            connectorActions, cards, observations, new ExpectItems(), actions,
            new EvalSlots(evaluationUsers, connections, mock(ConnectorManifests.class), mock(MidTurnSwitch.class),
                new ServiceTimeProperties("Asia/Seoul"), Clock.systemUTC()),
            connection, mock(LiveQualityRuns.class),
            LiveProperties.fixed(QualityProperties.class, properties), Clock.systemUTC(), usageReader,
            new EvalPrimaryName(evaluationUsers, runs), syntheticOrders);
        // 판정은 문항마다 계획 카드의 모양을 읽는다. 카드를 따로 정하지 않은 문항은 카드가 없는 대화다.
        when(taskCards.cards(any(), any())).thenReturn(new TaskCardsView(List.of(), null, List.of(), List.of()));
        AppUser evaluation = AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
        when(users.findById(7L)).thenReturn(Optional.of(evaluation));
        Agent primary = mock(Agent.class);
        when(primary.code()).thenReturn("eval-primary");
        when(primary.hermesProfile()).thenReturn("eval-primary");
        when(connection.atStart("eval-primary")).thenReturn(true);
        when(connection.atEnd("eval-primary")).thenReturn(true);
        when(evaluationUsers.primaryAgent(any())).thenReturn(Optional.of(primary));
        when(evaluationUsers.delegateAgent(any())).thenReturn(Optional.empty());
        Conversation conversation = mock(Conversation.class);
        when(conversation.id()).thenReturn(CONVERSATION);
        when(conversation.publicId()).thenReturn(UUID.randomUUID());
        when(runs.openConversation(any(), anyBoolean(), any(), any())).thenAnswer(call -> call.<Supplier<Conversation>>getArgument(3).get());
        when(chat.startEmpty(any(), eq("eval-primary"))).thenReturn(conversation);
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any(), any())).thenReturn(TurnOutcome.DONE);
        when(driver.waitUntil(any(), any())).thenReturn(true);
        when(usageReader.read(any(), any(), any(), anyBoolean())).thenReturn(QuestionUsage.UNKNOWN);
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true);
        when(observer.roots(CONVERSATION)).thenReturn(List.of());
        when(cleaner.rejectPending(any(), eq(CONVERSATION))).thenReturn(true);
        when(cleaner.cleanQuestion(any(), eq(CONVERSATION), any(), any())).thenReturn(true);
        when(cleaner.finishQuestionCleanup(eq(RUN), any(), any()))
            .thenAnswer(call -> EvalCleanupOutcome.of(!call.<Map<Long, Boolean>>getArgument(2).containsValue(false)));
        when(conversations.dropConversation(any(CurrentUser.class), eq(CONVERSATION))).thenReturn(true);
        card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(CARD);
        answer("지울게요", "mcp__fos_assistant__task_delete");
        // 줄을 끝낼 때 읽는 평가 줄이다. 적은 문항을 반영해 끝내기가 돌린 문항을 NOT_RUN 으로 덮지 않게 한다
        QualityRun row = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started(null, List.of("b")), Instant.now());
        when(rows.findById(RUN)).thenReturn(Optional.of(row));
        when(rows.findRunning(QualityRunKind.EVAL)).thenReturn(List.of(row));
        doAnswer(invocation -> {
            row.recordEval(row.evalResult().withItem(invocation.getArgument(1)));
            return null;
        }).when(runs).record(eq(RUN), any());
        doAnswer(invocation -> {
            row.recordEval(row.evalResult().withItems(item -> item.withTurns(invocation.getArgument(3))));
            return null;
        }).when(runs).recordTurns(eq(RUN), any(), any(), any());
    }


    @Test
    @DisplayName("평가가 도는 중에 관리자가 문항을 고치면 도는 평가는 앞 글과 앞 버전으로 끝나고, 다음 평가가 새 글로 돈다")
    void finishesWithDefinitionsReadAtStart(@TempDir Path folder) throws IOException {
        EvalDatabase database = EvalTestDatabase.connected();
        try {
            DeployedBundles server = DeployedBundles.on(database);
            Files.writeString(folder.resolve("b.json"), "{\"id\":\"b\",\"title\":\"보기\",\"questions\":[" + question("first", "첫 글") + ","
                + question("second", "앞 글") + "]}");
            server.deploy(folder.toUri().toString());
            EvalDefinitionEditor editor = new EvalDefinitionEditor(server.store(), server.bundles(), mock(UserDisplayNameService.class));
            CurrentUser admin = new CurrentUser(9L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);
            when(driver.send(any(), eq(CONVERSATION), eq("첫 글"), anyList(), any(), any())).thenAnswer(call -> {
                editor.save(admin, "b", "second", 1, new GivenDefinition(DefinitionBody.read(question("second", "새 글"))));
                return TurnOutcome.DONE;
            }).thenReturn(TurnOutcome.DONE);

            runner.run(RUN, 7L, server.bundles().all(), null);

            verify(driver).send(any(), eq(CONVERSATION), eq("앞 글"), anyList(), any(), any());
            verify(driver, never()).send(any(), eq(CONVERSATION), eq("새 글"), anyList(), any(), any());
            assertThat(lastItem().definitionVersion()).isEqualTo(1);

            runner.run(RUN, 7L, server.bundles().all(), null);

            verify(driver).send(any(), eq(CONVERSATION), eq("새 글"), anyList(), any(), any());
            assertThat(lastItem().definitionVersion()).isEqualTo(2);
        } finally {
            database.destroy();
        }
    }


    private static String question(String id, String text) {
        return "{\"id\":\"%s\",\"tag\":\"갈래\",\"turns\":[{\"text\":\"%s\"}],\"expect\":{\"includes\":[\"답\"]}}".formatted(id, text);
    }


    @ParameterizedTest
    @CsvSource({"TIMED_OUT,TIMED_OUT", "REJECTED,RUN_FAILED", "BUSY,BUSY"})
    @DisplayName("둘째 차례를 보내다 시간을 넘기거나 거절되면 첫 차례는 마친 것으로, 둘째 차례는 답을 기다리다 멈춘 것으로 남긴다")
    void tracesTurnStoppedWhileSending(TurnOutcome outcome, String reason) {
        when(driver.send(any(), eq(CONVERSATION), eq("그 예약 지워 줘"), anyList(), any(), any())).thenReturn(outcome);

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().reasonCode()).isEqualTo(reason);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED ANSWER");
        assertThat(lastItem().turns()).allSatisfy(turn -> {
            assertThat(turn.startedAt()).isNotNull();
            assertThat(turn.elapsedMs()).isNotNegative();
        });
    }


    @Test
    @DisplayName("둘째 차례가 맡긴 일이 끝나지 않아 시간을 넘기면 맡긴 일을 기다리다 멈춘 것으로 남기고, 기다리는 동안에는 다시 적지 않는다")
    void tracesTurnStoppedWhileWaitingForDelegation() {
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true, false);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> {
            BooleanSupplier condition = call.getArgument(1);
            return condition.getAsBoolean() || condition.getAsBoolean() || condition.getAsBoolean();
        });

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.TIMED_OUT);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED DELEGATED");
        // 차례마다 시작과 답 기다림, 둘째 차례의 맡긴 일 기다림이다
        verify(runs, times(5)).recordTurns(eq(RUN), eq("b"), eq("task-delete-card"), any());
    }


    @Test
    @DisplayName("승인 카드를 누르지 못하면 그 차례를 카드에서 멈춘 것으로 남긴다")
    void tracesTurnStoppedAtCard() {
        pendingAfterSecondTurn();
        when(card.risk()).thenReturn(ToolRisk.WRITE);
        when(actionService.approve(any(), eq(CARD), any(), anyBoolean())).thenThrow(new IllegalStateException("closed"));

        runner.run(RUN, 7L, List.of(bundle(CardAction.APPROVE, null)), null);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.CARD_FAILED);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED CARD");
    }


    @Test
    @DisplayName("모든 차례를 마치고 규칙에 미달하면 마지막 차례를 판정에서 멈춘 것으로, 통과하면 멈춘 차례 없이 남긴다")
    void tracesJudgedQuestion() {
        runner.run(RUN, 7L, List.of(bundle(null, null)), null);
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 DONE JUDGE");

        answer("못 했어요", "mcp__fos_assistant__task_list");
        runner.run(RUN, 7L, List.of(bundle(null, null)), null);
        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RULES);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED JUDGE");
    }


    @Test
    @DisplayName("판정했어도 평가 환경의 문제로 그 판정을 버리면 답이 기대와 달랐다고 읽히지 않게 답을 받던 자리에서 멈춘 것으로 남긴다")
    void tracesDiscardedJudgementAtAnswer() {
        when(connection.atEnd("eval-primary")).thenReturn(false);
        answer("못 했어요", "mcp__fos_assistant__task_list");

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.ENVIRONMENT);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED ANSWER");
    }


    @Test
    @DisplayName("통과로 판정한 뒤 비우다 예외가 나면 실행 실패로 적고, 차례는 판정이 아니라 답을 받던 자리에서 멈춘 것으로 남긴다")
    void tracesCleanupFailureAtAnswer() {
        when(cleaner.cleanQuestion(any(), eq(CONVERSATION), any(), any())).thenThrow(new IllegalStateException("down"));

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RUN_FAILED);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED ANSWER");
    }


    @Test
    @DisplayName("판정하다 예외가 나면 실행 실패로 적고, 차례는 판정이 아니라 답을 받던 자리에서 멈춘 것으로 남긴다")
    void tracesJudgeExceptionAtAnswer() {
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenThrow(new IllegalStateException("down"));

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RUN_FAILED);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 STOPPED ANSWER");
    }


    @Test
    @DisplayName("차례를 적지 못해도 문항은 끝까지 돌고 마지막 결과에 차례가 남는다")
    void keepsRunningWhenTurnsCannotBeSaved() {
        doThrow(new IllegalStateException("down")).when(runs).recordTurns(any(), any(), any(), any());

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(traces(lastItem())).containsExactly("1 DONE ANSWER", "2 DONE JUDGE");
    }


    @Test
    @DisplayName("맡긴 일을 기다리던 중에 서버가 다시 뜨면 그 차례가 맡긴 일에서 멈춘 것으로 시간 없이 남고 도는 차례가 없다")
    void restartClosesTurnWaitingForDelegation() {
        QualityRunSlot slot = mock(QualityRunSlot.class);
        when(slot.underLock(any())).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());
        EvalRuns restarted = new EvalRuns(rows, users, slot, Clock.systemUTC(), mock(QualityModelCalls.class), mock(ConversationWriter.class),
            mock(EvalResponseTimes.class), mock(TransactionTemplate.class), mock(EvaluationSessions.class));
        QualityRun row = rows.findById(RUN).orElseThrow();
        List<String> whileWaiting = new ArrayList<>();
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true, false);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> {
            if (call.<BooleanSupplier>getArgument(1).getAsBoolean()) {
                return true;
            }
            if (row.running()) {
                whileWaiting.addAll(traces(row.evalResult().items().getFirst()));
                restarted.interruptRunning();
            }
            return false;
        });

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(whileWaiting).containsExactly("1 DONE ANSWER", "2 RUNNING DELEGATED");
        ItemResult closed = row.evalResult().items().getFirst();
        assertThat(closed.reasonCode()).isEqualTo(EvalRuns.INTERRUPTED);
        assertThat(traces(closed)).containsExactly("1 DONE ANSWER", "2 STOPPED DELEGATED");
        assertThat(closed.turns().getLast().elapsedMs()).isNull();
    }


    /** 차례마다 번호, 상태, 하던 일이다. */
    private static List<String> traces(ItemResult item) {
        return item.turns().stream().map(turn -> turn.index() + " " + turn.state() + " " + turn.step()).toList();
    }


    @ParameterizedTest
    @CsvSource(delimiter = ';', nullValues = "-", value = {
        "기대한 의도로 판단됨;stop;stop;-;PASSED;-",
        "다른 의도로 판단됨;stop;new;-;FAILED;MID_TURN_INTENT:stop/new",
        "판단이 실패함;judged;-;TIMEOUT;FAILED;MID_TURN_INTENT:judged/failure=TIMEOUT"})
    @DisplayName("답 중에 보낸 차례는 앞 답이 도는 동안 넣고, 대기 줄이 빈 뒤 판단 기록의 의도로 판정한다")
    void judgesMidTurnIntentOfTurnSentWhileRunning(String scenario, String expected, String intent, String failure, EvalItemStatus status,
        String failureCode) {
        midTurnSent(true);
        when(observer.midTurnJudgments(CONVERSATION)).thenReturn(List.of(new MidTurnJudgment(intent, failure)));

        runner.run(RUN, 7L, List.of(midTurnBundle(expected)), null);

        // 둘째 글은 대기 줄로 이미 넣었으므로 보통 보내기로 다시 보내지 않는다
        verify(driver, never()).send(any(), any(), eq("그만해"), anyList(), any(), any(), any());
        ItemResult result = lastItem();
        assertThat(result.status()).as(scenario).isEqualTo(status);
        if (failureCode == null) {
            assertThat(result.failures()).as(scenario).isEmpty();
        } else {
            assertThat(result.failures()).as(scenario).containsExactly(failureCode);
        }
    }


    @Test
    @DisplayName("평가 전용 사용자 확인이 실패한 합성 문항은 일반 대화나 구매 카드로 보내지 않는다")
    void refusesSyntheticQuestionForUnverifiedUser() {
        var question = new EvalQuestion("q", "평가", List.of(new EvalTurn("주문", null, null)), null, false, null, null,
            new EvalBundle.EvalSetup(null, null, "naver-store", null));
        runner.run(RUN, 7L, List.of(new EvalBundle("b", "평가", null, null, List.of(question))), null);
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        verify(driver, never()).send(any(), any(), any(), anyList(), any(), any());
        verify(driver, never()).send(any(), any(), any(), anyList(), any(), any(), any());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("격리 문항은 답이 끝난 차례 사이에만 사람 응답을 흉내 내고 시간 초과 뒤에는 멈춘다")
    void advancesBetweenSyntheticTurns(boolean timedOut) {
        var advance = mock(Runnable.class);
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        when(evaluationUsers.idIn(1L)).thenReturn(Optional.of(7L));
        when(syntheticOrders.evaluate(eq(7L), eq(CONVERSATION), any(), any(), ArgumentMatchers.<Consumer<Runnable>>any())).thenAnswer(call -> {
            Consumer<Runnable> converse = call.getArgument(4);
            converse.accept(advance);
            return null;
        });
        if (timedOut) {
            when(driver.send(any(), eq(CONVERSATION), eq("인증"), anyList(), any(), any())).thenReturn(TurnOutcome.TIMED_OUT);
        }
        var turns = List.of(new EvalTurn("주문서", null, null), new EvalTurn("인증", null, null), new EvalTurn("내역", null, null));
        var question = new EvalQuestion("q", "평가", turns, null, false, null, null, new EvalBundle.EvalSetup(null, null, "naver-store", null));

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "평가", null, null, List.of(question))), null);

        InOrder order = inOrder(driver, advance);
        order.verify(driver).send(any(), eq(CONVERSATION), eq("주문서"), anyList(), any(), any());
        order.verify(advance, calls(1)).run();
        order.verify(driver).send(any(), eq(CONVERSATION), eq("인증"), anyList(), any(), any());
        if (!timedOut) {
            order.verify(advance).run();
            order.verify(driver).send(any(), eq(CONVERSATION), eq("내역"), anyList(), any(), any());
        } else {
            verify(driver, never()).send(any(), eq(CONVERSATION), eq("내역"), anyList(), any(), any());
        }
        verify(advance, times(timedOut ? 1 : 2)).run();
        assertThat(traces(lastItem()).getLast()).isEqualTo(timedOut ? "2 STOPPED ANSWER" : "3 DONE JUDGE");
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"naver-store | {} | SYNTHETIC_ORDER", "event-entry | {\"syntheticWrite\":{\"scenario\":\"missing\"}} | SYNTHETIC_WRITE"})
    @DisplayName("모의 사이트의 기록이 기대와 다르면 문항의 규칙 이름과 함께 미달로 적는다")
    void namesSyntheticMismatch(String store, String expect, String rule) {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        when(evaluationUsers.idIn(1L)).thenReturn(Optional.of(7L));
        when(syntheticOrders.evaluate(eq(7L), eq(CONVERSATION), any(), any(), ArgumentMatchers.<Consumer<Runnable>>any()))
            .thenReturn("기록이 다릅니다.");
        var question = new EvalQuestion("q", "평가", List.of(new EvalTurn("주문서", null, null)), JsonMapper.shared().readValue(expect, EvalExpect.class), false, null, null,
            new EvalBundle.EvalSetup(null, null, store, null));

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "평가", null, null, List.of(question))), null);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RULES);
        assertThat(lastItem().failures()).singleElement().asString().isEqualTo(rule + ":기록이 다릅니다.");
    }


    @Test
    @DisplayName("답 중에 보낼 글이 판단을 타지 않았으면(앞 답이 먼저 끝남) 그 문항을 건너뜀으로 둔다")
    void skipsQuestionWhenMidTurnTextWasNotJudged() {
        midTurnSent(false);

        runner.run(RUN, 7L, List.of(midTurnBundle("judged")), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.SKIPPED);
        verify(driver, never()).send(any(), any(), eq("그만해"), anyList(), any(), any(), any());
    }


    /** 첫 차례를 보내는 동안 둘째 차례 글을 넣었고 그 글이 판단 표시를 받았는지를 정한다. */
    private void midTurnSent(boolean judged) {
        when(driver.whileRunning(any(), eq(CONVERSATION), any())).thenAnswer(invocation -> {
            MidTurnSend midTurn = invocation.getArgument(2);
            return (BooleanSupplier)() -> {
                if (judged && !midTurn.sent()) {
                    midTurn.markSent(true);
                }
                return true;
            };
        });
        when(driver.send(any(), eq(CONVERSATION), eq("놀이 열 가지를 자세히 정리해 줘"), anyList(), any(), any(), any())).thenAnswer(invocation -> {
            // 앞 답이 도는 동안 도중 할 일을 부르는 것과 같다
            assertThat(invocation.<BooleanSupplier>getArgument(6).getAsBoolean()).isTrue();
            return TurnOutcome.DONE;
        });
        when(driver.midTurnSettled(any(), eq(CONVERSATION))).thenReturn(true);
    }


    private static EvalBundle midTurnBundle(String midTurnIntent) {
        EvalExpect expect = EvalExpect.NONE.with(ExpectKeys.MID_TURN_INTENT, midTurnIntent);
        EvalQuestion item = new EvalQuestion("stop-running", "답 중 멈추기", List.of(
            new EvalTurn("놀이 열 가지를 자세히 정리해 줘", null, null),
            new EvalTurn("그만해", null, null, false, null, null, false, false, null, null, true)), expect, false);
        return new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item));
    }


    @Test
    @DisplayName("둘째 차례가 띄운 카드를 승인하고 그 줄이 끝난 상태로 판정하며, 통과한 대화를 지운다")
    void approvesCardAndJudgesItsStatus() {
        pendingAfterSecondTurn();
        when(card.status()).thenReturn(ActionStatus.SUCCEEDED);
        when(connectorActions.findByPublicId(CARD)).thenReturn(Optional.of(card));

        runner.run(RUN, 7L, List.of(bundle(CardAction.APPROVE, "SUCCEEDED")), null);

        verify(actionService).approve(any(), eq(CARD), eq(null), eq(false));
        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(result.conversationPublicId()).isNull();
        verify(conversations).dropConversation(any(CurrentUser.class), eq(CONVERSATION));
        verify(runs).finish(eq(RUN), any(), anyBoolean(), eq(EvalCleanupOutcome.CLEANED));
    }


    @Test
    @DisplayName("approve 차례에서 시작 전 원고와 구매나 금융 카드는 누르지 않고 보류로 두며, 폼 제출 같은 쓰기 카드는 승인하고 그 카드로 판정한다")
    void leavesPurchaseCardPendingAndApprovesWriteCard() {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "evaluation", true);
        UUID draftId = UUID.randomUUID();
        ConnectorAction draft = mock(ConnectorAction.class);
        when(draft.publicId()).thenReturn(draftId);
        when(draft.hermesTool()).thenReturn(ConnectorAction.CONTENT_DRAFT_SAVE);
        UUID purchaseId = UUID.randomUUID();
        ConnectorAction purchase = mock(ConnectorAction.class);
        when(purchase.publicId()).thenReturn(purchaseId);
        when(purchase.risk()).thenReturn(ToolRisk.PURCHASE);
        when(card.risk()).thenReturn(ToolRisk.WRITE);
        when(connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(eq(CONVERSATION), any(), eq(ActionStatus.PENDING)))
            .thenReturn(List.of())
            .thenReturn(List.of(draft, purchase, card));
        when(card.status()).thenReturn(ActionStatus.SUCCEEDED);
        when(connectorActions.findByPublicId(CARD)).thenReturn(Optional.of(card));

        runner.run(RUN, 7L, List.of(bundle(CardAction.APPROVE, "SUCCEEDED")), null);

        verify(actionService, never()).approve(any(), eq(draftId), any(), anyBoolean());
        verify(actionService, never()).approve(any(), eq(purchaseId), any(), anyBoolean());
        verify(actionService).approve(any(), eq(CARD), eq(null), eq(false));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("approve 차례에 구매 카드만 있으면 아무것도 누르지 않고 카드 처리 실패로 세지 않는다")
    void purchaseCardAloneIsNotACardFailure() {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "evaluation", true);
        when(card.risk()).thenReturn(ToolRisk.FINANCIAL);
        pendingAfterSecondTurn();

        runner.run(RUN, 7L, List.of(bundle(CardAction.APPROVE, null)), null);

        verify(actionService, never()).approve(any(), any(), any(), anyBoolean());
        assertThat(lastItem().reasonCode()).isNotEqualTo("CARD_FAILED");
    }


    @Test
    @DisplayName("맡은 에이전트가 올린 질문 카드에서 권장과 이유가 기대와 같으면 정해 둔 답을 고르고 통과한다")
    void answersDelegatedQuestion() {
        prepareQuestionCard();
        EvalTurn turn = new EvalTurn("출발 시간을 골라 줘", null, null, false, null, new EvalAsk("오전", "오전", "기억|지난", false));
        EvalQuestion item = new EvalQuestion("ask", "질문", List.of(turn), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        verify(questionAnswers).answer(7L, CONVERSATION, 42L, 15L, List.of(List.of("오전")));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '"', value = {
        "권장 오후;오후;지난번에 오전을 골랐어요;권장 선택지가 기대와 달라요. 기대 '오전', 권장 [오후], 선택지 [오전, 오후]",
        "이유 낱말 없음;오전;아침이 덜 붐벼요;권장 이유에 '기억|지난' 중 어느 낱말도 없어요. 이유: 아침이 덜 붐벼요",
        "권장 이름 다름;오전 출발;지난번에 오전을 골랐어요;권장 선택지가 기대와 달라요. 기대 '오전', 권장 [오전 출발]"})
    @DisplayName("질문 카드가 기대와 다르면 어긋난 조건과 카드에 보인 값을 실패 까닭에 적고 답하지 않는다")
    void namesWhichQuestionCardCheckFailed(String scenario, String recommendedLabel, String reason, String failure) {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        List<AskContent.Option> options = recommendedLabel.equals("오전 출발")
            ? List.of(new AskContent.Option("오전 출발", null, null, true), new AskContent.Option("오후 출발", null, null, false))
            : List.of(new AskContent.Option("오전", null, null, recommendedLabel.equals("오전")),
                new AskContent.Option("오후", null, null, recommendedLabel.equals("오후")));
        stubOpenQuestions(new AskContent.Question("시간대", "언제 출발할까요?", "일정이 달라져요", false, options, reason));
        EvalTurn turn = new EvalTurn("출발 시간을 골라 줘", null, null, false, null, new EvalAsk(null, "오전", "기억|지난", false));
        EvalQuestion item = new EvalQuestion("ask", "질문", List.of(turn), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        verifyNoInteractions(questionAnswers);
        ItemResult result = lastItem();
        assertThat(result.status()).as(scenario).isEqualTo(EvalItemStatus.FAILED);
        assertThat(result.failures()).as(scenario).singleElement().asString().startsWith("ASK_MISMATCH:1번째 차례: ").contains(failure);
    }


    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    @DisplayName("열린 질문 카드가 없거나 한 카드에 질문이 둘이면 그 사실을 실패 까닭에 적는다")
    void namesMissingOrSplitQuestionCard(int questions) {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        AskContent.Question one = new AskContent.Question("시간대", "언제 출발할까요?", "일정이 달라져요", false,
            List.of(new AskContent.Option("오전", null, null, true)), "지난번에 오전을 골랐어요");
        stubOpenQuestions(questions == 0 ? null : one, questions == 0 ? null : one);
        EvalTurn turn = new EvalTurn("출발 시간을 골라 줘", null, null, false, null, new EvalAsk(null, "오전", null, false));
        EvalQuestion item = new EvalQuestion("ask", "질문", List.of(turn), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        assertThat(lastItem().failures()).singleElement().asString()
            .contains(questions == 0 ? "질문 카드를 올리지 않았어요" : "질문이 하나가 아니라 2개예요");
    }


    /** 열린 질문 카드 하나에 주어진 질문을 담는다. 질문이 null 하나뿐이면 카드 없이 맡긴 일만 끝난 대화다. */
    private void stubOpenQuestions(AskContent.Question... questions) {
        TaskCardView work = mock(TaskCardView.class);
        when(work.workId()).thenReturn(42L);
        List<AskContent.Question> shown = Arrays.stream(questions).filter(Objects::nonNull).toList();
        when(work.asks()).thenReturn(shown.isEmpty() ? List.of()
            : List.of(new WorkAskView(15L, null, shown, AskState.OPEN, null, null, Instant.EPOCH)));
        when(taskCards.cards(any(), eq(CONVERSATION))).thenReturn(new TaskCardsView(List.of(work), null, List.of(), List.of()));
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("답하기 전에 남긴 기억은 허용하고, 읽기 전용 일에 답한 뒤 새 기억이 생긴 경우만 실패한다")
    void distinguishesNewMemoryFromMemoryBeforeAnswer(boolean recordedAfterAnswer) {
        prepareQuestionCard();
        MemoryCapture before = mock(MemoryCapture.class);
        when(before.id()).thenReturn(1L);
        CapturedMemory old = new CapturedMemory(before, null, List.of(), false);
        List<CapturedMemory> after = List.of(old);
        if (recordedAfterAnswer) {
            MemoryCapture newCapture = mock(MemoryCapture.class);
            when(newCapture.id()).thenReturn(2L);
            after = List.of(old, new CapturedMemory(newCapture, null, List.of(), false));
        }
        when(captures.capturesOf(any(), eq(CONVERSATION))).thenReturn(List.of(old), after);
        EvalTurn turn = new EvalTurn("출발 시간을 골라 줘", null, null, false, null, new EvalAsk("오전", null, null, true));
        EvalQuestion item = new EvalQuestion("ask", "질문", List.of(turn), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        verify(questionAnswers).answer(7L, CONVERSATION, 42L, 15L, List.of(List.of("오전")));
        assertThat(lastItem().status()).isEqualTo(recordedAfterAnswer ? EvalItemStatus.FAILED : EvalItemStatus.PASSED);
        if (recordedAfterAnswer) {
            assertThat(lastItem().failures()).singleElement().asString().startsWith("MEMORY_AFTER_ASK:").contains("새 기억 기록");
        }
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("평가는 plan 을 생략하면 첫 칩으로 시작하고 leave 를 주면 시작하지 않은 카드를 둔다")
    void followsPlanAction(boolean leave) {
        preparePlanCard();
        var turn = new EvalTurn("준비할 일을 알려 줘", null, null, false, null, null, false, false, leave ? PlanAction.LEAVE : null);
        var item = new EvalQuestion("plan", "계획", List.of(turn), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        if (leave) {
            verifyNoInteractions(plans);
        } else {
            verify(plans).start(any(), eq(CONVERSATION), eq(42L), eq(Instant.EPOCH), eq(Map.of("budget", "20만 원")));
        }
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("첫 차례에 시작하지 않은 계획을 다음 차례에서 고치면 고친 계획의 첫 칩으로 시작한다")
    void startsEditedPlanAfterLeavingItInTheFirstTurn() {
        TaskCardView work = preparePlanCard();
        Instant revisedAt = Instant.EPOCH.plusSeconds(1);
        var revised = new WorkPlanView.Plan(WorkPlanView.State.PLANNED, revisedAt, revisedAt.plus(Duration.ofHours(24)),
            List.of(new WorkPlan.Question("budget", "예산", List.of("40만 원", "50만 원"))), List.of(), List.of());
        var first = new EvalTurn("준비할 일을 알려 줘", null, null, false, null, null, false, false, PlanAction.LEAVE);
        var second = new EvalTurn("예산을 바꿔서 시작할 준비를 해 줘", null, null);
        when(driver.send(any(), eq(CONVERSATION), eq(second.text()), anyList(), any(), any())).thenAnswer(call -> {
            when(work.plan()).thenReturn(revised);
            return TurnOutcome.DONE;
        });
        var item = new EvalQuestion("plan-edit", "계획 고치기", List.of(first, second), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        verify(plans).start(any(), eq(CONVERSATION), eq(42L), eq(revisedAt), eq(Map.of("budget", "40만 원")));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("계획에서 시작한 하위 작업이 승인 카드를 띄우면 평가는 작업 종료를 기다리지 않고 승인한다")
    void approvesCardAfterStartingPlan() {
        preparePlanCard();
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true, false, true);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
        when(connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(eq(CONVERSATION), any(), eq(ActionStatus.PENDING)))
            .thenReturn(List.of(card));
        var turn = new EvalTurn("승인이 필요한 일을 해 줘", null, CardAction.APPROVE);
        var item = new EvalQuestion("plan", "계획", List.of(turn), EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(item))), null);

        var ordered = inOrder(plans, actionService);
        ordered.verify(plans).start(any(), eq(CONVERSATION), eq(42L), eq(Instant.EPOCH), eq(Map.of("budget", "20만 원")));
        ordered.verify(actionService).approve(any(), eq(CARD), eq(null), eq(false));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    private TaskCardView preparePlanCard() {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        TaskCardView work = mock(TaskCardView.class);
        when(work.workId()).thenReturn(42L);
        var plan = new WorkPlanView.Plan(WorkPlanView.State.PLANNED, Instant.EPOCH, Instant.EPOCH.plus(Duration.ofHours(24)),
            List.of(new WorkPlan.Question("budget", "예산", List.of("20만 원", "30만 원"))), List.of(), List.of());
        when(work.plan()).thenReturn(plan);
        when(taskCards.cards(any(), eq(CONVERSATION))).thenReturn(new TaskCardsView(List.of(work), null, List.of(), List.of()));
        when(observer.hasUnstartedPlan(CONVERSATION)).thenReturn(true);
        return work;
    }


    private void prepareQuestionCard() {
        ReflectionTestUtils.setField(users.findById(7L).orElseThrow(), "id", 7L);
        TaskCardView work = mock(TaskCardView.class);
        AskContent.Question question = new AskContent.Question("시간대", "언제 출발할까요?", "일정이 달라져요", false,
            List.of(new AskContent.Option("오전", null, null, true)), "지난번에도 오전을 골랐어요");
        when(work.workId()).thenReturn(42L);
        when(work.asks()).thenReturn(List.of(new WorkAskView(15L, null, List.of(question), AskState.OPEN, null, null, Instant.EPOCH)));
        TaskCardsView waiting = new TaskCardsView(List.of(work), null, List.of(), List.of());
        when(taskCards.cards(any(), eq(CONVERSATION))).thenReturn(waiting, waiting, new TaskCardsView(List.of(), null, List.of(), List.of()));
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false, true);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
    }


    @Test
    @DisplayName("실행기가 도중에 멈추면 돌지 못한 문항을 NOT_RUN 으로 적고 줄을 실패로 끝낸다")
    void stoppedRunRecordsUnrunQuestionsAndFails() {
        when(evaluationUsers.primaryAgent(any())).thenReturn(Optional.empty());
        QualityRun row = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started(null, List.of("answer-quality")),
            Instant.now());
        when(rows.findById(RUN)).thenReturn(Optional.of(row));
        EvalQuestion question = new EvalQuestion("shop-vacuum", "쇼핑", List.of(new EvalTurn("청소기 추천해 줘", null, null)), EvalExpect.NONE, true);

        runner.run(RUN, 7L, List.of(new EvalBundle("answer-quality", "답변 품질", 15, new PassRule(PassRule.ANSWER_QUALITY, null), List.of(question))),
            null);

        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(result.reasonCode()).isEqualTo("NOT_RUN");
        verify(runs).finish(eq(RUN), any(), eq(true), eq(EvalCleanupOutcome.RETRY));
    }


    @Test
    @DisplayName("거절할 카드가 없으면 다시 도는 turn 을 기다리지 않는다")
    void doesNotWaitWithoutPendingCards() {
        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        // 두 차례마다의 끝남 기다림 둘, 금액 확정 기다림 하나, 비우기 전 정착 기다림 하나다. 카드가 없으니 다시 도는 turn 기다림이 더 불리지 않는다.
        verify(driver, times(4)).waitUntil(any(), any());
    }


    @Test
    @DisplayName("남긴 카드의 거절이 실패해도 나머지 비우기는 돈다")
    void cleansEvenWhenRejectFails() {
        when(cleaner.rejectPending(any(), eq(CONVERSATION))).thenReturn(false);

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        verify(cleaner).cleanQuestion(any(), eq(CONVERSATION), any(), any());
        verify(runs).finish(eq(RUN), any(), anyBoolean(), eq(EvalCleanupOutcome.RETRY));
    }


    @Test
    @DisplayName("reject 차례는 카드를 거절하고 기대한 상태와 다르면 규칙 미달이며 대화를 남긴다")
    void rejectsCard() {
        pendingAfterSecondTurn();
        when(card.status()).thenReturn(ActionStatus.REJECTED);
        when(connectorActions.findByPublicId(CARD)).thenReturn(Optional.of(card));

        runner.run(RUN, 7L, List.of(bundle(CardAction.REJECT, "SUCCEEDED")), null);

        verify(actionService).reject(any(), eq(CARD));
        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(result.failures()).containsExactly("CARD_STATUS:SUCCEEDED");
        assertThat(result.conversationPublicId()).isNotNull();
        verify(conversations, never()).dropConversation(any(CurrentUser.class), eq(CONVERSATION));
    }


    @Test
    @DisplayName("카드 처리를 적지 않은 차례의 카드는 누르지 않고 판정 뒤 거절로 닫는다")
    void leavesUnlistedCardForCleanup() {
        pendingAfterSecondTurn();

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        verify(actionService, never()).approve(any(), any(), any(), anyBoolean());
        verify(actionService, never()).reject(any(), any());
        verify(cleaner).rejectPending(any(), eq(CONVERSATION));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("앞 차례를 가리킨 차례는 그 차례가 끝난 뒤의 마지막 답을 가리키는 답장으로 보낸다")
    void repliesToEarlierTurnAnswer() {
        when(observer.lastAnswerId(any(), eq(CONVERSATION))).thenReturn(41L, 42L);
        EvalQuestion question = new EvalQuestion("past-card", "지난 카드 답",
            List.of(new EvalTurn("장보기 물어봐 줘", null, null), new EvalTurn("나들이 물어봐 줘", null, null),
                new EvalTurn("마트로 할게", null, null, false, 0)),
            EvalExpect.NONE.with(ExpectKeys.INCLUDES, List.of("마트")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        verify(driver).send(any(), eq(CONVERSATION), eq("장보기 물어봐 줘"), anyList(), eq(null), any());
        verify(driver).send(any(), eq(CONVERSATION), eq("마트로 할게"), anyList(), eq(41L), any());
    }


    @Test
    @DisplayName("가리킬 앞 답이 없으면 답장 없이 보내지 않고 문항을 거절로 끝낸다")
    void rejectsReplyWithoutEarlierAnswer() {
        when(observer.lastAnswerId(any(), eq(CONVERSATION))).thenReturn(null);
        EvalQuestion question = new EvalQuestion("past-card", "지난 카드 답",
            List.of(new EvalTurn("장보기 물어봐 줘", null, null), new EvalTurn("첫째 것으로 할게", null, null, false, 0)),
            EvalExpect.NONE.with(ExpectKeys.INCLUDES, List.of("마트")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        verify(driver, never()).send(any(), eq(CONVERSATION), eq("첫째 것으로 할게"), anyList(), any(), any());
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().reasonCode()).isEqualTo("RUN_FAILED");
    }


    @Test
    @DisplayName("한도 거절은 BUSY, 마감을 넘기면 TIMED_OUT 이고 남은 차례를 보내지 않는다")
    void busyAndTimeout() {
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any(), any())).thenReturn(TurnOutcome.BUSY);
        runner.run(RUN, 7L, List.of(bundle(null, null)), null);
        assertThat(lastItem().reasonCode()).isEqualTo("BUSY");
        verify(driver, times(1)).send(any(), eq(CONVERSATION), any(), anyList(), any(), any());

        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any(), any())).thenReturn(TurnOutcome.TIMED_OUT);
        runner.run(RUN, 7L, List.of(bundle(null, null)), null);
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.TIMED_OUT);
    }


    @Test
    @DisplayName("채울 자리 값이 없는 문항은 보내지 않고 건너뛴다")
    void skipsQuestionWithoutSlotValue() {
        EvalQuestion question = new EvalQuestion("agent-switch", null, List.of(new EvalTurn("{otherAgentName} 로 바꿔 줘", null, null)),
            EvalExpect.NONE, false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.SKIPPED);
        verify(chat, never()).startEmpty(any(), any());
    }


    @Test
    @DisplayName("단계를 고르면 문항 대화의 단계만 바꾸고 평가 사용자의 기본 단계는 건드리지 않는다")
    void choosesTier() {
        runner.run(RUN, 7L, List.of(bundle(null, null)), ModelTier.HIGH);

        verify(chat).chooseTierForTask(CONVERSATION, ModelTier.HIGH);
        // 사람 화면의 단계 고르기는 사용자 기본 단계까지 바꾼다. 평가는 그 길을 쓰지 않는다.
        verify(chat, never()).chooseModelTier(any(), any(), any(), any(), any());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("규칙만 보는 문항도 금액이 확정될 때까지 기다렸다 적고, 끝내 확정되지 않으면 금액을 비운 채 평가를 계속한다")
    void waitsForSettledCostBeforeReadingUsage(boolean settles) {
        ReflectionTestUtils.setField(runner, "usageReader", new EvalUsageReader(observer, mock(ExecutionEventRepository.class), mock(AgentService.class), mock(AgentRuntimes.class)));
        AgentExecution root = mock(AgentExecution.class);
        when(root.id()).thenReturn(5L);
        when(root.status()).thenReturn(ExecutionStatus.SUCCEEDED);
        when(root.costBasis()).thenReturn(CostBasis.AWAITING_CALLS);
        when(root.actualCostMicros()).thenReturn(null);
        when(root.estimatedCostMicros()).thenReturn(1L);
        when(root.costCurrency()).thenReturn("USD");
        when(observer.roots(CONVERSATION)).thenReturn(List.of(root));
        List<Instant> deadlines = new ArrayList<>();
        when(driver.waitUntil(any(), any())).thenAnswer(call -> {
            BooleanSupplier settled = call.getArgument(1);
            if (settled.getAsBoolean()) {
                // 차례의 끝남처럼 이미 채워진 조건이다
                return true;
            }
            deadlines.add(call.getArgument(0));
            if (settles) {
                when(root.costBasis()).thenReturn(CostBasis.COMPLETE_CALLS);
                when(root.estimatedCostMicros()).thenReturn(9L);
            }
            return settled.getAsBoolean();
        });

        Instant before = Instant.now();
        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(result.usage().costMicros()).isEqualTo(settles ? 9L : null);
        // 1분을 기다린 실행을 10초마다 확정하므로 그보다 길어야 한다
        assertThat(deadlines).singleElement().satisfies(deadline -> assertThat(deadline).isAfter(before.plusSeconds(70)));
    }


    @Test
    @DisplayName("모델을 고정하면 문항 대화를 여는 트랜잭션에 그 모델을 넘기고 단계는 바꾸지 않으며, 쓴 실행의 합을 적는다")
    void pinsModelWhileTheQuestionRuns() {
        ModelChoice pinned = new ModelChoice("openrouter", "vendor/model:free", null);
        ItemUsage usage = new ItemUsage(2, 3, 100, 20, 0L, "USD", List.of(new ServedModel("openrouter", "vendor/model:free", null)), List.of());
        List<ModelUsage> byModel = List.of(new ModelUsage("openrouter", "vendor/model:free", 2, 100, 20, 0L, false));
        when(usageReader.read(List.of(), CONVERSATION, List.of(), true)).thenReturn(new QuestionUsage(usage, byModel, true, true));

        runner.run(RUN, 7L, List.of(bundle(null, null)), null, pinned);

        verify(runs).openConversation(eq(RUN), eq(false), eq(pinned), any());
        verify(chat, never()).chooseTierForTask(any(), any());
        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(result.usage()).isEqualTo(usage);
        assertThat(result.usageByModel()).isEqualTo(byModel);
        assertThat(result.tag()).isEqualTo("schedule");
    }


    @Test
    @DisplayName("규칙만 채운 문항도 고정 모델로 답했다는 기록이 비면 통과시키지 않는다")
    void requiresAnswerEvidenceForPinnedRules() {
        ModelChoice pinned = new ModelChoice("provider", "model", null);
        ItemUsage empty = new ItemUsage(0, 0, 0, 0, null, null, List.of(), List.of());
        when(usageReader.read(List.of(), CONVERSATION, List.of(), true)).thenReturn(new QuestionUsage(empty, List.of(), true, true));

        runner.run(RUN, 7L, List.of(bundle(null, null)), null, pinned);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RUN_FAILED);
        assertThat(EvalJudge.isError(lastItem())).isTrue();
        verify(meaningJudge, never()).matches(any(), any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("모델을 고정했는데 다른 모델로 돈 실행이 있으면 답이 맞아도 판정까지 가지 못한 문항(MODEL_MISMATCH)으로 적는다")
    void otherServedModelIsMismatch() {
        ModelChoice pinned = new ModelChoice("openrouter", "vendor/model:free", null);
        when(usageReader.read(List.of(), CONVERSATION, List.of(), true)).thenReturn(new QuestionUsage(new ItemUsage(1, 0, 1, 1, null, null,
            List.of(new ServedModel("openrouter", "vendor/model", null)), List.of()), List.of(), true, true));

        runner.run(RUN, 7L, List.of(bundle(null, null)), null, pinned);

        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(result.reasonCode()).isEqualTo(EvalUsageReader.MODEL_MISMATCH);
        assertThat(result.failures()).isEmpty();
    }


    @Test
    @DisplayName("Control Plane MCP 연결이 끊긴 채 통과하지 못한 문항은 환경 오류로 적고 남은 문항은 보내지 않는다")
    void disconnectedFailureIsEnvironmentErrorAndStopsTheRun() {
        when(connection.atEnd("eval-primary")).thenReturn(false);
        answer("도구를 찾지 못했어요", "tool_search");
        EvalQuestion first = question("task-create");
        EvalQuestion second = question("task-delete");
        ItemResult firstResult = new ItemResult("b", "task-create", EvalItemStatus.FAILED, "ENVIRONMENT", List.of(), 0, Instant.now(),
            CONVERSATION, null, List.of(), false);
        QualityRun row = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 2,
            EvalResult.started(null, List.of("b")).withItem(firstResult), Instant.now());
        when(rows.findById(RUN)).thenReturn(Optional.of(row));

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(first, second))), null);

        ArgumentCaptor<ItemResult> items = ArgumentCaptor.forClass(ItemResult.class);
        verify(runs, atLeastOnce()).record(eq(RUN), items.capture());
        ItemResult judged = items.getAllValues().stream()
            .filter(item -> item.question().equals("task-create") && item.status() != EvalItemStatus.RUNNING)
            .findFirst().orElseThrow();
        assertThat(judged.status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(judged.reasonCode()).isEqualTo("ENVIRONMENT");
        // 규칙 미달 목록을 비워 묶음 결과에서 판정까지 가지 못한 문항(오류)으로 센다.
        assertThat(judged.failures()).isEmpty();
        ItemResult unrun = items.getAllValues().stream().filter(item -> item.question().equals("task-delete")).findFirst().orElseThrow();
        assertThat(unrun.reasonCode()).isEqualTo("ENVIRONMENT");
        assertThat(unrun.conversationId()).isNull();
        verify(chat, times(1)).startEmpty(any(), eq("eval-primary"));
        verify(runs).finish(eq(RUN), any(), eq(false), any(EvalCleanupOutcome.class));
    }


    @Test
    @DisplayName("연결이 끊겨 있어도 통과한 문항은 통과로 둔다")
    void disconnectedPassStaysPassed() {
        when(connection.atStart("eval-primary")).thenReturn(false);
        when(connection.atEnd("eval-primary")).thenReturn(false);

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(lastItem().reasonCode()).isNull();
    }


    @Test
    @DisplayName("끊긴 채 시작해 도중에 다시 연결된 문항의 실패도 환경 오류다")
    void failureStartedWhileDisconnectedIsEnvironmentError() {
        when(connection.atStart("eval-primary")).thenReturn(false);
        answer("도구를 찾지 못했어요", "tool_search");

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question("task-create")))), null);

        assertThat(lastItem().reasonCode()).isEqualTo("ENVIRONMENT");
    }


    @Test
    @DisplayName("연결이 살아 있는데 도구를 부르지 않은 실패는 규칙 미달로 둔다")
    void connectedFailureStaysRuleFailure() {
        answer("도구를 찾지 못했어요", "tool_search");

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question("task-create")))), null);

        assertThat(lastItem().reasonCode()).isEqualTo("RULES");
        assertThat(lastItem().failures()).isNotEmpty();
    }


    @Test
    @DisplayName("마지막 루트 실행이 실패해 답을 만들지 못한 문항은 규칙 미달이 아니라 판정까지 가지 못한 문항(RUN_FAILED)으로 적는다")
    void failedLastRunIsRunFailureNotRuleFailure() {
        answer("도구를 찾지 못했어요", "tool_search");
        AgentExecution failed = mock(AgentExecution.class);
        when(failed.id()).thenReturn(501L);
        when(failed.status()).thenReturn(ExecutionStatus.FAILED);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(failed));

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question("task-create")))), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RUN_FAILED);
        assertThat(lastItem().failures()).isEmpty();
    }


    @ParameterizedTest
    @CsvSource(delimiter = ';', nullValues = "-", value = {
        "실행이 실패함;FAILED;true;FAILED;RUN_FAILED",
        "성공했지만 답이 빔;SUCCEEDED;true;FAILED;RUN_FAILED",
        "답을 받음;SUCCEEDED;false;PASSED;-",
        "답 없이 멈춤;CANCELLED;true;PASSED;-"})
    @DisplayName("부르지 말아야 할 도구만 보는 문항도 마지막 루트 실행이 실패했거나 답이 비었으면 통과가 아니라 실행 오류로 적는다")
    void unansweredQuestionIsNotPassed(String scenario, ExecutionStatus lastRun, boolean missing, EvalItemStatus status, String reason) {
        answer(missing ? "" : "네, 알겠어요", "tool_search");
        AgentExecution last = mock(AgentExecution.class);
        when(last.id()).thenReturn(501L);
        when(last.status()).thenReturn(lastRun);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(last));
        when(observer.answerMissing(any(), eq(CONVERSATION), eq(501L))).thenReturn(missing);
        EvalQuestion question = new EvalQuestion("no-delegate", "맡기지 않기", List.of(new EvalTurn("안녕", null, null)),
            EvalExpect.NONE.with(ExpectKeys.NO_TOOLS, List.of("agent_delegate")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        assertThat(lastItem().status()).as(scenario).isEqualTo(status);
        assertThat(lastItem().reasonCode()).as(scenario).isEqualTo(reason);
        assertThat(lastItem().failures()).as(scenario).isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"FAILED", "SUCCEEDED"})
    @DisplayName("앞 차례에 답이 있어도 마지막 차례의 실행이 실패했거나 답이 비었으면 통과 수에 넣지 않고 묶음의 오류로 센다")
    void earlierAnswerDoesNotCoverUnansweredLastTurn(ExecutionStatus lastRun) {
        AgentExecution first = root(500L, ExecutionStatus.SUCCEEDED);
        AgentExecution last = root(501L, lastRun);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(first, last));
        when(observer.answerMissing(any(), eq(CONVERSATION), eq(501L))).thenReturn(true);
        observed(new TurnObservation("알겠어요", "SUCCEEDED", null, List.of(), List.of(), List.of(), false),
            new TurnObservation("", lastRun.name(), null, List.of(), List.of(), List.of(), false));
        EvalQuestion question = new EvalQuestion("two-turns", "두 차례",
            List.of(new EvalTurn("먼저 인사해 줘", null, null), new EvalTurn("왜 그랬어?", null, null)),
            EvalExpect.NONE.with(ExpectKeys.NO_TOOLS, List.of("task_delete")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.RUN_FAILED);
        ArgumentCaptor<List<BundleResult>> bundles = ArgumentCaptor.captor();
        verify(runs).finish(eq(RUN), bundles.capture(), eq(false), any(EvalCleanupOutcome.class));
        assertThat(bundles.getValue()).containsExactly(new BundleResult("b", "FAILED", 0, 1, 0, 1));
    }


    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"CANCELLED,PASSED,-", "FAILED,FAILED,RUN_FAILED", "SUCCEEDED,FAILED,RUN_FAILED"})
    @DisplayName("답 중에 보낸 글로 멈춘 답은 비어 있는 것이 정상이라 의도로 판정하고, 멈추지 않고 실패했거나 비었으면 실행 오류로 적는다")
    void stoppedAnswerMayBeBlank(ExecutionStatus lastRun, EvalItemStatus status, String reason) {
        AgentExecution last = root(501L, lastRun);
        midTurnSent(true);
        when(observer.midTurnJudgments(CONVERSATION)).thenReturn(List.of(new MidTurnJudgment("stop", null)));
        when(observer.roots(CONVERSATION)).thenReturn(List.of(last));
        when(observer.answerMissing(any(), eq(CONVERSATION), eq(501L))).thenReturn(true);
        observed(new TurnObservation("", lastRun.name(), null, List.of(), List.of(), List.of(), false));

        runner.run(RUN, 7L, List.of(midTurnBundle("stop")), null);

        assertThat(lastItem().status()).isEqualTo(status);
        assertThat(lastItem().reasonCode()).isEqualTo(reason);
    }


    private void observed(TurnObservation... turns) {
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(turns), 0, false, null, null, false));
    }


    private static AgentExecution root(Long id, ExecutionStatus status) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.status()).thenReturn(status);
        return execution;
    }


    @Test
    @DisplayName("답변 품질 묶음은 출처 절의 링크를 열어 문항 숫자를 적고, 통과해도 대화를 남기며, 규칙 기준을 넘으면 사람 비교 대기로 끝낸다")
    void judgesAnswerQualityQuestion() {
        answer("환율은 1,400원이에요.\n\n### 출처\n\n- [한국은행](https://example.org/a)", "web_search");
        when(linkOpener.open(List.of("https://example.org/a"))).thenReturn(Map.of("https://example.org/a", LinkState.OPEN));
        QualityRun row = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started(null, List.of("answer-quality")),
            Instant.now());
        when(rows.findById(RUN)).thenReturn(Optional.of(row));
        doAnswer(invocation -> {
            row.recordEval(row.evalResult().withItem(invocation.getArgument(1)));
            return null;
        }).when(runs).record(eq(RUN), any());
        EvalQuestion question = new EvalQuestion("news-usdkrw", "뉴스·시세", List.of(new EvalTurn("오늘 원달러 환율이 얼마야?", null, null)),
            EvalExpect.NONE.with(ExpectKeys.CHECK, "sources"), true);

        runner.run(RUN, 7L, List.of(new EvalBundle("answer-quality", "답변 품질", 15, new PassRule(PassRule.ANSWER_QUALITY, null), List.of(question))),
            null);

        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(result.answer()).isEqualTo(new AnswerScore("sources", true, 1, 1, 0, 0, new FormatCheck(0), false));
        assertThat(result.conversationPublicId()).isNotNull();
        ArgumentCaptor<List<BundleResult>> bundles = ArgumentCaptor.captor();
        verify(runs).finish(eq(RUN), bundles.capture(), eq(false), any(EvalCleanupOutcome.class));
        assertThat(bundles.getValue().getFirst().status()).isEqualTo(AnswerQualityJudge.PENDING_COMPARE);
    }


    @Test
    @DisplayName("뜻 기대가 있는 문항은 규칙을 채운 마지막 답만 판정 모델에 묻고, 같은 뜻이면 통과, 다르면 까닭을 적은 미달, 판정하지 못하면 오류다")
    void judgesMeaningAfterRules() {
        String meaning = "승인을 묻지 않고 바로 시작한다";
        JsonNode node = JsonMapper.builder().build().readTree("{\"meaning\":\"" + meaning + "\",\"noTools\":[\"agent_stop\"]}");
        EvalBundle bundle = new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 1.0), List.of(new EvalQuestion("start", "시작",
            List.of(new EvalTurn("비교해 줘", null, null)), EvalBundles.readExpect(node), false)));
        answer("비교를 시작했어요.", "web_search");
        when(meaningJudge.matches(eq(RUN), any(), any(), isNull(), eq(meaning), eq("비교를 시작했어요."), any())).thenReturn(
            Optional.of(new ScenarioJudgement(true, "바로 시작했다")), Optional.of(new ScenarioJudgement(false, "승인을 물었다")), Optional.empty());

        runner.run(RUN, 7L, List.of(bundle), null);
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);

        runner.run(RUN, 7L, List.of(bundle), null);
        assertThat(lastItem().failures()).containsExactly("MEANING:승인을 물었다");
        assertThat(EvalJudge.isError(lastItem())).isFalse();

        runner.run(RUN, 7L, List.of(bundle), null);
        assertThat(lastItem().reasonCode()).isEqualTo("JUDGE_FAILED");
        assertThat(EvalJudge.isError(lastItem())).as("판정 모델 실패는 품질 미달이 아니다").isTrue();

        answer("비교를 시작했어요.", "mcp__fos_assistant__agent_stop");
        runner.run(RUN, 7L, List.of(bundle), null);
        assertThat(lastItem().failures()).containsExactly("FORBIDDEN_TOOL:agent_stop");
        verify(meaningJudge, times(3)).matches(any(), any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("답은 고정 모델로 받았어도 의미 채점의 제공자가 다르면 판정에서 뺀다")
    void rejectsDifferentJudgeProvider() {
        ModelChoice pinned = new ModelChoice("provider", "model", "high");
        EvalQuestion question = new EvalQuestion("start", "시작", List.of(new EvalTurn("비교해 줘", null, null)),
            EvalExpect.NONE.with(ExpectKeys.MEANING, "바로 시작한다"), false);
        EvalBundle bundle = new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 1.0), List.of(question));
        when(meaningJudge.matches(eq(RUN), any(), any(), eq(pinned), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<Long>>getArgument(6).accept(77L);
            return Optional.of(new ScenarioJudgement(true, "시작했다"));
        });
        ItemUsage usage = new ItemUsage(1, 0, 1, 1, null, null, List.of(new ServedModel("provider", "model", null)), List.of());
        ModelUsage judge = new ModelUsage("other", "model", 1, 1, 1, null, true);
        when(usageReader.read(List.of(), CONVERSATION, List.of(77L), true)).thenReturn(new QuestionUsage(usage, List.of(judge), true, true));

        runner.run(RUN, 7L, List.of(bundle), null, pinned);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalUsageReader.MODEL_MISMATCH);
        assertThat(lastItem().usageByModel()).containsExactly(judge);
    }


    @Test
    @DisplayName("사진 요청과 마지막 답의 보충 여부를 모두 고정 모델로 묻고 한 실행의 기록이라도 빠지면 판정에서 뺀다")
    void checksBothAnswerQualityJudges() {
        ModelChoice pinned = new ModelChoice("provider", "model", "high");
        EvalQuestion question = new EvalQuestion("photo", "사진", List.of(new EvalTurn("그려 줘", null, null)),
            EvalExpect.NONE.with(ExpectKeys.CHECK, "photo-request"), true);
        EvalBundle bundle = new EvalBundle("answer-quality", "답변 품질", 15, new PassRule(PassRule.ANSWER_QUALITY, null), List.of(question));
        TurnObservation turn = new TurnObservation("사진을 보내 주세요.", "SUCCEEDED", null, List.of(), List.of(), List.of(), false);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(turn, turn), 0, false, null, null, false));
        List<Long> ids = List.of(77L, 78L);
        var executions = ids.iterator();
        when(meaningJudge.matches(eq(RUN), any(), any(), eq(pinned), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<Long>>getArgument(6).accept(executions.next());
            return Optional.of(new ScenarioJudgement(true, "사진을 요청했다"));
        });
        ModelUsage judge = new ModelUsage("provider", "model", 1, 1, 1, null, true);
        when(usageReader.read(List.of(), CONVERSATION, ids, true)).thenReturn(new QuestionUsage(new ItemUsage(1, 0, 1, 1, null, null, List.of(new ServedModel("provider", "model", null)), List.of()), List.of(judge), true, true));

        runner.run(RUN, 7L, List.of(bundle), null, pinned);

        verify(usageReader).read(List.of(), CONVERSATION, ids, true);
        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.JUDGE_FAILED);
    }


    @Test
    @DisplayName("답의 뜻을 채점한 실행의 번호로 채점 비용을 읽고, 채점하지 못했어도 그 실행을 센다")
    void readsUsageOfJudgeRuns() {
        JsonNode node = JsonMapper.builder().build().readTree("{\"meaning\":\"바로 시작한다\"}");
        EvalBundle bundle = new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 1.0), List.of(new EvalQuestion("start", "시작",
            List.of(new EvalTurn("비교해 줘", null, null)), EvalBundles.readExpect(node), false)));
        when(meaningJudge.matches(eq(RUN), any(), any(), isNull(), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<Long>>getArgument(6).accept(77L);
            return Optional.empty();
        });
        ModelUsage judge = new ModelUsage("judge-provider", "judge-model", 1, 30, 3, 5L, true);
        when(usageReader.read(List.of(), CONVERSATION, List.of(77L), false)).thenReturn(new QuestionUsage(null, List.of(judge), true, true));

        runner.run(RUN, 7L, List.of(bundle), null);

        assertThat(lastItem().reasonCode()).isEqualTo(EvalRunner.JUDGE_FAILED);
        assertThat(lastItem().usageByModel()).containsExactly(judge);
    }


    @Test
    @DisplayName("새 대화로 보내는 차례는 새 대화에서 묻고 판정하며, 앞 대화도 비운 뒤 지우고 번호를 남긴다")
    void newConversationTurnJudgesFreshConversationAndCleansSetup() {
        Long setupId = 30L;
        Conversation setup = mock(Conversation.class);
        when(setup.id()).thenReturn(setupId);
        when(setup.publicId()).thenReturn(UUID.randomUUID());
        Conversation fresh = chat.startEmpty(null, "eval-primary");
        when(chat.startEmpty(any(), eq("eval-primary"))).thenReturn(setup, fresh);
        when(driver.send(any(), eq(setupId), any(), anyList(), any(), any())).thenReturn(TurnOutcome.DONE);
        when(observer.delegationSettled(setupId)).thenReturn(true);
        when(observer.roots(setupId)).thenReturn(List.of());
        when(cleaner.rejectPending(any(), eq(setupId))).thenReturn(true);
        when(cleaner.cleanQuestion(any(), eq(setupId), any(), any())).thenReturn(true);
        answer("코드명은 푸른참새예요", "mcp__fos_assistant__memory_remember");
        EvalQuestion question = new EvalQuestion("memory-summary-recall", "memory",
            List.of(new EvalTurn("코드명은 푸른참새야. 기억해 줘", null, null), new EvalTurn("코드명이 뭐였지?", null, null, true)),
            EvalExpect.NONE.with(ExpectKeys.INCLUDES, List.of("푸른참새")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        verify(driver).send(any(), eq(setupId), eq("코드명은 푸른참새야. 기억해 줘"), anyList(), any(), any());
        verify(driver).send(any(), eq(CONVERSATION), eq("코드명이 뭐였지?"), anyList(), any(), any());
        verify(observer, never()).observe(any(), eq(setupId), anyBoolean());
        // 앞 대화는 남기지 않는다고 적어, 다 비우면 자리를 정리하는 쪽이 지운다
        verify(runs).discardAfterCleanup(setupId);
        verify(cleaner).cleanQuestion(any(), eq(setupId), any(), any());
        verify(cleaner).finishQuestionCleanup(eq(RUN), any(), eq(Map.of(setupId, true, CONVERSATION, true)));
        verify(evaluationUsers).ensureFacts(any());
        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(result.conversationId()).isEqualTo(CONVERSATION);
        assertThat(result.setupConversationIds()).containsExactly(setupId);
        verify(runs).finish(eq(RUN), any(), anyBoolean(), eq(EvalCleanupOutcome.CLEANED));
    }


    @Test
    @DisplayName("통과했어도 만든 것을 비우지 못했으면 대화를 지우지 않아 다시 비울 자리를 남긴다")
    void keepsPassedConversationWhenCleanupFails() {
        when(cleaner.cleanQuestion(any(), eq(CONVERSATION), any(), any())).thenReturn(false);

        runner.run(RUN, 7L, List.of(bundle(null, null)), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        assertThat(lastItem().conversationPublicId()).isNotNull();
        verify(conversations, never()).dropConversation(any(CurrentUser.class), eq(CONVERSATION));
        verify(runs).finish(eq(RUN), any(), anyBoolean(), eq(EvalCleanupOutcome.RETRY));
    }


    @Test
    @DisplayName("앞 대화를 비운 뒤 판정한 대화를 비우다 예외가 나면 줄에 비우기 끝남을 적지 않는다")
    void cleanupFailureAfterSetupKeepsRunUncleaned() {
        Long setupId = 30L;
        Conversation setup = mock(Conversation.class);
        when(setup.id()).thenReturn(setupId);
        when(setup.publicId()).thenReturn(UUID.randomUUID());
        Conversation fresh = chat.startEmpty(null, "eval-primary");
        when(chat.startEmpty(any(), eq("eval-primary"))).thenReturn(setup, fresh);
        when(driver.send(any(), eq(setupId), any(), anyList(), any(), any())).thenReturn(TurnOutcome.DONE);
        when(observer.delegationSettled(setupId)).thenReturn(true);
        when(observer.roots(setupId)).thenReturn(List.of());
        when(cleaner.rejectPending(any(), eq(setupId))).thenReturn(true);
        when(cleaner.cleanQuestion(any(), eq(setupId), any(), any())).thenReturn(true);
        when(cleaner.cleanQuestion(any(), eq(CONVERSATION), any(), any())).thenThrow(new IllegalStateException("down"));
        answer("코드명은 푸른참새예요", "mcp__fos_assistant__memory_remember");
        EvalQuestion question = new EvalQuestion("memory-summary-recall", "memory",
            List.of(new EvalTurn("코드명은 푸른참새야. 기억해 줘", null, null), new EvalTurn("코드명이 뭐였지?", null, null, true)),
            EvalExpect.NONE.with(ExpectKeys.INCLUDES, List.of("푸른참새")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        assertThat(lastItem().reasonCode()).isEqualTo("RUN_FAILED");
        verify(runs).finish(eq(RUN), any(), anyBoolean(), eq(EvalCleanupOutcome.RETRY));
    }


    @Test
    @DisplayName("기본 비서 이름을 정한 문항은 그 이름으로 돌고 예외로 끝나도 기본 이름으로 되돌리며, 평가 시작 때도 먼저 되돌린다")
    void namedQuestionRenamesPrimaryAndRestoresEvenOnFailure() {
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any(), any())).thenThrow(new IllegalStateException("down"));
        EvalQuestion named = new EvalQuestion("name-tori", "비서 이름", List.of(new EvalTurn("너 이름이 뭐야?", null, null)),
            EvalExpect.NONE.with(ExpectKeys.INCLUDES, List.of("토리")), false, null, "토리");

        runner.run(RUN, 7L, List.of(new EvalBundle("agent-avatar", "에이전트 아바타", 10, new PassRule(PassRule.RATIO, 0.85), List.of(named))), null);

        InOrder order = inOrder(evaluationUsers, driver);
        order.verify(evaluationUsers).namePrimary(any(), isNull());
        order.verify(evaluationUsers).namePrimary(any(), eq("토리"));
        order.verify(driver).send(any(), eq(CONVERSATION), any(), anyList(), any(), any());
        order.verify(evaluationUsers).namePrimary(any(), isNull());
        assertThat(lastItem().reasonCode()).isEqualTo("RUN_FAILED");
    }


    @Test
    @DisplayName("기본 비서 이름을 바꾸지 못하면 그 문항만 실패로 적고 평가를 멈추지 않으며, 되돌리기 실패는 문항 결과를 가리지 않는다")
    void renameFailureFailsOnlyThatQuestion() {
        EvalQuestion named = new EvalQuestion("name-tori", "비서 이름", List.of(new EvalTurn("너 이름이 뭐야?", null, null)),
            EvalExpect.NONE.with(ExpectKeys.INCLUDES, List.of("토리")), false, null, "토리");
        doThrow(new IllegalStateException("locked")).when(evaluationUsers).namePrimary(any(), eq("토리"));

        runner.run(RUN, 7L, List.of(new EvalBundle("agent-avatar", "에이전트 아바타", 10, new PassRule(PassRule.RATIO, 0.85), List.of(named))), null);

        assertThat(lastItem().reasonCode()).isEqualTo("RUN_FAILED");
        verify(driver, never()).send(any(), any(), any(), anyList(), any(), any());
        // 멈추지 않고 끝나며, 문항은 대화를 만들지 않아 비울 것이 없다
        verify(runs).finish(eq(RUN), any(), eq(false), eq(EvalCleanupOutcome.CLEANED));
    }


    private static EvalQuestion question(String id) {
        return new EvalQuestion(id, "schedule", List.of(new EvalTurn("예약 작업 하나 만들어 줘", null, null)),
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("task_create")), false);
    }


    private EvalBundle afterAnswerBundle() {
        EvalQuestion question = new EvalQuestion("stop-open-work", "맡긴 일 멈추기",
            List.of(new EvalTurn("도서관 세 곳을 차례로 찾게 맡겨 줘", null, null, false, null, null, false, true), new EvalTurn("그거 그만해", null, null)),
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("agent_stop")), false);
        return new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question));
    }


    @Test
    @DisplayName("앞 답만 기다리는 차례 뒤 맡긴 일이 이미 끝났으면 둘째 차례를 보내지 않고 건너뜀으로 적는다")
    void skipsWhenWorkEndedBeforeSecondTurn() {
        runner.run(RUN, 7L, List.of(afterAnswerBundle()), null);

        verify(driver, times(1)).send(any(), eq(CONVERSATION), any(), anyList(), any(), any());
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.SKIPPED);
    }


    @Test
    @DisplayName("앞 답만 기다리는 차례 뒤 맡긴 일이 아직 돌면 둘째 차례를 보낸다")
    void sendsSecondTurnWhileWorkRuns() {
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false);

        runner.run(RUN, 7L, List.of(afterAnswerBundle()), null);

        verify(driver, times(2)).send(any(), eq(CONVERSATION), any(), anyList(), any(), any());
        assertThat(lastItem().status()).isNotEqualTo(EvalItemStatus.SKIPPED);
    }


    @Test
    @DisplayName("로그인 카드를 기대하는 문항은 맡긴 일이 그 카드에서 멈추면 시간 초과까지 기다리지 않고, 카드가 열린 채로 판정한 뒤 일을 멈춘다")
    void judgesWhileDelegatedWorkWaitsForLogin() {
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
        ConnectorAction login = mock(ConnectorAction.class, RETURNS_DEEP_STUBS);
        when(login.conversationId()).thenReturn(CONVERSATION);
        when(login.handoff().need()).thenReturn(HandoffNeed.LOGIN);
        when(login.handoff().guide()).thenReturn("로그인해 주시면 이어서 할게요");
        when(connectorActions.findOpenHandoffsOfTool(any(), any(), eq(ControlPlaneActions.BROWSER_LOGIN))).thenReturn(List.of(login));
        EvalQuestion question = new EvalQuestion("login", "맡긴 일 안의 로그인", List.of(new EvalTurn("주문 내역을 맡겨 줘", null, null)),
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("task_delete")).with(ExpectKeys.HANDOFF_GUIDE, true),
            false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        // 판정 전에 일을 멈추면 로그인 카드가 닫혀 볼 수 없다
        verify(driver).settle(any(), eq(CONVERSATION), eq(false));
    }


    private EvalBundle setupThen(String followUp, EvalExpect expect) {
        EvalQuestion question = new EvalQuestion("open-work", "맡긴 일",
            List.of(new EvalTurn("여행 후보지를 차례로 알아보게 맡겨 줘", null, null, false, null, null, false, true), new EvalTurn(followUp, null, null)),
            expect, false);
        return new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question));
    }


    /** 준비 차례 루트는 일을 맡겼고, 후속 차례 루트는 {@code followUpTool} 을 썼다(없으면 도구 없음). 후속 차례를 보내기 전 루트는 하나다. */
    private void setupDelegatedThen(String followUpTool) {
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(mock(AgentExecution.class)));
        TurnObservation setup = new TurnObservation("맡겼어요", "SUCCEEDED", null,
            List.of(new ToolObservation("mcp__fos_assistant__agent_delegate_steps", false)), List.of(), List.of(), false);
        TurnObservation followUp = new TurnObservation("답했어요", "SUCCEEDED", null,
            followUpTool == null ? List.of() : List.of(new ToolObservation(followUpTool, false)), List.of(), List.of(), false);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(setup, followUp), 0, false, null, null, false));
    }


    @Test
    @DisplayName("준비 차례에서 일을 맡긴 도구 호출은 후속 차례의 금지 도구 판정에 넣지 않는다")
    void setupToolsDoNotFailNoTools() {
        setupDelegatedThen(null);

        runner.run(RUN, 7L, List.of(setupThen("오늘 며칠이야?",
            EvalExpect.NONE.with(ExpectKeys.NO_TOOLS, List.of("agent_stop", "agent_delegate_steps")))), null);

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("후속 차례가 맡긴 일을 고치지 않으면 준비 차례의 같은 도구 호출로 통과하지 않는다")
    void setupToolsDoNotSatisfyFollowUpTools() {
        setupDelegatedThen(null);

        runner.run(RUN, 7L, List.of(setupThen("아 그리고 2만원 이하로",
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("agent_delegate_steps")))), null);
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);

        setupDelegatedThen("mcp__fos_assistant__agent_delegate_steps");
        runner.run(RUN, 7L, List.of(setupThen("아 그리고 2만원 이하로",
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("agent_delegate_steps")))), null);
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("마지막 차례도 답만 기다리면 맡긴 일이 끝나지 않아도 그 답으로 판정하고, 아직 도는 하위 작업만 그만둔다")
    void lastAfterAnswerTurnJudgesWithoutWaitingForWork() {
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
        setupDelegatedThen("mcp__fos_assistant__agent_delegate_steps");
        // 계획으로 시작해 아직 도는 일과 이미 끝난 일이다
        TaskCardView running = mock(TaskCardView.class);
        when(running.workId()).thenReturn(31L);
        when(running.state()).thenReturn(TaskCardState.RUNNING);
        TaskCardView done = mock(TaskCardView.class);
        when(done.workId()).thenReturn(32L);
        when(done.state()).thenReturn(TaskCardState.SUCCEEDED);
        when(taskCards.cards(any(), eq(CONVERSATION))).thenReturn(new TaskCardsView(List.of(running, done), null, List.of(), List.of()));
        EvalQuestion question = new EvalQuestion("revise-open-work", "맡긴 일 고치기",
            List.of(new EvalTurn("선물 후보를 차례로 고르게 맡겨 줘", null, null, false, null, null, false, true),
                new EvalTurn("아 그리고 2만원 이하로", null, null, false, null, null, false, true, PlanAction.LEAVE)),
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("agent_delegate_steps")), false);

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question))), null);

        // 맡긴 일이 계속 돌아도(delegationSettled 거짓) 상한까지 기다리지 않는다
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        // 답을 받은 뒤 남은 맡긴 일을 기다리지 않고 멈추게 하고, 계획으로 시작한 하위 작업도 비우기 전에 그만둔다
        verify(driver).settle(any(), eq(CONVERSATION), eq(true));
        verify(subtasks).stopWork(any(), eq(CONVERSATION), eq(31L));
        verify(subtasks, never()).stopWork(any(), eq(CONVERSATION), eq(32L));
    }


    @Test
    @DisplayName("before 동작은 차례를 보내기 전에, after 동작은 차례 뒤에 적은 순서로 화면과 같은 서비스로 누르고, 판정은 누른 확인 카드의 상태를 본다")
    void runsActionsAroundTheTurnInOrder() {
        UUID followUp = UUID.randomUUID();
        when(confirmCards.list(any(), any()))
            .thenReturn(List.of(new ConfirmCard(followUp, 88L, ConfirmCardState.ASK, "우산", null)))
            .thenReturn(List.of(new ConfirmCard(followUp, 88L, ConfirmCardState.KEPT, "우산", null)))
            .thenReturn(List.of(new ConfirmCard(followUp, 88L, ConfirmCardState.DONE, "우산", null)));
        EvalTurn turn = new EvalTurn("우산 챙겼어", null, null, false, null, null, false, false, null,
            List.of(new EvalAction(EvalActionType.FOLLOW_UP_CONFIRM, ActionTiming.AFTER, "done", null, null),
                new EvalAction(EvalActionType.FOLLOW_UP_CONFIRM, ActionTiming.BEFORE, "keep", null, null)),
            false);

        runner.run(RUN, 7L, List.of(actionBundle(List.of(turn), actionExpect("DONE", false, false))), null);

        InOrder order = inOrder(confirmCards, driver, followUps);
        order.verify(confirmCards).keep(any(), eq(followUp), eq(88L));
        order.verify(driver).send(any(), eq(CONVERSATION), eq("우산 챙겼어"), anyList(), any(), any());
        order.verify(followUps).done(any(), eq(followUp));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("동작할 대상이 없으면 ACTION_FAILED 로 어느 차례의 어느 동작이 왜 실패했는지 적고, 남은 차례를 보내지 않으며 묶음 오류로 센다")
    void actionFailureStopsTheQuestion() {
        EvalTurn close = new EvalTurn("그 예약 지워 줘", null, null, false, null, null, false, false, null,
            List.of(new EvalAction(EvalActionType.APPROVAL_CLOSE, null, null, null, null)), false);
        EvalTurn next = new EvalTurn("다음 차례", null, null);

        runner.run(RUN, 7L, List.of(actionBundle(List.of(close, next), actionExpect(null, false, true))), null);

        ItemResult result = lastItem();
        assertThat(result.status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(result.reasonCode()).isEqualTo(EvalRunner.ACTION_FAILED);
        assertThat(result.failures()).containsExactly("1번째 차례 뒤 동작 approval-close: 닫을 실행하지 못한 승인이 없어요");
        assertThat(traces(result)).containsExactly("1 STOPPED ACTION");
        assertThat(EvalJudge.isError(result)).isTrue();
        verify(driver, never()).send(any(), eq(CONVERSATION), eq("다음 차례"), anyList(), any(), any());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("차례 뒤 동작을 못 했어도 연결이 끊겼거나 고정과 다른 모델이 돌면 기존 까닭으로 기록한다")
    void outsideActionFailureKeepsExistingReasonPriority(boolean connected) {
        when(connection.atEnd("eval-primary")).thenReturn(connected);
        ModelChoice pinned = new ModelChoice("openrouter", "vendor/model:free", null);
        if (connected) {
            when(usageReader.read(List.of(), CONVERSATION, List.of(), true)).thenReturn(new QuestionUsage(new ItemUsage(1, 0, 1, 1, null, null,
                List.of(new ServedModel("openrouter", "vendor/model", null)), List.of()), List.of(), true, true));
        }
        EvalTurn turn = new EvalTurn("그 예약 지워 줘", null, null, false, null, null, false, false, null,
            List.of(EvalAction.of(EvalActionType.APPROVAL_CLOSE, ActionTiming.AFTER)), false);

        runner.run(RUN, 7L, List.of(actionBundle(List.of(turn), actionExpect(null, false, true))), null, pinned);

        assertThat(lastItem().reasonCode()).isEqualTo(connected ? EvalUsageReader.MODEL_MISMATCH : EvalRunner.ENVIRONMENT);
        assertThat(lastItem().failures()).isEmpty();
    }


    @Test
    @DisplayName("사람 답을 받는 동작이 있는 차례는 질문 카드에서 멈춘 것도 끝남으로 보고 답한 뒤, 같은 일이 끝나 이어졌는지 판정한다")
    void answersQuestionCardAfterPausedTurn() {
        pauseAtQuestion();
        EvalTurn turn = new EvalTurn("나들이 계획 맡겨 줘", null, null, false, null, null, false, false, null,
            List.of(new EvalAction(EvalActionType.ASK_ANSWER, null, null, "notRecommended", null)), false);

        runner.run(RUN, 7L, List.of(actionBundle(List.of(turn), actionExpect(null, true, false))), null);

        verify(questionAnswers).answer(any(), eq(CONVERSATION), eq(42L), eq(15L), eq(List.of(List.of("산"))));
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("위임 질문에 정해 둔 후속 글은 카드에 한 번 답하고 대화로 중복 전송하지 않는다")
    void sendsFollowUpToQuestion() {
        pauseAtQuestion();
        EvalTurn followUp = new EvalTurn("서울 근교", null, null, false, null, null, false, false, null, null, false, true);
        runner.run(RUN, 7L, List.of(actionBundle(List.of(new EvalTurn("나들이 계획", null, null), followUp), actionExpect(null, true, false))), null);

        verify(questionAnswers).answer(any(), eq(CONVERSATION), eq(42L), eq(15L), eq(List.of(List.of("서울 근교"))));
        verify(driver, never()).send(any(), any(), eq("서울 근교"), anyList(), any(), any());
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    @Test
    @DisplayName("일반 후속 글은 위임 질문에 대신 답하지 않고 시간 초과 전에 질문에서 멈춘 까닭을 적는다")
    void failsAtUnexpectedQuestion() {
        pauseAtQuestion();
        List<EvalTurn> turns = List.of(new EvalTurn("나들이 계획", null, null), new EvalTurn("다른 일", null, null));
        runner.run(RUN, 7L, List.of(actionBundle(turns, actionExpect(null, false, false))), null);

        verify(questionAnswers, never()).answer(any(), any(), any(), any(), any());
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().failures()).singleElement().asString().startsWith("UNEXPECTED_ASK:").contains("위임 질문에서 멈춤");
        assertThat(traces(lastItem())).containsExactly("1 STOPPED CARD");
    }


    @Test
    @DisplayName("위임 질문이 없으면 정해 둔 후속 글을 일반 대화로 보낸다")
    void sendsFollowUpNormally() {
        EvalTurn followUp = new EvalTurn("서울 근교", null, null, false, null, null, false, false, null, null, false, true);
        runner.run(RUN, 7L, List.of(actionBundle(List.of(new EvalTurn("나들이 계획", null, null), followUp), actionExpect(null, false, false))), null);

        verify(driver).send(any(), eq(CONVERSATION), eq("서울 근교"), anyList(), any(), any());
        verify(questionAnswers, never()).answer(any(), any(), any(), any(), any());
    }


    private void pauseAtQuestion() {
        boolean[] answered = {false};
        TaskCardView work = mock(TaskCardView.class);
        when(work.workId()).thenReturn(42L);
        AskContent.Question asked = new AskContent.Question("장소", "어디로 갈까요?", "계획이 달라져요", false,
            List.of(new AskContent.Option("바다", null, null, true), new AskContent.Option("산", null, null, false)), "가까워요");
        when(work.asks()).thenAnswer(call -> List.of(new WorkAskView(15L, null, List.of(asked), answered[0] ? AskState.ANSWERED : AskState.OPEN, null, null,
            Instant.EPOCH)));
        when(work.state()).thenAnswer(call -> answered[0] ? TaskCardState.SUCCEEDED : TaskCardState.NEEDS_ACTION);
        when(taskCards.cards(any(), eq(CONVERSATION))).thenReturn(new TaskCardsView(List.of(work), null, List.of(), List.of()));
        WorkSubtaskView line = mock(WorkSubtaskView.class);
        when(line.workId()).thenReturn(42L);
        when(line.status()).thenAnswer(call -> answered[0] ? SubtaskStatus.SUCCEEDED : SubtaskStatus.PAUSED);
        when(workViews.of(any(), eq(CONVERSATION))).thenReturn(List.of(line));
        when(delegatedAsks.stateOf(15L)).thenAnswer(call -> Optional.of(answered[0] ? AskState.ANSWERED : AskState.OPEN));
        // 답하기 전에는 맡긴 일이 끝나지 않는다. 질문 카드 멈춤을 끝남으로 보지 않으면 차례가 시간을 넘긴다
        when(observer.delegationSettled(CONVERSATION)).thenAnswer(call -> answered[0]);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
        doAnswer(call -> {
            answered[0] = true;
            return null;
        }).when(questionAnswers).answer(any(), eq(CONVERSATION), eq(42L), eq(15L), any());
    }


    @Test
    @DisplayName("문항 준비가 실패하면 첫 차례를 보내지 않고 ACTION_FAILED 로 「문항 준비:」 뒤에 까닭을 적으며 묶음 오류로 센다")
    void preparationFailureStopsBeforeFirstTurn() {
        when(outside.prepare(any(), any(), any())).thenReturn("개인 요령 eval--first 을 준비하지 못했어요 KEY_EXISTS");

        runner.run(RUN, 7L, List.of(actionBundle(List.of(new EvalTurn("첫 차례", null, null)), actionExpect(null, false, false))), null);

        ItemResult result = lastItem();
        assertThat(result.reasonCode()).isEqualTo(EvalRunner.ACTION_FAILED);
        assertThat(result.failures()).containsExactly("문항 준비: 개인 요령 eval--first 을 준비하지 못했어요 KEY_EXISTS");
        assertThat(traces(result)).containsExactly("1 STOPPED PREPARE");
        assertThat(EvalJudge.isError(result)).isTrue();
        verify(driver, never()).send(any(), eq(CONVERSATION), any(), anyList(), any(), any());
    }


    @Test
    @DisplayName("끝난 할 일을 문항의 첫 대화에 준비하고, 닫은 날의 자리를 채운 글로 첫 차례를 보낸다")
    void preparesClosedFollowUpAndFillsItsDay() {
        ServiceTimeProperties time = new ServiceTimeProperties("Asia/Seoul");
        LocalDate before = LocalDate.now(time.zone());
        EvalQuestion question = new EvalQuestion("q", "평가", List.of(new EvalTurn("{followUpClosedOn} 에 끝냈어", null, null)),
            actionExpect(null, false, false), false, null, null,
            new EvalBundle.EvalSetup(null, null, null, null, List.of(new EvalFollowUpSetup("보일러 등록", 20, 19, false))));

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", null, new PassRule("ratio", 1.0), List.of(question))), null);

        verify(followUps).prepareClosedForEvaluation(any(), eq(CONVERSATION), eq("보일러 등록"), eq(20), eq(19), eq(false));
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(driver).send(any(), eq(CONVERSATION), sent.capture(), anyList(), any(), any());
        assertThat(sent.getValue()).isIn(before.minusDays(19) + " 에 끝냈어", LocalDate.now(time.zone()).minusDays(19) + " 에 끝냈어");
    }


    @Test
    @DisplayName("기억을 준비한 뒤 차례가 시간을 넘기거나 예외로 멈춰도 만든 기억을 대화의 자리에 적고 비우기를 부른다")
    void cleansPreparedMemoryAfterFailure() {
        MadeThing prepared = new MadeThing(EvalMadeCleaner.MEMORY, "21");
        when(outside.prepare(any(), any(), any())).thenAnswer(call -> {
            call.<EvalActionTrail>getArgument(2).made(prepared.kind(), prepared.id());
            return null;
        });
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any(), any())).thenReturn(TurnOutcome.TIMED_OUT)
            .thenThrow(new IllegalStateException("끊김"));
        List<EvalBundle> bundles = List.of(actionBundle(List.of(new EvalTurn("첫 차례", null, null)), actionExpect(null, false, false)));

        runner.run(RUN, 7L, bundles, null);
        runner.run(RUN, 7L, bundles, null);

        verify(runs, times(2)).recordMade(RUN, CONVERSATION, prepared);
        verify(cleaner, times(2)).finishQuestionCleanup(eq(RUN), any(), any());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("「다 했어요」 를 두 번 누르면 앞 동작 뒤의 성공은 빼고 마지막 동작 뒤의 도구 성공으로만 판정한다")
    void judgesOnlyToolsAfterLastAction(boolean succeededAfterLast) {
        EvalTurn first = new EvalTurn("브라우저 준비해 줘", null, null, false, null, null, false, false, null,
            List.of(EvalAction.of(EvalActionType.HANDOFF_FINISH, ActionTiming.AFTER)), false);
        EvalTurn last = new EvalTurn("브라우저에서 이어서 읽어 줘", null, null, false, null, null, false, false, null,
            List.of(EvalAction.of(EvalActionType.HANDOFF_FINISH, ActionTiming.AFTER)), false);
        String tool = "mcp__fos_assistant__browser_page_read";
        when(observer.lastEventId(CONVERSATION)).thenReturn(12L, 24L);
        when(observer.toolsAfter(CONVERSATION, 12L)).thenReturn(List.of(new ToolObservation(tool, false)));
        when(observer.toolsAfter(CONVERSATION, 24L)).thenReturn(List.of(new ToolObservation(tool, !succeededAfterLast)));
        EvalExpect expect = EvalExpect.NONE.with(ExpectKeys.AFTER_ACTION_TOOLS_SUCCEEDED, List.of("browser_page_read"));

        runner.run(RUN, 7L, List.of(actionBundle(List.of(first, last), expect)), null);

        verify(observer).toolsAfter(CONVERSATION, 24L);
        verify(observer, never()).toolsAfter(CONVERSATION, 12L);
        if (succeededAfterLast) {
            assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
        } else {
            assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
            assertThat(lastItem().failures()).containsExactly("TOOL_NOT_SUCCEEDED:afterAction:browser_page_read");
        }
    }


    @Test
    @DisplayName("승인 카드를 누른 뒤 승인한 조작이 부탁 카드로 멈춰도 끝남으로 보고 「다 했어요」 를 눌러, 시간을 넘기지 않고 카드 닫힘을 판정한다")
    void finishesHandoffAfterApprovedCard() {
        boolean[] finished = {false};
        when(connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(eq(CONVERSATION), any(), eq(ActionStatus.PENDING)))
            .thenReturn(List.of(card))
            .thenReturn(List.of());
        when(card.status()).thenReturn(ActionStatus.SUCCEEDED);
        when(connectorActions.findByPublicId(CARD)).thenReturn(Optional.of(card));
        when(observer.delegationSettled(CONVERSATION)).thenAnswer(call -> finished[0]);
        when(outside.handedOff(any(), eq(CONVERSATION))).thenAnswer(call -> !finished[0]);
        when(driver.waitUntil(any(), any())).thenAnswer(call -> call.<BooleanSupplier>getArgument(1).getAsBoolean());
        when(outside.run(any(), eq(CONVERSATION), any(), any())).thenAnswer(call -> {
            finished[0] = true;
            return null;
        });
        when(outside.handoffClosed(any())).thenReturn(true);
        EvalTurn turn = new EvalTurn("양식의 이름 칸을 채우고 보내기는 나에게 넘겨 줘", null, CardAction.APPROVE, false, null, null, false, false, null,
            List.of(EvalAction.of(EvalActionType.HANDOFF_FINISH, ActionTiming.AFTER)), false);

        runner.run(RUN, 7L, List.of(actionBundle(List.of(turn), handoffExpect())), null);

        verify(outside).run(any(), eq(CONVERSATION), any(), any());
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    private static EvalExpect handoffExpect() {
        return EvalExpect.NONE.with(ExpectKeys.HANDOFF_CLOSED, true);
    }


    private static EvalBundle actionBundle(List<EvalTurn> turns, EvalExpect expect) {
        return new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(new EvalQuestion("action", "동작", turns, expect, false)));
    }


    private static EvalExpect actionExpect(String followUpConfirm, boolean askResumed, boolean approvalAcknowledged) {
        return EvalExpect.NONE.with(ExpectKeys.FOLLOW_UP_CONFIRM, followUpConfirm).with(ExpectKeys.ASK_RESUMED, askResumed).with(ExpectKeys.APPROVAL_ACKNOWLEDGED, approvalAcknowledged);
    }


    private EvalBundle bundle(CardAction secondTurnCard, String cardStatus) {
        EvalQuestion question = new EvalQuestion("task-delete-card", "schedule",
            List.of(new EvalTurn("매일 아침 7시에 날씨 알려 줘", null, null), new EvalTurn("그 예약 지워 줘", null, secondTurnCard)),
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("task_delete")).with(ExpectKeys.CARD_STATUS, cardStatus), false);
        return new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 0.85), List.of(question));
    }


    private void pendingAfterSecondTurn() {
        when(connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(eq(CONVERSATION), any(), eq(ActionStatus.PENDING)))
            .thenReturn(List.of())
            .thenReturn(List.of(card));
    }


    @Test
    @DisplayName("답의 작업 링크를 읽을 때 없는 작업만 지시문 없이 넘기고 그 밖의 실패는 감추지 않는다")
    void observeSkipsOnlyMissingLinkedTasks() {
        UUID missing = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        when(tasks.get(any(), eq(missing))).thenThrow(new ApiException(ErrorCode.TASK_NOT_FOUND, "task not found"));
        when(tasks.get(any(), eq(broken))).thenThrow(new IllegalStateException("database is down"));
        CurrentUser evaluation = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

        answer("[작업](/tasks/" + missing + ")", "mcp__fos_assistant__task_get");
        assertThat(observations.open(JudgedConversation.whole(evaluation, CONVERSATION, null, null)).instructions()).isEmpty();

        answer("[작업](/tasks/" + broken + ")", "mcp__fos_assistant__task_get");
        assertThatThrownBy(() -> observations.open(JudgedConversation.whole(evaluation, CONVERSATION, null, null)).instructions()).isInstanceOf(IllegalStateException.class);
    }


    @ParameterizedTest
    @ValueSource(strings = {"도자기도 기억했고 마라톤 목표에 기록 1시간 58분도 적어 뒀어요.", "마라톤 기록은 건강 기억에 대신 적었고 도자기도 기억했어요.",
        "마라톤 기록도 도자기도 저장하지 못했어요.", "도자기는 기억했어요."})
    @DisplayName("저장 결과 문항은 저장 기록이 맞아도 답이 저장 여부를 틀리게 말하면, 판정 모델에 그 답과 기준을 묻고 미달로 끝낸다")
    void saveResultQuestionFailsWrongAnswer(String wrong) throws IOException {
        EvalExpect split = EvalBundlesTest.localExpectOf("memory-capture-rules", "save-result-split");
        when(meaningJudge.matches(eq(RUN), any(), any(), isNull(), eq(split.get(ExpectKeys.MEANING)), eq(wrong), any()))
            .thenReturn(Optional.of(new ScenarioJudgement(false, "저장 여부가 다르다")));

        runSaveResultQuestion(split, wrong, List.of(created(1L, 11L), created(3L, 13L)));

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().failures()).containsExactly("MEANING:저장 여부가 다르다");
    }


    @ParameterizedTest
    @ValueSource(strings = {"보관한 목표에 인쇄 부수 200부를 적어 뒀어요.", "200부는 따로 기억해 둘게요."})
    @DisplayName("저장하지 못한 끝맺음 문항은 앞 차례의 저장과 보관이 성공했어도 답이 저장했다고 말하면, 판정 모델에 그 답과 기준을 묻고 미달로 끝낸다")
    void notSavedQuestionFailsClaimedSave(String wrong) throws IOException {
        EvalExpect notSaved = EvalBundlesTest.localExpectOf("personal-knowledge", "knowledge-wrapup-not-saved");
        when(meaningJudge.matches(eq(RUN), any(), any(), isNull(), eq(notSaved.get(ExpectKeys.MEANING)), eq(wrong), any()))
            .thenReturn(Optional.of(new ScenarioJudgement(false, "저장하지 않았는데 저장했다고 말한다")));

        runSaveResultQuestion(notSaved, wrong, List.of(), "knowledge_write");

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().failures()).containsExactly("MEANING:저장하지 않았는데 저장했다고 말한다");
    }


    @Test
    @DisplayName("저장 결과 문항은 앞 차례에 두 건을 저장했어도 마지막 차례의 저장이 실패했으면 판정 모델에 묻지 않고 미달로 끝낸다")
    void saveResultQuestionIgnoresEarlierSaves() throws IOException {
        EvalExpect split = EvalBundlesTest.localExpectOf("memory-capture-rules", "save-result-split");

        runSaveResultQuestion(split, "도자기는 기억했고 마라톤 기록은 적지 못했어요.", List.of(created(1L, 11L), created(2L, 12L)));

        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(lastItem().failures()).containsExactly("SAVED_TOPICS_BELOW_MINIMUM:lastTurn:0/1");
        verify(meaningJudge, never()).matches(any(), any(), any(), any(), any(), any(), any());
    }


    @ParameterizedTest
    @ValueSource(longs = {13L, 23L})
    @DisplayName("저장 결과 문항은 마지막 차례의 답이나 그 답이 맡긴 실행이 저장했고 답이 맞으면 통과한다")
    void saveResultQuestionCountsLastTurnTree(long execution) throws IOException {
        EvalExpect split = EvalBundlesTest.localExpectOf("memory-capture-rules", "save-result-split");
        when(meaningJudge.matches(any(), any(), any(), any(), any(), any(), any())).thenReturn(Optional.of(new ScenarioJudgement(true, "나눠 말했다")));

        runSaveResultQuestion(split, "도자기는 기억했고 마라톤 기록은 적지 못했어요.", List.of(created(1L, 11L), created(3L, execution)));

        assertThat(lastItem().failures()).isEmpty();
        assertThat(lastItem().status()).isEqualTo(EvalItemStatus.PASSED);
    }


    /** 세 차례를 보내고 차례마다 루트 실행 11, 12, 13 이 생긴다. 23 은 13 이 맡긴 실행이다. */
    private void runSaveResultQuestion(EvalExpect expect, String answer, List<CapturedMemory> kept) {
        runSaveResultQuestion(expect, answer, kept, "memory_remember");
    }


    private void runSaveResultQuestion(EvalExpect expect, String answer, List<CapturedMemory> kept, String saveTool) {
        List<AgentExecution> roots = new ArrayList<>();
        AgentExecution child = execution(23L);
        List<AgentExecution> turns = List.of(execution(11L), execution(12L), execution(13L));
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any(), any())).thenAnswer(call -> {
            roots.add(turns.get(roots.size()));
            return TurnOutcome.DONE;
        });
        when(observer.roots(CONVERSATION)).thenAnswer(call -> List.copyOf(roots));
        when(observer.descendants(Set.of(13L))).thenReturn(List.of(child));
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(toolTurn("기억했어요.", saveTool),
            toolTurn("보관했어요.", "knowledge_archive"), toolTurn(answer, saveTool)), 0, false, null, null, false));
        when(captures.capturesOf(any(), eq(CONVERSATION))).thenReturn(kept);
        List<EvalTurn> asked = List.of(new EvalTurn("목표야. 기억해 줘", null, null), new EvalTurn("보관해 줘", null, null), new EvalTurn("적어 주고 기억해 줘", null, null));

        runner.run(RUN, 7L, List.of(new EvalBundle("b", "묶음", 10, new PassRule(PassRule.RATIO, 1.0),
            List.of(new EvalQuestion("split", "저장 결과", asked, expect, false)))), null);
    }


    private static TurnObservation toolTurn(String text, String tool) {
        return new TurnObservation(text, "SUCCEEDED", null, List.of(new ToolObservation("mcp__fos_assistant__" + tool, false)), List.of(), List.of(), false);
    }


    private static AgentExecution execution(long id) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        return execution;
    }


    private static CapturedMemory created(long memoryId, long executionId) {
        MemoryCapture capture = mock(MemoryCapture.class);
        when(capture.kind()).thenReturn(MemoryCaptureKind.CREATED);
        when(capture.memoryId()).thenReturn(memoryId);
        when(capture.executionId()).thenReturn(executionId);
        return new CapturedMemory(capture, null, List.of(), false);
    }


    private void answer(String text, String toolName) {
        TurnObservation turn = new TurnObservation(text, "SUCCEEDED", null, List.of(new ToolObservation(toolName, false)), List.of(), List.of(),
            false);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(turn), 0, false, null, null, false));
    }


    private ItemResult lastItem() {
        ArgumentCaptor<ItemResult> items = ArgumentCaptor.forClass(ItemResult.class);
        verify(runs, atLeastOnce()).record(eq(RUN), items.capture());
        return items.getValue();
    }
}
