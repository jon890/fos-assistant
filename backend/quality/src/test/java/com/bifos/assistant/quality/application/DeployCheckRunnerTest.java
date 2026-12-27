package com.bifos.assistant.quality.application;

import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.task.application.dto.TaskRunDetail;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.Task;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration.FailureKind;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.checkmodel.application.CheckModelResolver;
import com.bifos.assistant.quality.checkmodel.application.PinnedRunFailures;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModel;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.FeatureResult;
import com.bifos.assistant.quality.domain.type.CheckReason;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.quality.liverun.application.service.LiveQualityRuns;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.function.Supplier;
import java.util.HashMap;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/**
 * 배포 뒤 확인 실행기가 평가 비서의 Control Plane MCP 연결이 끊긴 채 실패한 기능을 환경 오류로 바꾸는지 본다. Hermes 와 DB 없이 대역으로 본다. 대화를 실제로
 * 거치는 흐름은 가짜 Hermes e2e 가 본다.
 */
class DeployCheckRunnerTest {

    private static final Long RUN = 1L;
    private static final Long CONVERSATION = 41L;
    private static final Long ROOM = 78L;
    private static final UUID OWNER = UUID.randomUUID();
    private static final String PROFILE = "evaluation-profile";
    private static final ModelChoice CLAUDE = ModelChoice.of("claude-provider", "claude-model", "low");

    private final DeployCheckRuns runs = mock(DeployCheckRuns.class);
    private final DeployCheckObserver observer = mock(DeployCheckObserver.class);
    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ChatService chat = mock(ChatService.class);
    private final TurnDriver driver = mock(TurnDriver.class);
    private final ControlPlaneConnection connection = mock(ControlPlaneConnection.class);
    private final DeployCheckCleaner cleaner = mock(DeployCheckCleaner.class);
    private final TaskService tasks = mock(TaskService.class);
    private final CheckModelResolver models = mock(CheckModelResolver.class);
    private final EvaluationSessions sessions = mock(EvaluationSessions.class);
    /** 지금 대화마다 고정된 모델이다. 자리의 줄을 없애면 함께 없어진다. */
    private final Map<Long, ModelChoice> pinned = new HashMap<>();
    private final PinnedRunFailures modelFailures = new PinnedRunFailures();
    private final EvalCards cards = mock(EvalCards.class);
    private DeployCheckRunner runner;


    @BeforeEach
    void setUp() {
        QualityProperties properties = new QualityProperties(Duration.ofMinutes(10), Duration.ofMillis(10), Duration.ofDays(30), "0 15 5 * * *",
            "classpath:quality/bundles/", null, Duration.ofMinutes(30));
        runner = new DeployCheckRunner(new ServiceTimeProperties("Asia/Seoul"), runs, new DeployCheckJudge(), observer, cleaner, evaluationUsers, users, chat,
            mock(AttachmentService.class), tasks, mock(TurnCancellation.class), driver, connection, models, sessions, cards, modelFailures, mock(LiveQualityRuns.class),
            LiveProperties.fixed(QualityProperties.class, properties), Clock.systemUTC());
        when(users.findById(7L)).thenReturn(Optional.of(AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER)));
        Agent primary = mock(Agent.class);
        when(primary.code()).thenReturn(PROFILE);
        when(primary.hermesProfile()).thenReturn(PROFILE);
        when(evaluationUsers.primaryAgent(any())).thenReturn(Optional.of(primary));
        when(models.resolve(any(), eq(primary))).thenReturn(CheckModel.shared());
        Conversation conversation = mock(Conversation.class);
        when(conversation.id()).thenReturn(CONVERSATION);
        when(conversation.publicId()).thenReturn(UUID.randomUUID());
        when(chat.startEmpty(any(), eq(PROFILE))).thenReturn(conversation);
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any())).thenReturn(TurnOutcome.DONE);
        when(observer.roots(anyLong())).thenReturn(List.of());
        // 기억 읽기만 통과하는 답이다. 도구 사건이 없어 검색과 도구 찾기는 실패한다.
        TurnObservation turn = new TurnObservation("좋아하는 색은 청록이에요", "SUCCEEDED", null, List.of(), List.of(), List.of(), false);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(turn), 0, false, null, null, false));
        when(connection.atStart(PROFILE)).thenReturn(true);
        when(runs.ownerOf(RUN)).thenReturn(OWNER);
        Conversation room = mock(Conversation.class);
        when(room.id()).thenReturn(ROOM);
        when(chat.openRoom(any())).thenReturn(room);
        when(cleaner.forgetCaptured(any(), any())).thenReturn(true);
        when(cleaner.cleanFired(any(), any(), anyList())).thenReturn(true);
        when(sessions.open(any(), eq(OWNER), any())).thenAnswer(call -> {
            Conversation opened = call.<Supplier<Conversation>>getArgument(0).get();
            pinned.put(opened.id(), call.getArgument(2));
            return opened;
        });
        doAnswer(call -> pinned.put(call.getArgument(0), call.getArgument(3))).when(sessions).hold(any(), eq(OWNER), any(), any());
        doAnswer(call -> pinned.remove(call.<Long>getArgument(0))).when(sessions).cleaned(any(), eq(OWNER), any());
        doAnswer(call -> pinned.remove(call.<Long>getArgument(0))).when(sessions).unpin(any(), eq(OWNER));
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true);
    }


    @Test
    @DisplayName("연결이 끊긴 채 끝나면 실패한 기능은 모두 ENVIRONMENT 이고 통과한 기억 읽기는 그대로다")
    void disconnectedFailuresBecomeEnvironmentErrors() {
        when(connection.atEnd(PROFILE)).thenReturn(false);

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.MEMORY_READ).status()).isEqualTo(FeatureStatus.PASSED);
        assertThat(results.values().stream().filter(result -> result.status() != FeatureStatus.PASSED))
            .isNotEmpty()
            .allSatisfy(result -> assertThat(result.reasonCode()).isEqualTo("ENVIRONMENT"));
    }


    @Test
    @DisplayName("연결이 살아 있으면 기능 규칙의 까닭을 그대로 남기고 도구 찾기는 NO_TOOL 이다")
    void connectedFailuresKeepTheirReasons() {
        when(connection.atEnd(PROFILE)).thenReturn(true);

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.SEARCH).reasonCode()).isEqualTo("NO_SEARCH");
        assertThat(results.get(QualityFeature.TOOL_DISCOVERY).reasonCode()).isEqualTo("NO_TOOL");
        assertThat(results.values()).noneMatch(result -> "ENVIRONMENT".equals(result.reasonCode()));
    }


    @Test
    @DisplayName("예약 발화 기능은 평가 사용자의 기본 대화에서 돌아 통과해도 그 대화를 지우지 않고 이번 발화의 실행만 센다")
    void taskFireKeepsRoomConversation() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        Long roomId = 77L;
        UUID roomPublicId = UUID.randomUUID();
        Task task = mock(Task.class);
        when(task.publicId()).thenReturn(UUID.randomUUID());
        when(tasks.createForEvaluation(any(), any())).thenReturn(new TaskDetail(task, null));
        TaskRun run = mock(TaskRun.class);
        when(run.status()).thenReturn(TaskRunStatus.SUCCEEDED);
        when(run.executionId()).thenReturn(901L);
        when(tasks.runs(any(), any(), anyInt())).thenReturn(List.of(new TaskRunDetail(run, roomPublicId)));
        when(driver.waitUntil(any(), any())).thenReturn(true);
        Conversation room = mock(Conversation.class);
        when(room.id()).thenReturn(roomId);
        when(room.purpose()).thenReturn(ConversationPurpose.ROOM);
        when(chat.conversationOf(any(), eq(roomPublicId))).thenReturn(room);

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.TASK_FIRE).status()).isEqualTo(FeatureStatus.PASSED);
        verify(cleaner, never()).dropConversation(any(), eq(roomId));
        verify(observer, never()).roots(roomId);
    }


    @Test
    @DisplayName("모델을 정하지 않은 확인은 대화를 고정하지 않고 비울 줄만 적으며 결과의 모델 칸이 비어 있다")
    void unchosenModelRunsAsBefore() {
        when(connection.atEnd(PROFILE)).thenReturn(true);

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.MEMORY_READ).status()).isEqualTo(FeatureStatus.PASSED);
        assertThat(results.get(QualityFeature.SEARCH).reasonCode()).isEqualTo("NO_SEARCH");
        assertThat(results.values()).allSatisfy(result -> {
            assertThat(result.model()).isNull();
            assertThat(result.servedModels()).isEmpty();
        });
        verify(sessions, never()).open(any(), any(), notNull());
        verify(sessions).hold(eq(ROOM), eq(OWNER), any(), isNull());
        assertThat(pinned).isEmpty();
    }


    @Test
    @DisplayName("모델을 정하면 기능마다 연 대화와 예약이 발화하는 기본 대화를 그 모델로 고정하고, 확인이 끝나면 모두 푼다")
    void chosenModelIsPinnedForEveryFeature() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);
        servedBy(new ServedModel(CLAUDE.provider(), CLAUDE.model(), "low"));

        Map<QualityFeature, FeatureResult> results = run();

        // 예약 발화는 기본 대화에서 돌고 그림은 건너뛴다.
        verify(sessions, times(QualityFeature.values().length - 2)).open(any(), eq(OWNER), eq(CLAUDE));
        verify(sessions).hold(eq(ROOM), eq(OWNER), any(), eq(CLAUDE));
        assertThat(pinned).isEmpty();
        FeatureResult memory = results.get(QualityFeature.MEMORY_READ);
        assertThat(memory.status()).isEqualTo(FeatureStatus.PASSED);
        assertThat(memory.model()).isEqualTo(new PinnedModel(CLAUDE.provider(), CLAUDE.model(), "low"));
        assertThat(memory.servedModels()).containsExactly(new ServedModel(CLAUDE.provider(), CLAUDE.model(), "low"));
    }


    @Test
    @DisplayName("정한 모델이 아닌 모델로 돈 실행이 있으면 규칙을 통과했어도 MODEL_MISMATCH 이고 실제로 돈 모델이 결과에 남는다")
    void otherModelIsVisible() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);
        ServedModel other = new ServedModel("openai-codex", "frontier", null);
        servedBy(other);

        FeatureResult memory = run().get(QualityFeature.MEMORY_READ);

        assertThat(memory.status()).isEqualTo(FeatureStatus.FAILED);
        assertThat(memory.reasonCode()).isEqualTo("MODEL_MISMATCH");
        assertThat(memory.servedModels()).containsExactly(other);
    }


    @Test
    @DisplayName("평가 사용자에게 토큰이 없으면 아무 문항도 보내지 않고 그림을 뺀 모든 기능을 MODEL_CREDENTIAL_MISSING 으로 끝낸다")
    void missingCredentialSendsNothing() {
        pinnedTo(CheckReason.MODEL_CREDENTIAL_MISSING);

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results).hasSize(QualityFeature.values().length);
        assertThat(results.remove(QualityFeature.IMAGE).status()).isEqualTo(FeatureStatus.SKIPPED);
        assertThat(results.values()).allSatisfy(result -> assertThat(result.reasonCode()).isEqualTo("MODEL_CREDENTIAL_MISSING"));
        verifyNoInteractions(driver, tasks, chat);
    }


    @Test
    @DisplayName("구독 한도로 실패한 기능은 연결이 끊겼어도 MODEL_QUOTA_EXHAUSTED 로 남고 다른 모델로 다시 보내지 않는다")
    void quotaFailureKeepsItsReason() {
        when(connection.atEnd(PROFILE)).thenReturn(false);
        pinnedTo(null);
        AgentExecution root = mock(AgentExecution.class);
        when(root.id()).thenReturn(5L);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(root));
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any())).thenAnswer(call -> {
            modelFailures.remember(new PinnedRunFailed(5L, FailureKind.QUOTA));
            return TurnOutcome.DONE;
        });

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.SEARCH).reasonCode()).isEqualTo("MODEL_QUOTA_EXHAUSTED");
        verify(chat, times(QualityFeature.values().length - 2)).startEmpty(any(), eq(PROFILE));
    }


    @ParameterizedTest(name = "모델 고정 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("실행의 오류 코드가 한도면 연결이 끊겼어도 ENVIRONMENT 로 덮지 않고 MODEL_QUOTA_EXHAUSTED 로 남긴다")
    void quotaErrorCodeSurvivesDisconnection(boolean pinned) {
        when(connection.atEnd(PROFILE)).thenReturn(false);
        if (pinned) {
            pinnedTo(null);
        }
        TurnObservation turn = new TurnObservation("", "FAILED", "MODEL_QUOTA_EXHAUSTED", List.of(), List.of(), List.of(), false);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(turn), 0, false, null, null, false));

        assertThat(run().get(QualityFeature.SEARCH).reasonCode()).isEqualTo("MODEL_QUOTA_EXHAUSTED");
    }


    @Test
    @DisplayName("그림 서비스의 한도는 연결이 끊겼어도 IMAGE_QUOTA_EXHAUSTED 로 남고 한도가 아닌 실패는 ENVIRONMENT 다")
    void imageQuotaSurvivesDisconnection() {
        when(connection.atEnd(PROFILE)).thenReturn(false);
        TurnObservation turn = new TurnObservation("못 그렸다", "SUCCEEDED", null,
            List.of(new ToolObservation("image_generate", true, "QUOTA_EXHAUSTED")), List.of(), List.of(), false);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenReturn(new CheckObservation(List.of(turn), 0, false, null, null, false));

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.IMAGE).reasonCode()).isEqualTo("IMAGE_QUOTA_EXHAUSTED");
        assertThat(results.get(QualityFeature.SEARCH).reasonCode()).isEqualTo("ENVIRONMENT");
    }


    @Test
    @DisplayName("ChatGPT 가 아닌 모델로 정한 확인은 그림 문항을 보내지 않고 SKIPPED 와 까닭을 남긴다")
    void imageIsSkippedOnAnotherProvider() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);

        FeatureResult image = run().get(QualityFeature.IMAGE);

        assertThat(image.status()).isEqualTo(FeatureStatus.SKIPPED);
        assertThat(image.reasonCode()).isEqualTo("IMAGE_USES_OTHER_PROVIDER");
        verify(driver, never()).send(any(), any(), eq(DeployCheckItems.IMAGE_PROMPT), anyList(), any());
    }


    @Test
    @DisplayName("모델을 정하지 않은 확인은 그림 문항을 보낸다")
    void imageRunsWithoutChosenModel() {
        when(connection.atEnd(PROFILE)).thenReturn(true);

        assertThat(run().get(QualityFeature.IMAGE).reasonCode()).isEqualTo("NO_IMAGE");
        verify(driver).send(any(), eq(CONVERSATION), eq(DeployCheckItems.IMAGE_PROMPT), anyList(), any());
    }


    @Test
    @DisplayName("ChatGPT 구독의 모델로 정한 확인은 그림 문항을 보낸다")
    void imageRunsOnItsOwnProvider() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);
        when(models.resolve(any(), any())).thenReturn(new CheckModel(ModelChoice.of("openai-codex", "chatgpt-model", "low"), null));

        assertThat(run().get(QualityFeature.IMAGE).status()).isNotEqualTo(FeatureStatus.SKIPPED);
        verify(driver).send(any(), eq(CONVERSATION), eq(DeployCheckItems.IMAGE_PROMPT), anyList(), any());
    }


    @Test
    @DisplayName("같은 평가 비서의 다른 실행이 한도로 실패해도 이 기능의 까닭은 바뀌지 않는다")
    void otherExecutionsFailureIsIgnored() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);
        AgentExecution root = mock(AgentExecution.class);
        when(root.id()).thenReturn(5L);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(root));
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any())).thenAnswer(call -> {
            modelFailures.remember(new PinnedRunFailed(6L, FailureKind.QUOTA));
            return TurnOutcome.DONE;
        });

        assertThat(run().get(QualityFeature.SEARCH).reasonCode()).isEqualTo("NO_SEARCH");
    }


    @Test
    @DisplayName("예약 발화의 실행이 사용 한도로 실패했으면 TASK_NOT_SUCCEEDED 가 아니라 MODEL_QUOTA_EXHAUSTED 다")
    void taskFireQuotaIsVisible() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        Task task = mock(Task.class);
        when(task.publicId()).thenReturn(UUID.randomUUID());
        when(tasks.createForEvaluation(any(), any())).thenReturn(new TaskDetail(task, null));
        TaskRun fired = mock(TaskRun.class);
        when(fired.status()).thenReturn(TaskRunStatus.FAILED);
        when(fired.executionId()).thenReturn(901L);
        when(tasks.runs(any(), any(), anyInt())).thenReturn(List.of(new TaskRunDetail(fired, null)));
        when(driver.waitUntil(any(), any())).thenReturn(true);
        when(observer.errorCodeOf(901L)).thenReturn("MODEL_QUOTA_EXHAUSTED");

        assertThat(run().get(QualityFeature.TASK_FIRE).reasonCode()).isEqualTo("MODEL_QUOTA_EXHAUSTED");
    }


    @ParameterizedTest(name = "멈춤 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("마감을 넘긴 위임은 열린 일을 멈추고 끝난 것을 본 뒤 고정을 풀고, 끝나지 않으면 고정을 남긴다")
    void lateDelegationStopsBeforeRelease(boolean stopped) {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);
        Agent delegate = mock(Agent.class);
        when(evaluationUsers.delegateAgent(any())).thenReturn(Optional.of(delegate));
        when(driver.waitUntil(any(), any())).thenReturn(false);
        when(observer.observe(any(), eq(CONVERSATION), eq(true))).thenReturn(new CheckObservation(List.of(), 0, false, null, null, true));
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false);
        when(driver.awaitStopped(CONVERSATION)).thenAnswer(call -> {
            assertThat(pinned).containsEntry(CONVERSATION, CLAUDE);
            return stopped;
        });

        Map<QualityFeature, FeatureResult> results = run();

        assertThat(results.get(QualityFeature.DELEGATION).status()).isEqualTo(FeatureStatus.TIMED_OUT);
        InOrder order = inOrder(cards, driver);
        order.verify(cards).stopOpenWork(any(), eq(CONVERSATION));
        order.verify(driver).stopConversation(any(), eq(CONVERSATION));
        order.verify(driver).awaitStopped(CONVERSATION);
        assertThat(pinned.containsKey(CONVERSATION)).isEqualTo(!stopped);
        verify(sessions, times(stopped ? 0 : QualityFeature.values().length - 2)).deleteAfter(eq(CONVERSATION), any());
    }


    @Test
    @DisplayName("기능이 연 대화는 비운 뒤 지울 때를 적고, 비우지 못한 대화는 줄을 남긴 채 지울 때만 적어 하루 정리가 다시 비우게 한다")
    void uncleanedConversationKeepsItsLine() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        when(cleaner.forgetCaptured(any(), eq(CONVERSATION))).thenReturn(false);

        run();

        verify(sessions, never()).cleaned(eq(CONVERSATION), any(), any());
        verify(sessions, atLeastOnce()).deleteAfter(eq(CONVERSATION), argThat(at -> at.isAfter(Instant.now().plus(Duration.ofDays(29)))));
        verify(cleaner, never()).dropConversation(any(), any());
        assertThat(pinned).containsKey(CONVERSATION);
    }


    @Test
    @DisplayName("예약 발화는 작업을 만든 바로 뒤 그 번호를 기본 대화의 줄에 적고, 끝나면 그 발화가 만든 것만 비운다")
    void taskFireRecordsAndCleansItsOwnTask() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        UUID taskId = UUID.randomUUID();
        Task task = mock(Task.class);
        when(task.publicId()).thenReturn(taskId);
        when(tasks.createForEvaluation(any(), any())).thenReturn(new TaskDetail(task, null));

        run();

        InOrder order = inOrder(sessions, tasks, cleaner);
        order.verify(sessions).hold(eq(ROOM), eq(OWNER), any(), any());
        order.verify(tasks).createForEvaluation(any(), any());
        order.verify(sessions).made(ROOM, OWNER, new MadeThing(DeployCheckCleaner.FIRED_TASK, taskId.toString()));
        order.verify(cleaner).cleanFired(any(), eq(ROOM), eq(List.of(taskId)));
        order.verify(sessions).cleaned(eq(ROOM), eq(OWNER), any());
        verify(cleaner, never()).forgetCaptured(any(), eq(ROOM));
    }


    @Test
    @DisplayName("예약 발화가 남긴 것을 비우지 못하거나 비우다 예외가 나도 기본 대화의 모델 고정은 풀고 줄은 남긴다")
    void failedRoomCleanupStillUnpins() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        pinnedTo(null);
        servedBy(new ServedModel(CLAUDE.provider(), CLAUDE.model(), "low"));
        when(cleaner.cleanFired(any(), eq(ROOM), any())).thenReturn(false).thenThrow(new IllegalStateException("cannot clean"));

        run();
        assertThat(pinned).doesNotContainKey(ROOM);
        runner.run(RUN, 7L);

        assertThat(pinned).doesNotContainKey(ROOM);
        verify(sessions, times(2)).unpin(ROOM, OWNER);
        verify(sessions, never()).cleaned(eq(ROOM), any(), any());
    }


    @Test
    @DisplayName("모델을 정하지 않은 확인은 남은 일을 새로 멈추지 않는다")
    void unchosenModelDoesNotStopWork() {
        when(connection.atEnd(PROFILE)).thenReturn(true);
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false);

        run();

        verifyNoInteractions(cards);
        verify(driver, never()).awaitStopped(any());
    }


    private void pinnedTo(CheckReason blocked) {
        when(models.resolve(any(), any())).thenReturn(new CheckModel(CLAUDE, blocked));
    }


    private void servedBy(ServedModel model) {
        when(observer.servedModels(any())).thenReturn(List.of(model));
    }


    private Map<QualityFeature, FeatureResult> run() {
        runner.run(RUN, 7L);
        ArgumentCaptor<FeatureResult> recorded = ArgumentCaptor.forClass(FeatureResult.class);
        verify(runs, atLeastOnce()).record(eq(RUN), recorded.capture(), anyInt());
        verify(runs).finish(RUN);
        return recorded.getAllValues().stream().collect(Collectors.toMap(FeatureResult::feature, Function.identity()));
    }
}
