package com.bifos.assistant.task;

import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.testsupport.ConversationTierChoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.user.infra.repository.InstallationSettingRepository;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient.HermesSkill;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.application.NotificationReleaser;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.mcp.tool.conversation.application.port.UserTaskRuns;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.SmallExecutionLimit;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.TurnSlot;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 시작 단계가 {@code QUEUED} 발화를 작업 주인의 기본 대화 turn 으로 여는지 실제 DB 와 가짜 Hermes 로 본다. 규칙은
 * {@code docs/features/proactive/schedule/flow.md} 의 「시작」 과 「알림(예약 작업)」 이다.
 *
 * <p>사용자 실행 한도를 2 로 두고, 자리를 채울 때는 그 사용자의 turn 자리 둘을 먼저 얻어 둔다. 시각은 검사가
 * {@link TaskRunStarter#startQueued} 에 넘기는 값이 정한다. turn 은 가상 스레드에서 돌므로 발화 줄이 끝날 때까지 기다린다.
 *
 * <p>CHECK 발화는 살펴보기 turn 을 돌린다. 시험 프로필의 살펴보기 시간 상한(500ms)은 느린 러너에서 turn 이 끝나기 전에 닿으므로
 * 다른 살펴보기 검사처럼 Hermes 실행 한도와 함께 올린다.
 */
@BackendIntegrationTest
@SmallExecutionLimit
@LongProactiveCheckTimeouts
class TaskRunStarterTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final Instant NOW = Instant.parse("2026-11-01T00:01:00Z");
    private static final Instant SCHEDULED = Instant.parse("2026-11-01T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String TITLE = "매달 정리";
    private static final String INSTRUCTION = "지난달 기록을 보고 정리해 줘";

    /** 답 조각은 이 검사가 보지 않는다. 실제 스트림 주소로 연결하지 않게 대역으로 둔다. */
    @Autowired
    DailyQuotaService quotas;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesSkillClient skillClient;

    /** 시작 단계가 대화를 만드는 사이에 다른 트랜잭션을 끼워 넣는다. 끼우지 않은 검사에서는 실제 메서드가 그대로 돈다. */
    @Autowired
    ChatService chat;

    @Autowired
    ModelSettingStore modelSettings;

    @Autowired
    InstallationSettingRepository installationSettings;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    TaskService service;

    @Autowired
    TestPrimaryAgents primaries;

    /** 맡길 스킬 목록을 테스트가 정한다. Hermes 대시보드를 부르지 않는다. */
    @Autowired
    SkillService skillService;

    @Autowired
    UserExecutionLimiter limiter;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ConversationWriter conversationWriter;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    NotificationReleaser notificationReleaser;

    @Autowired
    TestClock clock;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    SessionOwnerResolver owners;

    @Autowired
    DeployIntake deployIntake;

    @Autowired
    UserTaskRuns userTasks;

    @Autowired
    JdbcTemplate jdbc;

    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdChecks = new ArrayList<>();
    private final List<TurnSlot> heldSlots = new ArrayList<>();


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willReturn(HermesRunResult.of(
            "run-task", "session", "completed", "정리한 답", "model", "provider", TokenUsage.empty()));
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "fos-assistant"));
        when(skillClient.list(anyString())).thenReturn(List.of(new HermesSkill("proactive-check", "살펴보기", true)));
        cleanTasks();
    }


    @AfterEach
    void tearDown() {
        heldSlots.forEach(TurnSlot::release);
        heldSlots.clear();
        awaitNoRunning();
        cleanTasks();
        ConversationTierChoice.clear(installationSettings, new TransactionTemplate(transactionManager));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> createdUsers.forEach(notifications::deleteAllOfUser));
        createdUsers.clear();
    }


    @Test
    @DisplayName("주인의 하루 한도가 다했고 넘길 구독이 없으면 예약 작업은 쓰기 판단도 하지 않고 대화에 아무것도 남기지 않은 채 새 까닭으로 건너뛰며, 한도가 채워져도 다시 열지 않는다")
    void skipsWhenSharedQuotaIsExhausted() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        quotas.changeLimit(fixture.owner().id(), 0L);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        assertQuotaSkipped(fixture, awaitFinished(run));
        quotas.changeLimit(fixture.owner().id(), null);
        assertThat(starter.startQueued(NOW.plusSeconds(60))).as("다시 열지 않는다").isZero();
    }


    @Test
    @DisplayName("한 사용자의 예약 작업 여럿이 하루 한도로 건너뛰어도 알림은 까닭과 다시 되는 때를 적은 하나이고, 알림을 끈 작업은 그 하나로 세지 않는다")
    void announcesOneQuotaSkipForManyTasks() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        Long owner = fixture.owner().id();
        quotas.changeLimit(owner, 0L);
        List<TaskRun> queued = new ArrayList<>(List.of(queued(fixture, SCHEDULED, NOW)));
        for (NotifyPolicy policy : List.of(NotifyPolicy.ON_FAILURE, NotifyPolicy.ALWAYS)) {
            Task other = Task.create(owner, fixture.task().agentId(), policy.name(), INSTRUCTION, ConversationMode.NEW_PER_RUN, policy);
            other.reschedule(TriggerType.CRON, "0 9 1 * *", null, SCHEDULED);
            other.changeMissedPolicy(MissedPolicy.RUN_ONCE);
            queued.add(runs.save(TaskRun.queued(tasks.save(other).id(), owner, SCHEDULED, NOW)));
        }

        for (TaskRun run : queued) {
            // 한 사용자의 발화는 하나씩 연다. 앞 발화가 자리를 놓기 전의 tick 은 열지 않으므로 열릴 때까지 돌린다
            long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
            while (runs.findById(run.id()).orElseThrow().status() == TaskRunStatus.QUEUED && System.nanoTime() < deadline) {
                starter.startQueued(NOW);
                pause();
            }
            assertThat(awaitFinished(run).reason()).isEqualTo(TaskRunReason.SHARED_QUOTA_EXHAUSTED);
        }

        assertThat(notificationsOf(owner)).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SKIPPED);
            // 앞 발화가 자리를 놓는 순간에 따라 뒤 작업이 먼저 열리기도 한다. 알림을 끈 작업의 이름만 아니면 된다
            assertThat(notification.title()).isIn(
                "「" + NotifyPolicy.ON_FAILURE.name() + "」 실행을 건너뛰었어요", "「" + NotifyPolicy.ALWAYS.name() + "」 실행을 건너뛰었어요");
            assertThat(notification.body()).contains("공용 사용량을 다 썼어요", "한국 시간 0시부터");
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.TASK);
        });
    }


    @Test
    @DisplayName("주인의 하루 한도가 다했으면 예약 작업의 스킬 맡기기도 질문을 남기지 않고 새 까닭으로 건너뛴다")
    void skipsDelegatedSkillWhenSharedQuotaIsExhausted() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        Agent career = agents.save(Agent.of(
            "career-" + UUID.randomUUID().toString().substring(0, 8), "한도 커리어", "career-profile-" + UUID.randomUUID(),
            "http://agent-runtime.test/p/career", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            fixture.owner().id()));
        doReturn(new SkillList(List.of(new SkillListItem("position-recommender", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && career.code().equals(agent.code())));
        withInstruction(fixture, "/한도 커리어 · position-recommender 이번 주 공고");
        quotas.changeLimit(fixture.owner().id(), 0L);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        assertQuotaSkipped(fixture, awaitFinished(run));
        assertThat(notificationsOf(fixture.owner().id())).as("알림을 끈 작업").isEmpty();
    }


    @Test
    @DisplayName("주인의 하루 한도가 다했으면 매일 깨우기는 새 까닭으로 건너뛴 살펴보기를 남기고 발화도 같은 까닭으로 닫는다")
    void skipsCheckWhenSharedQuotaIsExhausted() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.NEVER);
        Task checkTask = Task.check(fixture.owner().id(), fixture.task().agentId(), "매일 먼저 살펴보기");
        checkTask.reschedule(TriggerType.CRON, "0 9 * * *", null, SCHEDULED);
        checkTask.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(checkTask);
        TaskRun run = runs.save(TaskRun.queued(checkTask.id(), fixture.owner().id(), SCHEDULED, NOW));
        quotas.changeLimit(fixture.owner().id(), 0L);

        starter.startQueued(NOW);
        TaskRun linked = awaitCheckLinked(run);
        createdChecks.add(linked.proactiveCheckId());
        starter.startQueued(NOW.plusSeconds(1));

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.SHARED_QUOTA_EXHAUSTED);
        assertThat(checks.findById(linked.proactiveCheckId()).orElseThrow().skippedReason()).isEqualTo(CheckSkippedReason.SHARED_QUOTA_EXHAUSTED);
        assertThat(notificationsOf(fixture.owner().id())).as("매일 깨우기는 알리지 않는다").isEmpty();
        assertThat(stub().received()).isEmpty();
    }


    private void assertQuotaSkipped(Fixture fixture, TaskRun finished) {
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.SHARED_QUOTA_EXHAUSTED);
        assertThat(finished.conversationId()).as("대화에 남긴 것이 없다").isNull();
        assertThat(conversations.findAll().stream().filter(conversation -> conversation.userId().equals(fixture.owner().id())))
            .allSatisfy(conversation -> assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).as("건너뛰었다는 알림 줄 말고 남은 글")
                .allMatch(message -> message.notificationId() != null));
        assertThat(executions.findAll()).noneMatch(execution -> execution.userId().equals(fixture.owner().id()));
        assertThat(stub().received()).isEmpty();
        assertThat(stub().judged()).as("시킨 쓰기 판단").isEmpty();
    }


    @Test
    @DisplayName("종료일까지의 마지막 실행은 시작 알림 줄이 다음에는 하지 않는다고 알리고, 끝난 뒤의 지금 실행은 보통 시작 줄이다")
    void tellsLastRunBeforeEndDate() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.repeatUntil("0 9 * * *", LocalDate.parse("2026-11-01"), SCHEDULED);
        task.advance(SCHEDULED, null);
        tasks.save(task);

        TaskRun last = queued(fixture, SCHEDULED, NOW);
        starter.startQueued(NOW);
        TaskRun finished = awaitFinished(last);
        TaskRun pressed = queued(fixture, NOW, NOW);
        starter.startQueued(NOW);
        awaitFinished(pressed);

        assertThat(messages.findByConversationIdOrderByIdAsc(finished.conversationId()))
            .filteredOn(message -> message.role() == MessageRole.SYSTEM)
            .extracting(ChatMessage::content)
            .containsExactly("예약 작업 「" + TITLE + "」 의 마지막 실행을 시작했어요. 11월 1일까지라 다음에는 하지 않아요", "예약 작업 「" + TITLE + "」 을 시작했어요");
    }


    @Test
    @DisplayName("QUEUED 를 열면 주인의 기본 대화에 알림 줄, 지시, 답이 남고 SUCCEEDED 와 실행 번호가 적히며 ALWAYS 면 TASK_SUCCEEDED 하나다")
    void opensQueuedRunInRoomAndNotifiesSuccess() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        int started = starter.startQueued(NOW);

        assertThat(started).as("연 줄 수").isEqualTo(1);
        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.executionId()).as("루트 실행 번호").isNotNull();
        assertThat(finished.startedAt()).isEqualTo(NOW);
        assertThat(finished.finishedAt()).isNotNull();
        Conversation conversation = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(conversation.purpose()).as("기본 대화").isEqualTo(ConversationPurpose.ROOM);
        assertThat(conversation.taskId()).as("대화의 작업").isNull();
        assertThat(conversationsOf(fixture.task())).as("작업의 대화").isEmpty();
        assertThat(conversation.autoTurnCount()).as("자동 turn 수").isZero();
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history)
            .extracting(ChatMessage::role)
            .containsExactly(MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT);
        assertThat(history)
            .extracting(ChatMessage::content)
            .containsExactly("예약 작업 「" + TITLE + "」 을 시작했어요", INSTRUCTION, "정리한 답");
        assertThat(stub().received().getLast().instructions())
            .as("Hermes 에 간 지시")
            .contains(TurnIntent.SCHEDULED_INSTRUCTION)
            .as("시킨 쓰기가 없으면 보기만 하는 기준 그대로다")
            .contains(UnattendedInstructions.SECTION)
            .doesNotContain("지시가 시켜서 묻지 않고 하는 일")
            .as("서비스 개념 목록(스펙 service-concepts REQ1)")
            .contains("# 이 서비스의 기능", "/tasks/new");
        assertThat(stub().judged()).as("시킨 쓰기 판단").isEmpty();
        assertThat(notificationsOf(fixture.owner().id())).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SUCCEEDED);
            assertThat(notification.title()).isEqualTo("「" + TITLE + "」 실행을 마쳤어요");
            assertThat(notification.body()).isEmpty();
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.CONVERSATION);
            assertThat(notification.targetPublicId()).isEqualTo(conversation.publicId());
        });
    }


    @Test
    @DisplayName("사람의 예약 작업은 공용으로, 품질 평가로 표시한 예약 작업은 평가로 실행을 적어 하루 한도에서 뺀다")
    void recordsQuotaScopeOfScheduledTurn() {
        Fixture own = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun ownRun = queued(own, SCHEDULED, NOW);
        starter.startQueued(NOW);
        assertThat(executions.findById(awaitFinished(ownRun).executionId()).orElseThrow().quotaScope()).isEqualTo(QuotaScope.SHARED);

        Fixture evaluation = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        newUserTransaction().executeWithoutResult(status -> tasks.markEvaluation(evaluation.task().id()));
        TaskRun evaluationRun = queued(evaluation, SCHEDULED, NOW);
        starter.startQueued(NOW);
        assertThat(executions.findById(awaitFinished(evaluationRun).executionId()).orElseThrow().quotaScope()).isEqualTo(QuotaScope.EVALUATION);
    }


    @Test
    @DisplayName("배포로 받지 않는 동안에는 QUEUED 줄을 열지 않고 두었다가, 풀린 뒤 시작 시한 안이면 연다(무중단 배포 스펙 REQ2)")
    void defersQueuedRunWhileDeployPaused() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        Long pauseId = deployIntake.pause(false).pauseId();

        assertThat(starter.startQueued(NOW)).as("받지 않는 동안 연 줄 수").isZero();
        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.QUEUED);

        deployIntake.release(pauseId);
        assertThat(starter.startQueued(NOW)).as("풀린 뒤 연 줄 수").isEqualTo(1);
        assertThat(awaitFinished(run).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("예약 작업 turn 은 도는 동안 이미 사람이 없는 실행이고 사용자가 등록한 예약 작업으로도 알아본다. 플러그인이 만든 작업은 아니다")
    void scheduledTurnIsUnattendedWhileRunning() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        List<Boolean> seen = new ArrayList<>();
        stub().willAnswer(command -> {
            // 도구 호출은 Hermes 가 도는 동안 온다. 끝나기 전에 task_run 에 실행 번호가 적혀 있어야 사용자의 작업인지 알고, 할 일에 시작 글도 붙인다.
            AgentExecution running = executions.findAll().stream()
                .filter(execution -> execution.userId().equals(fixture.owner().id()))
                .filter(execution -> execution.status() == ExecutionStatus.RUNNING)
                .findFirst()
                .orElseThrow();
            seen.add(owners.unattendedTree(running));
            seen.add(running.id().equals(runs.findById(run.id()).orElseThrow().executionId()));
            seen.add(userTasks.startedByUserTask(running.id()));
            jdbc.update("UPDATE task SET connector_id = 'sample', connector_task_key = 'weekly' WHERE id = ?", fixture.task().id());
            seen.add(userTasks.startedByUserTask(running.id()));
            jdbc.update("UPDATE task SET connector_id = NULL, connector_task_key = NULL WHERE id = ?", fixture.task().id());
            return HermesRunResult.of("run-task", "session", "completed", "정리한 답", "model", "provider", TokenUsage.empty());
        });

        starter.startQueued(NOW);

        assertThat(awaitFinished(run).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(seen).as("사람 없음, 적힌 실행 번호, 사용자의 작업, 플러그인의 작업").containsExactly(true, true, true, false);
    }


    @Test
    @DisplayName("지시가 「/에이전트 이름 · 스킬」 이면 대화 turn 없이 그 에이전트를 사람이 없는 실행으로 그 스킬로 돌려 발화를 닫고, 없는 에이전트면 FAILED 다")
    void delegatedSkillInstructionRunsThatAgent() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        Agent career = agents.save(Agent.of(
            "career-" + UUID.randomUUID().toString().substring(0, 8), "커리어", "career-profile-" + UUID.randomUUID(),
            "http://agent-runtime.test/p/career", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            fixture.owner().id()));
        doReturn(new SkillList(List.of(new SkillListItem("position-recommender", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService)
            .commandList(argThat(agent -> agent != null && career.code().equals(agent.code())));
        withInstruction(fixture, "/커리어 · position-recommender 이번 주 공고");
        chooseTier(fixture, ModelTier.INSTANT);
        List<Boolean> unattended = new ArrayList<>();
        stub().willAnswer(command -> {
            executions.findAll().stream()
                .filter(execution -> execution.status() == ExecutionStatus.RUNNING)
                .filter(execution -> career.id().equals(execution.agentId()))
                .findFirst()
                .ifPresent(running -> unattended.add(owners.unattendedTree(running)));
            return HermesRunResult.of("run-career", "session", "completed", "공고 셋", "model", "provider", TokenUsage.empty());
        });
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        AgentExecution delegated = executions.findById(finished.executionId()).orElseThrow();
        assertThat(delegated.agentId()).isEqualTo(career.id());
        assertThat(delegated.parentExecutionId()).isNull();
        assertThat(delegated.delegationKey()).isNotNull();
        assertThat(delegated.modelTier()).as("맡긴 실행이 쓴 작업의 모델 단계").isEqualTo(ModelTier.INSTANT.name());
        assertThat(unattended).as("도는 동안 사람이 없는 실행").containsExactly(true);
        assertThat(stub().received()).first().satisfies(command -> {
            assertThat(command.profileName()).isEqualTo(career.hermesProfile());
            assertThat(command.input()).contains("skill_view(name=\"position-recommender\")", "이번 주 공고");
        });
        assertThat(messages.findByConversationIdOrderByIdAsc(finished.conversationId()))
            .extracting(ChatMessage::content)
            .startsWith("예약 작업 「" + TITLE + "」 을 시작했어요", "/커리어 · position-recommender 이번 주 공고");

        withInstruction(fixture, "/없는 담당 · position-recommender");
        Instant next = Instant.parse("2026-12-01T00:00:00Z");
        TaskRun missing = queued(fixture, next, next);
        starter.startQueued(next);
        TaskRun failed = awaitFinished(missing);
        assertThat(failed.status()).isEqualTo(TaskRunStatus.FAILED);
        assertThat(failed.conversationId()).as("시작 알림 줄을 남기기 전에 실패한 스킬 예약의 대화").isNull();
    }


    @Test
    @DisplayName("예약 작업의 스킬이 압축 중 질문을 남기면 새 세션을 보존하고 발화를 닫아 질문 알림만 보낸다")
    void delegatedSkillClosesWithQuestionNotice() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        Agent career = agents.save(Agent.of(
            "career-ask", "질문하는 커리어", "career-ask-profile", "http://agent-runtime.test/p/career",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, fixture.owner().id()));
        doReturn(new SkillList(List.of(new SkillListItem("position-recommender", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && career.code().equals(agent.code())));
        withInstruction(fixture, "/질문하는 커리어 · position-recommender 이번 주 공고");
        stub().willAnswer(command -> {
            AgentExecution running = executions.findAll().stream()
                .filter(execution -> execution.status() == ExecutionStatus.RUNNING && career.id().equals(execution.agentId()))
                .findFirst().orElseThrow();
            AskContent question = AskContent.of(List.of(new AskContent.Question(
                "근무 지역", "어느 지역 공고를 볼까요?", "공고를 볼 지역이 없어요", false, List.of(), null)));
            assertThat(askOpening.ask(running.userId(), running.id(), question)).isEqualTo(AskOutcome.OPENED);
            return HermesRunResult.of("run-career-ask", "compressed-scheduled-skill", "completed", "질문의 중간 결과", "model", "provider", TokenUsage.empty());
        });
        TaskRun queued = queued(fixture, SCHEDULED, NOW);
        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(queued);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        AgentExecution child = executions.findById(finished.executionId()).orElseThrow();
        assertThat(child.runtimeSessionId()).isEqualTo("compressed-scheduled-skill");
        assertThat(child.hermesSessionId()).isNotEqualTo(child.runtimeSessionId());
        assertThat(subtasks.findById(child.subtaskId()).orElseThrow().promoted()).isTrue();
        assertThat(messages.findByConversationIdOrderByIdAsc(finished.conversationId())).extracting(ChatMessage::content)
            .contains("맡긴 일이 질문을 남겼어요").doesNotContain("질문의 중간 결과");
        assertThat(notificationsOf(fixture.owner().id())).extracting(notification -> notification.kind())
            .containsExactly(NotificationKind.DELEGATED_QUESTION);
    }


    @Test
    @DisplayName("알림이 ON_FAILURE 면 성공한 발화를 알리지 않는다")
    void doesNotNotifySuccessOnFailureOnly() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ON_FAILURE);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        assertThat(awaitFinished(run).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(notificationsOf(fixture.owner().id())).isEmpty();
    }


    @Test
    @DisplayName("자리를 얻지 못하고 시작 시간을 넘긴 발화는 BUSY 로 알리고, 줄의 대화는 지우지만 기본 대화는 남는다")
    void staysQueuedWhileUserBusyThenSkipsAfterTimeout() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        fillSlots(fixture.owner());

        int first = starter.startQueued(NOW);
        int second = starter.startQueued(NOW.plus(Duration.ofMinutes(5)));

        assertThat(first + second).as("연 줄 수").isZero();
        TaskRun waiting = runs.findById(run.id()).orElseThrow();
        assertThat(waiting.status()).isEqualTo(TaskRunStatus.QUEUED);
        assertThat(waiting.conversationId()).as("줄에 남은 기본 대화").isNotNull();
        assertThat(conversationsOf(fixture.task())).as("작업의 대화").isEmpty();
        assertThat(stub().received()).as("Hermes 제출").isEmpty();

        starter.startQueued(NOW.plus(Duration.ofMinutes(10)));

        TaskRun skipped = runs.findById(run.id()).orElseThrow();
        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.BUSY);
        assertThat(skipped.conversationId()).isNull();
        assertThat(conversations.findById(waiting.conversationId())).as("기본 대화").isPresent();
        assertThat(stub().received()).isEmpty();
        assertThat(notificationsOf(fixture.owner().id())).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SKIPPED);
            assertThat(notification.body()).isEqualTo("다른 대화가 오래 돌고 있어 시작하지 못했어요");
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.TASK);
            assertThat(notification.targetPublicId()).isEqualTo(fixture.task().publicId());
        });
    }


    @Test
    @DisplayName("기다리는 동안 작업을 멈추면 PAUSED 로 건너뛰고 기본 대화는 그대로다")
    void skipsWaitingRunWhenTaskPausedAndKeepsRoom() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        fillSlots(fixture.owner());
        starter.startQueued(NOW);
        Long conversationId = runs.findById(run.id()).orElseThrow().conversationId();
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.pause();
        tasks.save(task);
        heldSlots.forEach(TurnSlot::release);
        heldSlots.clear();

        starter.startQueued(NOW.plusSeconds(30));

        TaskRun skipped = runs.findById(run.id()).orElseThrow();
        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.PAUSED);
        assertThat(skipped.conversationId()).isNull();
        assertThat(conversations.findById(conversationId)).as("기본 대화").isPresent();
    }


    @Test
    @DisplayName("배포 전에 줄이 미리 만든 빈 작업 대화는 지우고 기본 대화에서 돈다")
    void discardsEmptyTaskConversationMadeBeforeDeploy() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        Long old = oldTaskConversation(fixture, run);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.conversationId()).isNotEqualTo(old);
        assertThat(conversations.findById(finished.conversationId()).orElseThrow().purpose())
            .isEqualTo(ConversationPurpose.ROOM);
        assertThat(conversations.findById(old)).as("빈 옛 작업 대화").isEmpty();
    }


    @Test
    @DisplayName("메시지가 있는 옛 작업 대화는 발화가 기본 대화로 옮겨 가도 지우지 않는다")
    void keepsOldTaskConversationWithMessages() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        Long old = oldTaskConversation(fixture, run);
        messages.save(ChatMessage.fromUser(old, fixture.owner().id(), "남겨 둔 메시지", NOW));

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.conversationId()).isNotEqualTo(old);
        assertThat(conversations.findById(old)).isPresent();
        assertThat(messages.findByConversationIdOrderByIdAsc(old)).hasSize(1);
    }


    @Test
    @DisplayName("작업의 에이전트가 전문 에이전트여도, 그 에이전트를 지워도 기본 비서의 기본 대화에서 돈다")
    void runsSpecialistTaskWithPrimaryInRoom() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.NEVER);
        String code = "specialist-" + UUID.randomUUID().toString().substring(0, 8);
        Agent specialist = agents.save(Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            fixture.owner().id()));
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.edit(specialist.id(), task.title(), task.instruction(), task.conversationMode(), task.notifyPolicy());
        tasks.save(task);
        TaskRun first = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(first);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        Conversation room = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(room.purpose()).isEqualTo(ConversationPurpose.ROOM);
        assertThat(room.agentId()).as("기본 대화의 에이전트").isEqualTo(fixture.task().agentId());
        assertThat(executions.findById(finished.executionId()).orElseThrow().agentId())
            .as("루트 실행의 에이전트")
            .isEqualTo(fixture.task().agentId());

        specialist.markDeleted(NOW);
        agents.save(specialist);
        Instant nextMonth = Instant.parse("2026-12-01T00:00:00Z");
        TaskRun second = queued(fixture, nextMonth, nextMonth);
        starter.startQueued(nextMonth);
        TaskRun again = awaitFinished(second);
        assertThat(again.status()).as("지운 전문 에이전트의 작업").isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(again.conversationId()).isEqualTo(room.id());
    }


    @Test
    @DisplayName("QUEUED 로 기다리는 동안 줄의 기본 대화가 지워지면 새 기본 대화로 SUCCEEDED 가 되고 알림이 그 대화를 가리킨다")
    void opensInNewRoomWhenWaitingRoomDeleted() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        fillSlots(fixture.owner());
        starter.startQueued(NOW);
        Long deleted = runs.findById(run.id()).orElseThrow().conversationId();
        assertThat(deleted).as("기다리는 줄의 대화").isNotNull();
        assertThat(conversationWriter.deleteIfActive(deleted, fixture.owner().id(), NOW))
            .as("지운 대화 수")
            .isEqualTo(1);
        heldSlots.forEach(TurnSlot::release);
        heldSlots.clear();

        int started = starter.startQueued(NOW.plus(Duration.ofMinutes(1)));

        assertThat(started).as("연 줄 수").isEqualTo(1);
        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.conversationId()).as("새로 적은 대화").isNotNull().isNotEqualTo(deleted);
        Conversation conversation = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(conversation.purpose()).isEqualTo(ConversationPurpose.ROOM);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::role)
            .containsExactly(MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT);
        assertThat(notificationsOf(fixture.owner().id())).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SUCCEEDED);
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.CONVERSATION);
            assertThat(notification.targetPublicId()).isEqualTo(conversation.publicId());
        });
    }


    @Test
    @DisplayName("놓친 발화로 예정 시각보다 30분 늦게 만든 줄은 만든 때부터 재므로 바로 열린다")
    void opensRunCreatedLateForMissedSchedule() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        Instant createdLate = SCHEDULED.plus(Duration.ofMinutes(30));
        TaskRun run = queued(fixture, SCHEDULED, createdLate);

        int started = starter.startQueued(createdLate.plus(Duration.ofSeconds(30)));

        assertThat(started).isEqualTo(1);
        assertThat(awaitFinished(run).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(notificationsOf(fixture.owner().id())).as("NEVER 의 알림").isEmpty();
    }


    @Test
    @DisplayName("에이전트를 끄면 AGENT_UNAVAILABLE 로 건너뛰고 알린다")
    void skipsWhenAgentDisabled() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        Agent agent = agents.findById(fixture.task().agentId()).orElseThrow();
        agent.changeEnabled(false);
        agents.save(agent);

        starter.startQueued(NOW);

        TaskRun skipped = runs.findById(run.id()).orElseThrow();
        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.AGENT_UNAVAILABLE);
        assertThat(notificationsOf(fixture.owner().id()))
            .extracting(Notification::kind)
            .containsExactly(NotificationKind.TASK_SKIPPED);
        assertThat(conversationsOf(fixture.task())).as("작업의 대화").isEmpty();
    }


    @Test
    @DisplayName("주인을 허용 목록에서 끄면 OWNER_REVOKED 로 건너뛰고 알리지 않는다")
    void skipsWithoutNoticeWhenOwnerRevoked() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        AllowedPerson person = people
            .findByEmailAndEnabledTrue(AllowedPerson.normalizeEmail(fixture.owner().email()))
            .orElseThrow();
        person.disable();
        people.save(person);

        try {
            starter.startQueued(NOW);

            TaskRun skipped = runs.findById(run.id()).orElseThrow();
            assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
            assertThat(skipped.reason()).isEqualTo(TaskRunReason.OWNER_REVOKED);
            assertThat(notificationsOf(fixture.owner().id())).isEmpty();
        } finally {
            person.enable();
            people.save(person);
        }
    }


    @Test
    @DisplayName("멈춘 작업의 QUEUED 는 PAUSED 로 건너뛴다")
    void skipsQueuedRunOfPausedTask() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.pause();
        tasks.save(task);

        starter.startQueued(NOW);

        TaskRun skipped = runs.findById(run.id()).orElseThrow();
        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.PAUSED);
        assertThat(notificationsOf(fixture.owner().id())).isEmpty();
    }


    @Test
    @DisplayName("준비 뒤 시작 전에 멈춘 작업은 새 실행을 열지 않는다")
    void skipsWhenPausedAfterPreparation() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        doAnswer(invocation -> {
            newUserTransaction()
                .executeWithoutResult(status -> service.pause(
                    currentUser(fixture.owner()), fixture.task().publicId()));
            return invocation.callRealMethod();
        })
            .when(turns)
            .open(eq(fixture.owner().id()), anyLong());

        assertThat(starter.startQueued(NOW)).isZero();

        assertPausedWithoutSubmission(fixture, run);
    }


    @Test
    @DisplayName("준비 뒤 시작 전에 지운 작업도 새 실행을 열지 않는다")
    void skipsWhenArchivedAfterPreparation() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        doAnswer(invocation -> {
            newUserTransaction()
                .executeWithoutResult(status -> service.archive(
                    currentUser(fixture.owner()), fixture.task().publicId()));
            return invocation.callRealMethod();
        })
            .when(turns)
            .open(eq(fixture.owner().id()), anyLong());

        assertThat(starter.startQueued(NOW)).isZero();

        assertPausedWithoutSubmission(fixture, run);
    }


    @Test
    @DisplayName("멈추기가 커밋되기 전이면 시작 단계가 기다렸다가 멈춘 상태를 본다")
    void waitsForPauseCommitBeforeStarting() throws Exception {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch opened = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pause = executor.submit(() -> {
                assertThat(opened.await(10, TimeUnit.SECONDS)).isTrue();
                newUserTransaction().executeWithoutResult(status -> {
                    Task task = tasks.findByIdForUpdate(fixture.task().id()).orElseThrow();
                    task.pause();
                    tasks.flush();
                    locked.countDown();
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    }
                });
                return null;
            });
            doAnswer(invocation -> {
                opened.countDown();
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
            })
                .when(turns)
                .open(eq(fixture.owner().id()), anyLong());

            var start = executor.submit(() -> starter.startQueued(NOW));
            assertThat(start.get(10, TimeUnit.SECONDS)).isZero();
            pause.get(10, TimeUnit.SECONDS);
        }

        assertPausedWithoutSubmission(fixture, run);
    }


    private TransactionTemplate newUserTransaction() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transaction;
    }


    private static CurrentUser currentUser(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private void assertPausedWithoutSubmission(Fixture fixture, TaskRun run) {
        TaskRun skipped = awaitFinished(run);
        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.PAUSED);
        assertThat(stub().received()).isEmpty();

        ArgumentCaptor<Long> preparedConversation = ArgumentCaptor.forClass(Long.class);
        verify(turns).open(eq(fixture.owner().id()), preparedConversation.capture());
        Long conversationId = preparedConversation.getValue();
        assertThat(skipped.conversationId()).as("건너뛴 발화의 대화").isNull();
        assertThat(conversations.findById(conversationId)).as("기본 대화").isPresent();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .extracting(ChatMessage::role)
            .doesNotContain(MessageRole.USER);
        assertThat(turns.markOf(conversationId).running()).isFalse();
        assertThat(limiter.hasTurnRoom(fixture.owner().id())).isTrue();
        assertThat(notificationsOf(fixture.owner().id())).isEmpty();
    }


    @Test
    @DisplayName("Hermes 가 실패하면 FAILED 로 적고 그 대화를 가리키는 TASK_FAILED 를 알린다")
    void recordsFailureAndNotifies() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ON_FAILURE);
        TaskRun run = queued(fixture, SCHEDULED, NOW);
        stub().willFail(new ApiException(ErrorCode.HERMES_RUN_FAILED, "boom"));

        starter.startQueued(NOW);

        TaskRun failed = awaitFinished(run);
        assertThat(failed.status()).isEqualTo(TaskRunStatus.FAILED);
        assertThat(failed.reason()).isEqualTo(TaskRunReason.FAILED);
        assertThat(failed.executionId()).as("실패한 turn 의 루트 실행").isNotNull();
        Conversation conversation = conversations.findById(failed.conversationId()).orElseThrow();
        assertThat(notificationsOf(fixture.owner().id())).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_FAILED);
            assertThat(notification.title()).isEqualTo("「" + TITLE + "」 실행이 실패했어요");
            assertThat(notification.body()).isEqualTo("실행 중에 문제가 생겼어요");
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.CONVERSATION);
            assertThat(notification.targetPublicId()).isEqualTo(conversation.publicId());
        });
    }


    @Test
    @DisplayName("지시의 스킬을 몰라 시작 알림 줄을 남기기 전에 실패하면 TASK_FAILED 가 작업을 가리키고 기본 대화에 남은 것이 없다")
    void failureBeforeNoticePointsToTask() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ON_FAILURE);
        withInstruction(fixture, "/unknown-skill 오늘 정리");
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun failed = awaitFinished(run);
        assertThat(failed.status()).isEqualTo(TaskRunStatus.FAILED);
        assertThat(failed.conversationId()).as("발화의 대화").isNull();
        assertThat(stub().received()).as("Hermes 제출").isEmpty();
        assertThat(notificationsOf(fixture.owner().id())).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_FAILED);
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.TASK);
            assertThat(notification.targetPublicId()).isEqualTo(fixture.task().publicId());
        });
    }


    @Test
    @DisplayName("SINGLE 과 NEW_PER_RUN 작업이 모두 같은 기본 대화에 이어지고 작업에 대화를 적지 않는다")
    void everyRunContinuesInRoom() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.NEVER);
        TaskRun first = queued(fixture, SCHEDULED, NOW);
        starter.startQueued(NOW);
        Long room = awaitFinished(first).conversationId();
        Task other = Task.create(
            fixture.owner().id(), fixture.task().agentId(), "다른 작업", INSTRUCTION, ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        other.reschedule(TriggerType.CRON, "0 9 1 * *", null, Instant.parse("2026-12-01T00:00:00Z"));
        other.changeMissedPolicy(MissedPolicy.RUN_ONCE);
        tasks.save(other);

        Instant nextMonth = Instant.parse("2026-12-01T00:00:00Z");
        TaskRun second = queued(fixture, nextMonth, nextMonth);
        starter.startQueued(nextMonth);
        TaskRun finished = awaitFinished(second);
        TaskRun third = runs.save(TaskRun.queued(other.id(), fixture.owner().id(), nextMonth, nextMonth));
        starter.startQueued(nextMonth);
        TaskRun otherFinished = awaitFinished(third);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.conversationId()).as("두 번째 발화의 대화").isEqualTo(room);
        assertThat(otherFinished.conversationId()).as("NEW_PER_RUN 작업의 대화").isEqualTo(room);
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().conversationId()).as("작업에 적은 대화").isNull();
        assertThat(conversationsOf(fixture.task())).isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(room))
            .extracting(ChatMessage::role)
            .containsExactly(
                MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT,
                MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT,
                MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT);
    }


    @Test
    @DisplayName("CHECK 발화는 점검 대화에서 SCHEDULED 살펴보기를 열고 task_run에 점검과 루트 실행을 연결한다")
    void startsScheduledCheckAndRecoversItsResult() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.NEVER);
        Task checkTask = Task.check(fixture.owner().id(), fixture.task().agentId(), "매일 먼저 살펴보기");
        checkTask.reschedule(TriggerType.CRON, "0 9 * * *", null, SCHEDULED);
        checkTask.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(checkTask);
        TaskRun run = runs.save(TaskRun.queued(
            checkTask.id(), fixture.owner().id(), SCHEDULED, NOW));
        stub().willReturn(HermesRunResult.of(
            "run-check",
            "check-session",
            "completed",
            "<fos-check-result>{\"version\":1,\"outcome\":\"NOTHING_NEW\"}</fos-check-result>",
            "model",
            "provider",
            TokenUsage.empty()));

        assertThat(starter.startQueued(NOW)).isEqualTo(1);

        TaskRun linked = awaitCheckLinked(run);
        ProactiveCheck check = checks.findById(linked.proactiveCheckId()).orElseThrow();
        createdChecks.add(check.id());
        assertThat(check.trigger()).isEqualTo(CheckTrigger.SCHEDULED);
        assertThat(conversations.findById(check.conversationId()).orElseThrow().taskId())
            .isNull();
        assertThat(linked.conversationId()).isEqualTo(check.conversationId());
        assertThat(service.list(currentUser(fixture.owner())))
            .extracting(detail -> detail.task().id())
            .doesNotContain(checkTask.id());

        awaitCheckFinished(check);
        starter.startQueued(NOW.plusSeconds(1));

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        ProactiveCheck completed = checks.findById(check.id()).orElseThrow();
        assertThat(completed.rootExecutionId()).isNotNull();
        assertThat(finished.executionId()).isEqualTo(completed.rootExecutionId());
        assertThat(executions.countUnattendedIn(List.of(completed.rootExecutionId())))
            .as("매일 깨우기의 살펴보기 turn 은 사람이 없는 실행으로 적힌다")
            .isEqualTo(1);
    }


    @Test
    @DisplayName("INSTANT 를 고른 작업의 루트 실행은 그 단계로 돌고 기본 대화의 선택은 바뀌지 않는다")
    void usesTaskTierOnlyForThatTurn() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        chooseTier(fixture, ModelTier.INSTANT);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        Conversation conversation = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(conversation.modelSelectionMode()).as("대화의 선택 방식").isNull();
        assertThat(conversation.modelTier()).as("대화의 단계").isNull();
        assertThat(executions.findById(finished.executionId()).orElseThrow().modelTier())
            .as("루트 실행의 단계")
            .isEqualTo(ModelTier.INSTANT.name());
    }


    @Test
    @DisplayName("사용자가 기본 대화에서 고른 칸은 HIGH 를 고른 작업이 돌아도 그대로다")
    void keepsUserTierInRoom() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.NEVER);
        chooseTier(fixture, ModelTier.HIGH);
        TaskRun first = queued(fixture, SCHEDULED, NOW);
        starter.startQueued(NOW);
        Long conversationId = awaitFinished(first).conversationId();
        new TransactionTemplate(transactionManager)
            .executeWithoutResult(status -> assertThat(conversations.chooseModelIfActive(
                conversationId,
                fixture.owner().id(),
                ModelSelectionMode.TIER,
                ModelTier.INSTANT,
                null))
                    .as("사용자가 고른 칸")
                    .isEqualTo(1));

        Instant nextMonth = Instant.parse("2026-12-01T00:00:00Z");
        TaskRun second = queued(fixture, nextMonth, nextMonth);
        starter.startQueued(nextMonth);
        TaskRun finished = awaitFinished(second);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.conversationId()).as("두 번째 발화의 대화").isEqualTo(conversationId);
        Conversation conversation = conversations.findById(conversationId).orElseThrow();
        assertThat(conversation.modelSelectionMode()).as("대화의 선택 방식").isEqualTo(ModelSelectionMode.TIER);
        assertThat(conversation.modelTier()).as("대화의 단계").isEqualTo(ModelTier.INSTANT);
        assertThat(executions.findById(finished.executionId()).orElseThrow().modelTier())
            .as("루트 실행의 단계")
            .isEqualTo(ModelTier.HIGH.name());
    }


    @Test
    @DisplayName("단계가 빈 NEW_PER_RUN 작업의 발화 대화는 선택 방식이 비어 있다")
    void keepsSelectionEmptyWithoutTaskTier() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        Conversation conversation = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(conversation.modelSelectionMode()).as("대화의 선택 방식").isNull();
        assertThat(conversation.modelTier()).as("대화의 단계").isNull();
    }


    @Test
    @DisplayName("답 전체가 [SILENT] 인 발화는 NOTHING_TO_REPORT 로 끝나고 ALWAYS 여도 알리지 않으며 기본 대화를 숨기지 않는다")
    void finishesQuietlyWithoutHidingRoom() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        answerWith("  [SILENT]\n");
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.reason()).as("발화의 까닭").isEqualTo(TaskRunReason.NOTHING_TO_REPORT);
        assertThat(finished.executionId()).as("루트 실행 번호").isNotNull();
        assertThat(notificationsOf(fixture.owner().id())).as("그 사용자의 알림").isEmpty();
        Conversation conversation = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(conversation.hiddenAt()).as("목록에서 뺀 시각").isNull();
        assertThat(conversation.deletedAt()).as("지운 시각").isNull();
    }


    @Test
    @DisplayName("답 전체가 [SILENT] 여도 바깥 서비스에 쓴 것이 있으면 보통 완료로 끝내고 알린다")
    void silentAnswerWithWritesFinishesNormally() {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        ConnectorConnection connection = connections.save(ConnectorConnection.pending(fixture.owner().id(), "demo-mail", NOW));
        stub().willAnswer(command -> {
            AgentExecution root = executions.findAll().stream()
                .filter(each -> command.sessionId().equals(each.hermesSessionId())).findFirst().orElseThrow();
            actions.save(ConnectorAction.decided(connection, root.agentId(), root, "mcp__demo_mail__trash", "trash",
                new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.NONE), true, Sha256.hex("silent-call"),
                Sha256.hex("{}"), NOW));
            return HermesRunResult.of("run-task", "session", "completed", "[SILENT]", "model", "provider", TokenUsage.empty());
        });
        try {
            TaskRun run = queued(fixture, SCHEDULED, NOW);

            starter.startQueued(NOW);

            TaskRun finished = awaitFinished(run);
            assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
            assertThat(finished.reason()).as("조용히 닫지 않는다").isNull();
            assertThat(notificationsOf(fixture.owner().id())).singleElement()
                .satisfies(notification -> assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SUCCEEDED));
        } finally {
            actions.deleteAll();
            connections.delete(connection);
        }
    }


    @Test
    @DisplayName("셸을 쓴 예약 작업의 완료 알림 본문은 모델이 답 끝에 쓴 요약 한 줄이고, 누르면 결과 대화로 가며 그 줄은 대화에 남지 않는다")
    void completionNoticeCarriesSummaryLine() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.ALWAYS);
        streamsToolCalls("terminal", "read_file", "web_search");
        answerWith("정리한 답\n\n<notice>새 채용 공고 3건, 마감 임박 1건</notice>\n");
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        Conversation conversation = conversations.findById(finished.conversationId()).orElseThrow();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .last()
            .extracting(ChatMessage::content)
            .as("요약 줄과 셸 줄 없이 답만 남는다")
            .isEqualTo("정리한 답");
        assertThat(notificationsOf(fixture.owner().id())).singleElement().satisfies(notification -> {
            assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SUCCEEDED);
            assertThat(notification.body()).isEqualTo("새 채용 공고 3건, 마감 임박 1건");
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.CONVERSATION);
            assertThat(notification.targetPublicId()).isEqualTo(conversation.publicId());
        });
        assertThat(stub().received().getLast().instructions()).as("요약 줄을 쓰라는 지시").contains("<notice>");
    }


    @Test
    @DisplayName("요약 줄뿐인 예약 작업의 답은 표지만 벗긴 글로 대화에 남고 알림 본문은 그 요약이다")
    void noticeOnlyAnswerStaysReadable() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.ALWAYS);
        answerWith("<notice>새 채용 공고 3건</notice>");
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(messages.findByConversationIdOrderByIdAsc(finished.conversationId()))
            .last()
            .extracting(ChatMessage::content)
            .isEqualTo("새 채용 공고 3건");
        assertThat(notificationsOf(fixture.owner().id())).singleElement()
            .satisfies(notification -> assertThat(notification.body()).isEqualTo("새 채용 공고 3건"));
    }


    @Test
    @DisplayName("완료 알림을 꺼도 셸을 쓴 예약 작업의 답에 셸 줄을 붙이지 않고 알림도 없다")
    void noShellLineWithoutCompletionNotice() {
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.ON_FAILURE);
        streamsToolCalls("execute_code");
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(messages.findByConversationIdOrderByIdAsc(finished.conversationId()))
            .last()
            .extracting(ChatMessage::content)
            .isEqualTo("정리한 답");
        assertThat(notificationsOf(fixture.owner().id())).isEmpty();
    }


    @Test
    @DisplayName("밤에 셸을 쓰고 보고할 것이 없으면 아침이 되어도 셸 사용 알림을 내지 않는다")
    void noShellNoticeForSilentRun() {
        Instant night = Instant.parse("2026-11-01T13:00:00Z");
        Instant morning = Instant.parse("2026-11-01T22:00:00Z");
        clock.set(night);
        Fixture fixture = fixture(ConversationMode.SINGLE, NotifyPolicy.ALWAYS);
        streamsToolCalls("terminal");
        answerWith("[SILENT]");
        TaskRun run = queued(fixture, night, night);

        starter.startQueued(night);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.NOTHING_TO_REPORT);
        Long userId = fixture.owner().id();
        clock.set(morning);
        notificationReleaser.runScheduled();
        assertThat(notifications.countByUserIdAndReadAtIsNull(userId)).as("미뤄 둔 알림도 없다").isZero();
        assertThat(notificationsOf(userId)).isEmpty();
    }


    /** 가짜 Hermes 가 도구 호출의 시작 사건을 보낸다. 호출 횟수는 시작 사건으로 센다. */
    private void streamsToolCalls(String... names) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (String name : names) {
                onEvent.accept(new HermesRunEvent("tool.started", null, name, null, null, null));
            }
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    @Test
    @DisplayName("답이 [SILENT] 로 시작해도 뒤에 글이 있으면 보통 SUCCEEDED 이고 TASK_SUCCEEDED 하나다")
    void finishesNormallyWhenSilentMarkerHasTrailingText() {
        assertFinishesNormally("[SILENT] 새 영상 없음");
    }


    @Test
    @DisplayName("소문자 [silent] 는 표시로 보지 않아 보통 SUCCEEDED 이고 TASK_SUCCEEDED 하나다")
    void finishesNormallyWhenSilentMarkerIsLowerCase() {
        assertFinishesNormally("[silent]");
    }


    private void assertFinishesNormally(String answer) {
        Fixture fixture = fixture(ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        answerWith(answer);
        TaskRun run = queued(fixture, SCHEDULED, NOW);

        starter.startQueued(NOW);

        TaskRun finished = awaitFinished(run);
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(finished.reason()).as("답 %s 의 까닭", answer).isNull();
        assertThat(conversations
            .findById(finished.conversationId())
            .orElseThrow()
            .hiddenAt())
                .as("목록에서 뺀 시각")
                .isNull();
        assertThat(notificationsOf(fixture.owner().id()))
            .extracting(Notification::kind)
            .as("답 %s 의 알림", answer)
            .containsExactly(NotificationKind.TASK_SUCCEEDED);
    }


    /** 가짜 Hermes 가 이 글로 답하게 한다. 나머지는 준비 단계의 답과 같다. */
    private void answerWith(String text) {
        stub().willReturn(HermesRunResult.of(
            "run-task", "session", "completed", text, "model", "provider", TokenUsage.empty()));
    }


    /** 다시 읽은 작업에 단계를 고른다. fixture 의 분리된 객체를 저장하면 merge 가 다른 칸을 그 때의 값으로 덮는다. */
    private void chooseTier(Fixture fixture, ModelTier tier) {
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.chooseModelTier(tier);
        tasks.save(task);
        // 빈 단계는 채운 단계로 돌아서, 고른 단계를 채워야 그 단계로 돈다.
        ConversationTierChoice.define(modelSettings, tier, ModelChoice.of("example-provider", "example-model", null));
    }


    /** 그 사용자의 turn 자리 둘을 먼저 얻어 한도를 채운다. 정리 단계가 돌려준다. */
    private void fillSlots(AppUser owner) {
        heldSlots.add(limiter.acquireTurn(owner.id()));
        heldSlots.add(limiter.acquireTurn(owner.id()));
        assertThat(limiter.hasTurnRoom(owner.id())).as("채운 뒤 남은 자리").isFalse();
    }


    /** 그 줄이 {@code QUEUED} 나 {@code RUNNING} 을 벗어나고 대화의 turn 이 닫힐 때까지 기다린다. */
    private TaskRun awaitFinished(TaskRun run) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (true) {
            TaskRun current = runs.findById(run.id()).orElseThrow();
            boolean open = current.status() == TaskRunStatus.QUEUED || current.status() == TaskRunStatus.RUNNING;
            boolean turnOpen = current.conversationId() != null
                && turns.markOf(current.conversationId()).running();
            if (!open && !turnOpen) {
                return current;
            }
            if (System.nanoTime() > deadline) {
                fail("발화 %d 가 %s 안에 끝나지 않았다. 상태 %s", run.id(), WAIT_LIMIT, current.status());
            }
            pause();
        }
    }


    private TaskRun awaitCheckLinked(TaskRun run) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (true) {
            TaskRun current = runs.findById(run.id()).orElseThrow();
            if (current.proactiveCheckId() != null) {
                return current;
            }
            if (System.nanoTime() > deadline) {
                fail("CHECK 발화 %d 가 점검 줄에 연결되지 않았다", run.id());
            }
            pause();
        }
    }


    private void awaitCheckFinished(ProactiveCheck check) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (true) {
            ProactiveCheck current = checks.findById(check.id()).orElseThrow();
            if (current.status() != CheckStatus.RUNNING) {
                return;
            }
            if (System.nanoTime() > deadline) {
                fail("점검 %d 가 끝나지 않았다", check.id());
            }
            pause();
        }
    }


    private void awaitNoRunning() {
        runs.findAll().stream()
            .filter(run -> run.status() == TaskRunStatus.RUNNING)
            .forEach(this::awaitFinished);
    }


    private static void pause() {
        try {
            Thread.sleep(10);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }


    private TaskRun queued(Fixture fixture, Instant scheduledFor, Instant createdAt) {
        return runs.save(TaskRun.queued(
            fixture.task().id(), fixture.owner().id(), scheduledFor, createdAt));
    }


    private Fixture fixture(ConversationMode mode, NotifyPolicy notify) {
        String email = "starter-" + UUID.randomUUID() + "@example.com";
        AppUser owner = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        createdUsers.add(owner.id());
        String code = "starter-" + UUID.randomUUID().toString().substring(0, 8);
        Agent agent = agents.save(Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            owner.id()));
        // 예약 작업은 주인의 기본 대화에서 기본 비서로 돈다. 작업의 에이전트를 기본 비서로 둔다.
        primaries.make(owner, agent);
        Task task = Task.create(owner.id(), agent.id(), TITLE, INSTRUCTION, mode, notify);
        task.reschedule(TriggerType.CRON, "0 9 1 * *", null, Instant.parse("2026-12-01T00:00:00Z"));
        task.changeMissedPolicy(MissedPolicy.RUN_ONCE);
        tasks.save(task);
        return new Fixture(owner, task);
    }


    /** 그 작업의 지시만 바꾼다. 지시는 저장할 때 암호화되므로 엔티티로 고친다. */
    private void withInstruction(Fixture fixture, String instruction) {
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.edit(task.agentId(), task.title(), instruction, task.conversationMode(), task.notifyPolicy());
        tasks.save(task);
    }


    /** 배포 전 시작 단계처럼 그 줄에 빈 작업 대화를 미리 만들어 적는다. */
    private Long oldTaskConversation(Fixture fixture, TaskRun run) {
        Conversation old = conversations.save(Conversation.startedForTask(
            fixture.owner().id(), TITLE, fixture.task().agentId(), fixture.task().id(), NOW));
        TaskRun saved = runs.findById(run.id()).orElseThrow();
        saved.useConversation(old.id());
        runs.save(saved);
        return old.id();
    }


    private List<Conversation> conversationsOf(Task task) {
        return conversations.findAll().stream()
            .filter(conversation -> task.id().equals(conversation.taskId()))
            .toList();
    }


    private List<Notification> notificationsOf(Long userId) {
        return notifications.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 100));
    }


    private void cleanTasks() {
        checks.deleteAllById(createdChecks);
        createdChecks.clear();
        runs.deleteAll();
        tasks.deleteAll();
    }


    private record Fixture(AppUser owner, Task task) {
    }
}
