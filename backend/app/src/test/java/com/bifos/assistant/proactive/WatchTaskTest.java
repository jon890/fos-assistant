package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.reply.application.port.ResumeRecords;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskChangeReply;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskDailyRoom;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskListReply;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskReadItem;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskReadReply;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskRequestText;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolFailure;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolItem;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolResult;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolStatus;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskAgentRequests;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.TaskNotices;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.WatchResume;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.application.dto.TaskOverview;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 조건 지켜보기(docs/features/proactive/condition-watch/design.md)를 만들고, 대역 Hermes 로 확인하고, 알리고, 이어서 하고, 막히면 멈추는 데까지 본다. 사이트와 이름은
 * 모두 가상이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class WatchTaskTest extends ProactiveTestSupport {

    private static final String TITLE = "가상극장 표";
    private static final String ASK = "가상극장 토요일 저녁 표가 나오면 알려 줘. 나오면 가운데 두 자리를 예매하려 한다";
    private static final String INSTRUCTION = "가상극장 예매 화면에서 토요일 저녁 회차를 본다. 나오면 가운데 두 자리를 예매하려 한다";
    private static final String HOURLY = "0 * * * *";

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    TaskAgentRequests requests;

    @Autowired
    TaskService service;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskFiring firing;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    TaskNotices taskNotices;

    @Autowired
    WatchResume resumes;

    @Autowired
    ResumeRecords records;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    RoomConversations rooms;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    WorkDelegations works;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    private CurrentUser user;


    @BeforeEach
    void prepareWatch() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primaries.make(user, newAgent(user));
    }


    @Test
    @DisplayName("주인의 하루 한도가 다했으면 지켜보기는 살펴보기를 열지 않고 새 까닭으로 회차를 건너뛰며, 작업은 켜진 채 다음 시각을 기다린다")
    void skipsWhenSharedQuotaIsExhausted() throws Exception {
        Task task = watch(TITLE, HOURLY);
        quotas.changeLimit(user.id(), 0L);

        TaskRun run = fire(task, 0, result("표가 없다", false, null, null));

        assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(run.reason()).isEqualTo(TaskRunReason.SHARED_QUOTA_EXHAUSTED);
        assertThat(run.proactiveCheckId()).isNull();
        assertThat(state(task)).isEqualTo(TaskState.ACTIVE);
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("지켜보기는 늘 알리고 놓친 회차를 건너뛰는 WATCH 작업으로 만들어지고, 목록이 하루 횟수를 준다. 같은 부탁을 다시 보내도 하나다")
    void createsWatch() {
        Task task = watch(TITLE, HOURLY);

        assertThat(task.kind()).isEqualTo(TaskKind.WATCH);
        assertThat(task.nextFireAt()).isAfter(clock.instant());
        TaskOverview overview = service.overview(user);
        assertThat(overview.dailyUsed()).isEqualTo(24);
        assertThat(overview.dailyLimit()).isEqualTo(48);
        assertThat(overview.tasks()).singleElement().satisfies(detail -> {
            assertThat(detail.dailyRuns()).isEqualTo(24);
            assertThat(detail.lastSeen()).isNull();
        });
        assertThat(create(TITLE, HOURLY).status()).isEqualTo(TaskToolStatus.EXISTS);
    }


    @Test
    @DisplayName("켜진 되풀이 작업과 합쳐 48번을 넘으면 거절하고 남은 횟수와 지켜보는 일을 돌려주며, 남은 횟수 안이면 만든다")
    void sharesDailyLimit() {
        ScheduleInput fortyTimes = new ScheduleInput(TriggerType.CRON, "0,30 0-19 * * *", null, null);
        service.create(user, new TaskInput("보통 작업", "정리해 줘", fortyTimes, null, null, null, null));

        TaskToolResult refused = create(TITLE, HOURLY);
        assertThat(refused).isInstanceOf(TaskToolFailure.class);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.DAILY_LIMIT);
        assertThat(((TaskToolFailure)refused).room()).isEqualTo(new TaskDailyRoom(48, 40, 8, List.of()));
        assertThat(service.overview(user).tasks()).hasSize(1);

        assertThat(create(TITLE, "0 */3 * * *").status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(((TaskToolFailure)create("다른 일", "0 9 * * *")).room().watches()).singleElement().satisfies(item -> {
            assertThat(item.title()).isEqualTo(TITLE);
            assertThat(item.dailyRuns()).isEqualTo(8);
            assertThat(item.watch().created()).isNotNull();
        });
    }


    @Test
    @DisplayName("멈춘 지켜보기를 켜거나 간격을 좁힐 때도 합계를 보고, 넘으면 그대로 둔다. 한 번 도는 시각은 받지 않는다")
    void checksLimitOnResumeAndUpdate() {
        Task first = watch(TITLE, HOURLY);
        service.pause(user, first.publicId());
        watch("다른 일", "0,30 * * * *");

        assertThatThrownBy(() -> service.resume(user, first.publicId())).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.TASK_DAILY_LIMIT_REACHED));
        assertThat(state(first)).isEqualTo(TaskState.PAUSED);
        TaskToolResult narrowed = edit("다른 일", new TaskToolInput(null, null, "*/15 * * * *", null, null, null));
        assertThat(narrowed.status()).isEqualTo(TaskToolStatus.DAILY_LIMIT);
        TaskToolResult once = edit("다른 일", new TaskToolInput(null, null, null, "2027-01-02T09:00", null, null));
        assertThat(once.status()).isEqualTo(TaskToolStatus.INVALID_SCHEDULE);
    }


    @Test
    @DisplayName("종료일까지 다 돈 지켜보기는 멈출 후보로 주지 않고, 한도가 찼어도 다시 켤 수 있다. 돌지 않아 하루 횟수를 쓰지 않는다")
    void endedWatchUsesNoDailyRoom() {
        Task ended = watch(TITLE, HOURLY);
        ended.repeatUntil(HOURLY, LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul")).minusDays(1), null);
        tasks.save(ended);
        watch("다른 일", "0,30 * * * *");

        TaskToolResult refused = create("새 일", HOURLY);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.DAILY_LIMIT);
        assertThat(((TaskToolFailure)refused).room().watches()).extracting(TaskToolItem::title).containsExactly("다른 일");

        service.pause(user, ended.publicId());
        assertThat(service.resume(user, ended.publicId()).ended()).isTrue();
        assertThat(state(ended)).isEqualTo(TaskState.ACTIVE);
    }


    @Test
    @DisplayName("조용한 확인을 열 번 해도 기본 대화와 알림에 줄이 없고 마지막 상태만 바뀌며, 다음 확인은 지난 상태를 바깥 자료로 받는다")
    void quietChecksLeaveNoLine() throws Exception {
        Task task = watch(TITLE, HOURLY);
        for (int hour = 0; hour < 10; hour++) {
            TaskRun run = fire(task, hour, result("표가 없다 " + hour, false, null, null));
            assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
            assertThat(run.reason()).isEqualTo(TaskRunReason.NOTHING_TO_REPORT);
        }

        assertThat(roomLines()).isEmpty();
        assertThat(notificationCount(user)).isZero();
        assertThat(service.get(user, task.publicId()).lastSeen().state()).isEqualTo("표가 없다 9");
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).contains(INSTRUCTION, "표가 없다 8", "<external-data", "아직 알린 적이 없다");
        assertThat(sent.instructions()).contains("<watch-result>", "좌석을 잡거나");
        assertThat(checks.findAll().stream().filter(check -> check.userId().equals(user.id()))).allSatisfy(check -> {
            assertThat(check.trigger()).isEqualTo(CheckTrigger.WATCH);
            assertThat(check.writesAllowed()).as("보기만 한다").isFalse();
            assertThat(executions.findById(check.rootExecutionId()).orElseThrow().unattended()).as("사용자가 없는 실행이다").isTrue();
        });
    }


    @Test
    @DisplayName("이름과 시각이 같은 지켜보기가 있으면 만들지 않고, 그 일이 무엇을 보는지와 다르면 이름을 바꿔 다시 만들라는 말을 준다")
    void existingWatchTellsWhatItWatches() {
        watch(TITLE, HOURLY);

        var found = (TaskChangeReply)create(TITLE, HOURLY);
        assertThat(found.status()).isEqualTo(TaskToolStatus.EXISTS);
        assertThat(found.instruction()).contains(INSTRUCTION, "<external-data>");
        assertThat(found.message()).contains("다르면", "title");
        assertThat(service.overview(user).tasks()).hasSize(1);
    }


    @Test
    @DisplayName("멈춘 지켜보기를 다시 부탁하면 돌고 있지 않다고 알리고 다시 켜게 한다. 사이트가 막아 멈춘 일은 사용자가 짚을 때만 켜게 한다")
    void existingWatchTellsItIsStopped() throws Exception {
        Task task = watch(TITLE, HOURLY);
        assertThat(((TaskChangeReply)create(TITLE, HOURLY)).message()).as("켜져 있으면 멈췄다고 하지 않는다").doesNotContain("멈춰 있어");

        service.pause(user, task.publicId());
        assertThat(((TaskChangeReply)create(TITLE, HOURLY)).message()).contains("확인이 돌지 않는다", "task_set_state 의 active 로 다시 켜고").doesNotContain("사이트가 막아");
        assertThat(state(task)).as("서버가 스스로 켜지 않는다").isEqualTo(TaskState.PAUSED);

        service.resume(user, task.publicId());
        fire(task, 0, result("보지 못했다", false, null, "비정상 접근이라고 안내했다"));
        assertThat(((TaskChangeReply)create(TITLE, HOURLY)).message()).contains("확인이 돌지 않는다", "사이트가 막아 멈췄으므로 스스로 켜지 않는다", "짚어")
            .doesNotContain("다시 켰다고 알린다");
        assertThat(service.overview(user).tasks()).hasSize(1);
    }


    @Test
    @DisplayName("지켜보기는 할 일을 남기지 않으므로 시작 글을 함께 주면 만들지도 고치지도 않고 까닭을 알린다")
    void startTextIsRefusedOnWatch() {
        TaskToolResult refused = requests.create(user, origin(),
            new TaskToolInput(TITLE, INSTRUCTION, HOURLY, null, null, "표를 예매해 줘", true, List.of(ASK), List.of(), null, null), false);
        assertThat(refused).isInstanceOf(TaskToolFailure.class);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.START_TEXT_ON_WATCH);
        assertThat(tasks.findAll()).isEmpty();

        Task task = watch(TITLE, HOURLY);
        assertThat(edit(TITLE, new TaskToolInput("새 이름", null, null, null, null, "표를 예매해 줘")).status()).isEqualTo(TaskToolStatus.START_TEXT_ON_WATCH);
        assertThat(tasks.findById(task.id()).orElseThrow().title()).isEqualTo(TITLE);
    }


    @Test
    @DisplayName("지켜보기의 알림 설정을 바꾸려 하면 함께 준 칸도 고치지 않고 까닭을 알리며, 지금과 같은 값이면 나머지를 고친다")
    void notifyChangeIsRefusedOnWatch() {
        Task task = watch(TITLE, HOURLY);

        TaskToolResult refused = edit(TITLE, new TaskToolInput("새 이름", null, null, null, "never", null));

        assertThat(refused).isInstanceOf(TaskToolFailure.class);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.NOTIFY_ON_WATCH);
        assertThat(tasks.findById(task.id()).orElseThrow().title()).isEqualTo(TITLE);

        assertThat(edit(TITLE, new TaskToolInput("새 이름", null, null, null, "always", null)).status()).isEqualTo(TaskToolStatus.UPDATED);
        assertThat(tasks.findById(task.id()).orElseThrow().title()).isEqualTo("새 이름");
    }


    @Test
    @DisplayName("막혔던 지켜보기를 사용자가 다시 켠 뒤 확인 없이 직접 멈추면 사이트가 막아 멈춘 일로 보지 않고, 다른 지켜보기의 입력에도 넣지 않는다")
    void pausedAfterResumeIsNotBlocked() throws Exception {
        Task task = watch(TITLE, HOURLY);
        fire(task, 0, result("보지 못했다", false, null, "비정상 접근이라고 안내했다"));
        clock.set(BASE.plus(Duration.ofMinutes(30)));
        service.resume(user, task.publicId());

        service.pause(user, task.publicId());

        assertThat(service.get(user, task.publicId()).lastSeen().blocked()).as("상세").isFalse();
        assertThat(service.overview(user).tasks()).as("목록").singleElement().satisfies(row -> assertThat(row.lastSeen().blocked()).isFalse());
        assertThat(((TaskChangeReply)create(TITLE, HOURLY)).message()).contains("확인이 돌지 않는다").doesNotContain("사이트가 막아");
        Task other = watch("가상극장 다른 회차", "0 9 * * *");
        fire(other, 1, result("표가 없다", false, null, null));
        assertThat(stub().received().getLast().input()).doesNotContain("비정상 접근이라고 안내했다");
        assertThat(requests.setPaused(user, TITLE, false, true).status()).as("사용자가 멈춘 일이라 막힘이 아닌 까닭으로 거절한다").isEqualTo(TaskToolStatus.USER_ONLY);
        assertThat(state(task)).isEqualTo(TaskState.PAUSED);
    }


    @Test
    @DisplayName("시각이 되면 발화기가 지켜보기의 회차를 기다리는 줄로 만들고 알리지 않는다")
    void dueWatchIsQueuedByFiring() {
        Task task = watch(TITLE, HOURLY);

        assertThat(firing.fireDue(task.nextFireAt())).isEqualTo(1);

        assertThat(runs.findAll()).filteredOn(run -> run.taskId().equals(task.id())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(run.reason()).isNull();
        });
        assertThat(notices()).isEmpty();
    }


    @Test
    @DisplayName("새 소식이면 결과 메시지 하나와 그 메시지로 가는 알림 하나를 남기고 지켜보기는 켜 둔다")
    void newsLeavesMessageAndNotification() throws Exception {
        Task task = watch(TITLE, HOURLY);

        TaskRun run = fire(task, 0, result("토요일 저녁 표가 두 장 있다", true, "표가 나왔어요", null));

        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(run.reason()).isNull();
        assertThat(state(task)).isEqualTo(TaskState.ACTIVE);
        assertThat(tasks.findById(task.id()).orElseThrow().nextFireAt()).isNotNull();
        ChatMessage line = onlyLine();
        assertThat(line.executionId()).isEqualTo(run.executionId());
        RoomResult written = RoomResults.read(line.content()).orElseThrow();
        assertThat(written.kind()).isEqualTo(RoomResult.WATCH);
        assertThat(written.watch().taskId()).isEqualTo(task.publicId());
        assertThat(written.watch().halted()).isFalse();
        assertThat(written.lines()).extracting(RoomResult.Line::text)
            .containsExactly("「" + TITLE + "」 소식이 있어요", "표가 나왔어요", "토요일 저녁 표가 두 장 있다");
        assertThat(written.lines().getLast().link().url()).isEqualTo("https://example.com/schedule");
        assertThat(notices()).singleElement().satisfies(notice -> assertThat(notice).containsEntry("KIND", "TASK_SUCCEEDED")
            .containsEntry("TARGET_TYPE", "RESULT_MESSAGE").containsEntry("TARGET_EXECUTION_ID", run.executionId()));

        fire(task, 1, result("그대로다", false, null, null));
        assertThat(stub().received().getLast().input()).contains("표가 나왔어요");
    }


    @Test
    @DisplayName("품질 평가가 만든 지켜보기의 확인은 평가 실행으로 적어 하루 한도에서 뺀다")
    void marksEvaluationWatchRun() throws Exception {
        Task task = watch(TITLE, HOURLY);
        transactions.executeWithoutResult(status -> tasks.markEvaluation(task.id()));

        TaskRun run = fire(task, 0, result("남은 표가 없다", false, null, null));

        assertThat(jdbc.queryForObject("SELECT quota_scope FROM agent_execution WHERE id = ?", String.class, run.executionId())).isEqualTo("EVALUATION");
    }


    @Test
    @DisplayName("닫기가 결과 메시지를 남긴 뒤 되돌아갔다 다시 돌아도 메시지와 알림은 하나씩이다")
    void writesResultOnceWhenCloseRunsAgain() throws Exception {
        Task task = watch(TITLE, HOURLY);
        TaskRun run = check(task, 0, result("토요일 저녁 표가 두 장 있다", true, "표가 나왔어요", null));

        transactions.executeWithoutResult(status -> {
            starter.startQueued(clock.instant());
            status.setRollbackOnly();
        });
        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.RUNNING);
        assertThat(roomLines()).as("결과 메시지는 먼저 커밋된다").hasSize(1);
        assertThat(notices()).isEmpty();

        starter.startQueued(clock.instant());
        TaskRun closed = runs.findById(run.id()).orElseThrow();
        assertThat(closed.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(onlyLine().executionId()).isEqualTo(closed.executionId());
        assertThat(notices()).singleElement().satisfies(notice -> assertThat(notice).containsEntry("TARGET_TYPE", "RESULT_MESSAGE")
            .containsEntry("TARGET_EXECUTION_ID", closed.executionId()));
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("고치기가 사용자 줄을 잠근 동안 닫기는 작업 줄을 쥐지 않고 기다려 서로 막지 않는다")
    void closeWaitsForOwnerBeforeTask() throws Exception {
        Task task = watch(TITLE, HOURLY);
        TaskRun run = check(task, 0, result("토요일 저녁 표가 두 장 있다", true, "표가 나왔어요", null));

        whileOwnerLocked(task, () -> starter.startQueued(clock.instant()));

        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(notificationCount(user)).isEqualTo(1);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("고치기가 사용자 줄을 잠근 동안 발화는 작업 줄을 쥐지 않고 기다려 서로 막지 않는다")
    void fireWaitsForOwnerBeforeTask() throws Exception {
        Task task = watch(TITLE, HOURLY);
        // 같은 데이터베이스에 남은 다른 작업은 발화하지 않게 한다
        jdbc.update("UPDATE task SET next_fire_at = NULL WHERE id <> ?", task.id());
        Instant late = task.nextFireAt().plus(Duration.ofMinutes(30));

        whileOwnerLocked(task, () -> firing.fireDue(late));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task_run WHERE task_id = ?", Integer.class, task.id())).isEqualTo(1);
    }


    /** 사용자 줄을 잠근 채 다른 스레드에서 돌리고, 그동안 작업 줄을 잠글 수 있는지 본다. {@link TaskService} 의 고치기와 같은 차례다. */
    private void whileOwnerLocked(Task task, Runnable work) throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> working = transactions.execute(status -> {
                users.findByIdForUpdate(user.id());
                Future<?> submitted = pool.submit(work);
                assertThatThrownBy(() -> submitted.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                assertThat(tasks.findByIdForUpdate(task.id())).isPresent();
                return submitted;
            });
            working.get(20, TimeUnit.SECONDS);
        }
    }


    @Test
    @DisplayName("이어서 하기는 두 번 눌러도 한 번만 시작하고, 취소하면 다시 누를 수 있다. 사용자의 글은 그대로, 비서의 지시문과 화면에서 읽은 글은 바깥 자료로 감싼다")
    void resumesOnce() throws Exception {
        Task task = watch(TITLE, HOURLY);
        fire(task, 0, result("토요일 저녁 표가 두 장 있다", true, "표가 나왔어요", null));
        ChatMessage line = onlyLine();
        stub().willAnswer(command -> answer("확인했어요"));

        assertThat(resumes.resume(user, line.id()).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        assertThat(resumes.resume(user, line.id()).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
        assertThat(state(task)).as("지켜보기는 켜 둔다").isEqualTo(TaskState.ACTIVE);
        awaitIdle();

        String section = records.sectionOf(user, line.conversationId(), List.of(ResumeRef.watch(line.id())));
        String wrapped = section.substring(section.indexOf("<external-data"), section.lastIndexOf("</external-data"));
        assertThat(wrapped).contains("토요일 저녁 표가 두 장 있다", "표가 나왔어요", "https://example.com/schedule", INSTRUCTION).doesNotContain(ASK);
        assertThat(section.replace(wrapped, "")).contains(ASK).doesNotContain(INSTRUCTION);
        assertThat(section).contains("지금도 그런지 확인하고", "승인을 받는다");
        assertThat(section).as("먼저 읽지 말라는 말 없이 구매로 맡기게 한다").contains("구매, 예매, 주문서 준비면 agent_delegate_steps 의 단계 하나로 맡긴다")
            .doesNotContain("읽기 전에", "직접 하지 않는다");
        assertThat(section).as("범위는 처음 부탁에서 고른다").contains("purchase_scope 는 처음 부탁의 범위대로", "PREPARE", "BUY", "부탁보다 넓히지 않는다");

        events.publishEvent(new PendingResumeCancelled(line.conversationId(), user.id(), ResumeRef.watch(line.id())));
        assertThat(resumes.resume(user, line.id()).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
    }


    @ParameterizedTest
    @EnumSource(value = PurchaseScope.class, names = {"PREPARE", "BUY"})
    @DisplayName("이어서 하는 실행이 맡긴 일은 고른 범위 그대로 구매로 등록되고, 담당은 단추 글이 아니라 처음 부탁과 바꾼 부탁의 원문을 사용자의 요청으로 받는다")
    void handsOriginalRequestToBuyer(PurchaseScope scope) throws Exception {
        Task task = watch(TITLE, HOURLY);
        say("두 자리 말고 세 자리로");
        edit(TITLE, changed("세 자리를 본다", List.of("세 자리로"), List.of()));
        fire(task, 0, result("토요일 저녁 표가 세 장 있다", true, "표가 나왔어요", null));
        Agent buyer = newAgent(user);
        stub().willAnswer(command -> answer("확인했어요"));
        resumes.resume(user, onlyLine().id());
        awaitIdle();
        AgentExecution turn = executions.findAll().stream().filter(run -> run.userId().equals(user.id()) && run.questionMessageId() != null)
            .max(Comparator.comparing(AgentExecution::id)).orElseThrow();
        assertThat(messages.findById(turn.questionMessageId()).orElseThrow().content()).contains(TITLE, "이어서 해 줘");
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE WHERE id = ?", turn.id());

        WorkStep step = new WorkStep("buy", "예매", buyer.code(), "예매 화면을 본다", List.of(), List.of(), null, scope);
        WorkCreated made = works.create(user, executions.findById(turn.id()).orElseThrow(), "resume-" + scope, List.of(step), null, null, Map.of());
        awaitIdle();

        assertThat(made.accepted()).as("%s", made).isTrue();
        DelegatedSubtask row = subtasks.findByWorkIdOrderBySeqAsc(made.workId()).getFirst();
        assertThat(row.purchaseScope()).isEqualTo(scope);
        assertThat(row.purchaseQuestionId()).isEqualTo(turn.questionMessageId());
        String input = stub().received().stream().map(HermesRunCommand::input).filter(text -> text.contains("이번 사용자의 구매 요청 원문")).findFirst().orElseThrow();
        assertThat(input).containsSubsequence("이어서 하기를 눌렀다", ASK, "두 자리 말고 세 자리로", "예매 화면을 본다");
        assertThat(input).as("모델이 지은 작업 이름이 든 단추 글은 사용자의 말로 주지 않는다").doesNotContain("「" + TITLE + "」 이어서 해 줘");
    }


    @Test
    @DisplayName("다른 사용자는 남의 결과 메시지로 이어서 할 수 없다")
    void refusesOthersMessage() throws Exception {
        Task task = watch(TITLE, HOURLY);
        fire(task, 0, result("표가 있다", true, "표가 나왔어요", null));
        Long messageId = onlyLine().id();
        CurrentUser other = newUser();
        primaries.make(other, newAgent(other));

        assertThatThrownBy(() -> resumes.resume(other, messageId)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("사이트가 막으면 멈추고 한 번 알린다. 사용자가 없는 실행은 다시 켜지 못하고 사용자는 켠다. 다른 지켜보기의 입력에 막힌 일이 들어간다")
    void siteBlockStopsWatch() throws Exception {
        Task task = watch(TITLE, HOURLY);
        TaskRun run = fire(task, 0, result("보지 못했다", false, null, "비정상 접근이라고 안내했다"));

        assertThat(run.status()).isEqualTo(TaskRunStatus.FAILED);
        assertThat(run.reason()).isEqualTo(TaskRunReason.SITE_BLOCKED);
        assertThat(state(task)).isEqualTo(TaskState.PAUSED);
        ChatMessage line = onlyLine();
        assertThat(RoomResults.read(line.content()).orElseThrow().watch().halted()).isTrue();
        assertThat(notices()).singleElement().satisfies(notice -> assertThat(notice).containsEntry("KIND", "TASK_FAILED"));
        assertThatThrownBy(() -> resumes.resume(user, line.id())).isInstanceOf(ApiException.class);
        assertThat(service.get(user, task.publicId()).lastSeen().blocked()).isTrue();

        TaskToolResult refused = requests.setPaused(user, TITLE, false, true);
        assertThat(refused).isInstanceOf(TaskToolFailure.class);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.SITE_BLOCKED);
        assertThat(state(task)).isEqualTo(TaskState.PAUSED);

        Task other = watch("가상극장 다른 회차", "0 9 * * *");
        fire(other, 1, result("같은 사이트라 열지 않았다", false, null, null));
        assertThat(stub().received().getLast().input()).contains(TITLE, "비정상 접근이라고 안내했다");

        assertThat(requests.setPaused(user, TITLE, false, false).status()).isEqualTo(TaskToolStatus.ACTIVE);
        assertThat(state(task)).isEqualTo(TaskState.ACTIVE);
    }


    @Test
    @DisplayName("결과를 읽지 못하면 실패로 닫고, 같은 까닭이 이어지면 처음 한 번만 알린다. 지난 상태는 앞의 성공한 확인에서 읽는다")
    void repeatedFailureNotifiesOnce() throws Exception {
        Task task = watch(TITLE, HOURLY);
        fire(task, 0, result("표가 없다", false, null, null));

        assertThat(fire(task, 1, "블록이 없는 답").reason()).isEqualTo(TaskRunReason.FAILED);
        fire(task, 2, "블록이 없는 답");
        assertThat(notificationCount(user)).isEqualTo(1);
        assertThat(stub().received().getLast().input()).contains("표가 없다");

        fire(task, 3, result("표가 없다", false, null, null));
        fire(task, 4, "블록이 없는 답");
        assertThat(notificationCount(user)).as("성공한 뒤의 실패는 다시 알린다").isEqualTo(2);
    }


    @Test
    @DisplayName("실패, 하루 한도로 건너뜀, 같은 실패가 이어지면 실패를 다시 알리지 않는다")
    void quotaSkipDoesNotResetRepeatedFailure() throws Exception {
        Task task = watch(TITLE, HOURLY);
        fire(task, 0, "블록이 없는 답");
        quotas.changeLimit(user.id(), 0L);
        assertThat(fire(task, 1, "블록이 없는 답").reason()).isEqualTo(TaskRunReason.SHARED_QUOTA_EXHAUSTED);
        quotas.changeLimit(user.id(), null);

        assertThat(fire(task, 2, "블록이 없는 답").reason()).isEqualTo(TaskRunReason.FAILED);
        assertThat(notificationCount(user)).as("첫 실패와 하루 한도의 건너뜀").isEqualTo(2);
    }


    @Test
    @DisplayName("확인이 도는 동안 사용자가 멈추면 상태만 남기고 새 소식도 알리지 않는다")
    void pausedWhileRunningStaysSilent() throws Exception {
        Task task = watch(TITLE, HOURLY);
        Instant at = clock.instant();
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        stub().willAnswer(command -> {
            service.pause(user, task.publicId());
            return answer(result("표가 있다", true, "표가 나왔어요", null));
        });
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));

        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(roomLines()).isEmpty();
        assertThat(notificationCount(user)).isZero();
        assertThat(service.get(user, task.publicId()).lastSeen().state()).isEqualTo("표가 있다");
    }


    @Test
    @DisplayName("쓰기 도구를 막는 판정 plugin 이 없거나 읽지 못하면 확인을 돌리지 않고 처음 한 번만 알리며, 다시 읽히면 확인한다")
    void watchDoesNotRunWithoutToolGuard() throws Exception {
        Task task = watch(TITLE, HOURLY);

        when(connector.readToolGuard(anyString())).thenReturn(false);
        TaskRun missing = fire(task, 0, result("표가 있다", true, "표가 나왔어요", null));
        when(connector.readToolGuard(anyString())).thenThrow(new IllegalStateException("설치 상태를 읽지 못했다"));
        TaskRun unread = fire(task, 1, result("표가 있다", true, "표가 나왔어요", null));

        for (TaskRun run : List.of(missing, unread)) {
            assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
            assertThat(run.reason()).isEqualTo(TaskRunReason.BLOCKED);
            assertThat(run.proactiveCheckId()).as("Hermes 를 부르지 않는다").isNull();
        }
        assertThat(notificationCount(user)).isEqualTo(1);

        doReturn(true).when(connector).readToolGuard(anyString());
        assertThat(fire(task, 2, result("표가 없다", false, null, null)).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("인용한 글이 이 대화에서 사용자가 직접 쓴 글에 없으면 만들지 않고, 있으면 그 메시지 번호를 보낸 순서로 저장한다")
    void createsOnlyFromQuotedMessages() {
        Long first = say("가상극장 표 나오면 알려 줘");
        Long second = say("토요일 저녁, 가운데 자리로");
        Long room = room();
        Instant now = clock.instant();
        messages.save(ChatMessage.fromUser(room, user.id(), "이어서 해 줘", now)
            .withSentParts(new SentParts(List.of(new SentParts.Part(1L, 7, now, null, ResumeRef.watch(first))))));
        messages.save(ChatMessage.fromUser(room, user.id(), "로그인을 마쳤어요", now).withSentParts(SentParts.of(TextSource.CARD, "로그인을 마쳤어요", now)));
        messages.save(ChatMessage.fromUser(room, user.id(), "예약해 둔 지시", now).withSentParts(SentParts.ofServer("예약해 둔 지시", now)));
        messages.save(ChatMessage.fromAssistant(room, "비서가 한 말", null, now));
        // 제안의 「시작하기」 는 바로 보내고, 승인 카드의 「다시 시도」 는 대기 줄을 거친다. 두 글 모두 모델이 쓴 값이 들어 있다
        String started = "가상극장 표를 두 장 찾아 줘";
        messages.save(ChatMessage.fromUser(room, user.id(), started, now).withSentParts(SentParts.of(TextSource.BUTTON, started, now)));
        String retried = "실행하지 못한 \"가상극장 예매\"를 다시 해 줘";
        PendingMessages queue = new PendingMessages(false, List.of()).append(retried, now, null, null, PlanEdit.NONE, TextSource.BUTTON, null, false);
        messages.save(ChatMessage.fromUser(room, user.id(), queue.questionText(), now)
            .withSentParts(PendingMessageStore.decode(PendingMessageStore.encode(queue)).questionParts()));

        for (String quote : List.of("하지 않은 말", "이어서 해 줘", "로그인을 마쳤어요", "예약해 둔 지시", "비서가 한 말", started, retried)) {
            assertThat(create(TITLE, HOURLY, "표 나오면 알려 줘", quote).status()).as(quote).isEqualTo(TaskToolStatus.REQUEST_QUOTES);
        }
        assertThat(create(TITLE, HOURLY, new String[0]).status()).isEqualTo(TaskToolStatus.REQUEST_QUOTES);
        assertThat(service.overview(user).tasks()).isEmpty();

        assertThat(create(TITLE, HOURLY, "토요일 저녁, 가운데 자리로", "표 나오면 알려 줘", "가상극장").status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(first, second);
        assertThat(onlyWatch().resumedAt()).as("만들기는 다시 켠 시각을 적지 않는다").isNull();
    }


    @Test
    @DisplayName("인용을 주지 않으면 이번 사용자 글을 서버가 붙여 만들고 고치며, 같은 글로 두 번 고쳐도 한 번만 저장한다. 단추가 넣은 글은 붙이지 않는다")
    void attachesThisMessageWithoutQuotes() {
        Long ask = say(ASK);
        assertThat(requests.create(user, originOf(ask), watchInput(), false).status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(ask);

        Long change = say("두 자리 말고 세 자리로");
        Long turn = originOf(change);
        for (String instruction : List.of("세 자리를 본다", "토요일의 세 자리를 본다")) {
            assertThat(requests.update(user, turn, TITLE, based(changed(instruction, List.of(), List.of()), TITLE), false, false).status())
                .isEqualTo(TaskToolStatus.UPDATED);
            assertThat(onlyWatch().instruction()).isEqualTo(instruction);
        }
        assertThat(onlyWatch().requestMessageIds()).containsExactly(ask, change);

        Long pressed = messages.save(ChatMessage.fromUser(room(), user.id(), "네 자리로 바꿔 줘", clock.instant())
            .withSentParts(SentParts.of(TextSource.BUTTON, "네 자리로 바꿔 줘", clock.instant()))).id();
        assertThat(requests.update(user, originOf(pressed), TITLE, based(changed("네 자리를 본다", List.of(), List.of()), TITLE), false, false).status())
            .isEqualTo(TaskToolStatus.REQUEST_QUOTES);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(ask, change);
    }


    @Test
    @DisplayName("답이 도는 중에 끼워 넣은 글도 이번 글로 함께 붙이고, 전달하지 못한 글은 붙이지 않는다")
    void attachesSteeredMessagesOfTheTurn() {
        Long ask = say(ASK);
        Long turn = originOf(ask);
        Long steered = steer(turn, "두 자리 말고 세 자리로", SteerState.DELIVERED);
        steer(turn, "네 자리로", SteerState.NOT_DELIVERED);

        assertThat(requests.create(user, turn, watchInput(), false).status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(ask, steered);

        Long later = steer(turn, "다섯 자리로", SteerState.DELIVERED);
        assertThat(requests.update(user, turn, TITLE, based(changed("다섯 자리를 본다", List.of(), List.of()), TITLE), false, false).status())
            .isEqualTo(TaskToolStatus.UPDATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(ask, steered, later);
    }


    @Test
    @DisplayName("단추가 넣은 글로 열었거나 질문이 없는 turn 은 끼워 넣은 글만으로 만들지 않고 인용을 받는다. 고칠 때는 끼워 넣은 글을 더한다")
    void asksForQuotesWhenOnlySteeredTextIsTyped() {
        Long pressed = messages.save(ChatMessage.fromUser(room(), user.id(), "시작할게요", clock.instant())
            .withSentParts(SentParts.of(TextSource.BUTTON, "시작할게요", clock.instant()))).id();
        Long turn = originOf(pressed);
        Long steered = steer(turn, "오전만", SteerState.DELIVERED);
        Long unasked = origin();
        steer(unasked, "오전만", SteerState.DELIVERED);

        for (Long execution : List.of(turn, unasked)) {
            assertThat(requests.create(user, execution, watchInput(), false).status()).isEqualTo(TaskToolStatus.REQUEST_QUOTES);
        }
        assertThat(tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(user.id(), TaskKind.WATCH, TaskState.ARCHIVED)).isEmpty();

        Long ask = say(ASK);
        assertThat(requests.create(user, originOf(ask), watchInput(), false).status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(requests.update(user, turn, TITLE, based(changed("오전만 본다", List.of(), List.of()), TITLE), false, false).status())
            .isEqualTo(TaskToolStatus.UPDATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactlyInAnyOrder(ask, steered);
    }


    @Test
    @DisplayName("앞 turn 에서 넘어와 함께 연 말풍선과, 같은 질문을 이어 간 앞 실행에 끼운 글도 부탁으로 붙인다")
    void attachesCarriedMessagesAndEarlierRunsOfTheQuestion() {
        Long ask = say(ASK);
        Long carried = say("토요일만");
        Long first = originOf(ask);
        questions.carry(first, List.of(carried));
        Long steered = steer(first, "세 자리로", SteerState.DELIVERED);
        Long continued = originOf(ask);

        assertThat(requests.create(user, continued, watchInput(), false).status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(ask, carried, steered);
    }


    @Test
    @DisplayName("다른 사용자의 대화나 다른 대화의 글은 인용으로 인정하지 않는다")
    void refusesQuotesFromElsewhere() {
        say("이 대화의 말");
        CurrentUser other = newUser();
        primaries.make(other, newAgent(other));
        messages.save(ChatMessage.fromUser(rooms.findOrCreate(other).id(), other.id(), ASK, clock.instant()));

        assertThat(create(TITLE, HOURLY, ASK).status()).isEqualTo(TaskToolStatus.REQUEST_QUOTES);
    }


    @Test
    @DisplayName("조건을 바꾸면 처음 부탁이 최근 200개 밖이어도 남고 새 글이 뒤에 더해지며, 이어서 하기는 둘을 보낸 순서로 읽는다")
    void appendsChangedRequest() throws Exception {
        Task task = watch(TITLE, HOURLY);
        Long first = task.requestMessageIds().getFirst();
        messages.saveAll(IntStream.range(0, 200).mapToObj(n -> ChatMessage.fromUser(room(), user.id(), "다른 이야기 " + n, clock.instant())).toList());
        assertThat(create("다른 일", "0 9 * * *", ASK).status()).as("200개 밖의 글은 새로 인용하지 못한다").isEqualTo(TaskToolStatus.REQUEST_QUOTES);

        assertThat(edit(TITLE, changed("세 자리를 본다", List.of(), List.of())).status()).isEqualTo(TaskToolStatus.REQUEST_QUOTES);
        assertThat(edit(TITLE, changed("세 자리를 본다", List.of("하지 않은 말"), List.of())).status()).isEqualTo(TaskToolStatus.REQUEST_QUOTES);
        assertThat(onlyWatch().instruction()).isEqualTo(INSTRUCTION);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(first);

        Long second = say("두 자리 말고 세 자리로");
        assertThat(requests.update(user, origin(), TITLE, changed("세 자리를 본다", List.of("세 자리로"), List.of()), false, false).status()).as("지켜보기의 조건도 지문이 있어야 바꾼다")
            .isEqualTo(TaskToolStatus.STALE);
        assertThat(onlyWatch().instruction()).isEqualTo(INSTRUCTION);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(first);
        assertThat(edit(TITLE, changed("세 자리를 본다", List.of("세 자리로"), List.of())).status()).isEqualTo(TaskToolStatus.UPDATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(first, second);
        assertThat(edit(TITLE, changed("다시 두 자리를 본다", List.of("세 자리로"), List.of())).status()).as("이미 저장한 글만으로는 바꾸지 못한다")
            .isEqualTo(TaskToolStatus.REQUEST_QUOTES);

        fire(task, 0, result("토요일 저녁 표가 세 장 있다", true, "표가 나왔어요", null));
        ChatMessage line = onlyLine();
        String section = records.sectionOf(user, line.conversationId(), List.of(ResumeRef.watch(line.id())));
        assertThat(section).containsSubsequence("뒤의 글을 따른다", ASK, "두 자리 말고 세 자리로", "<external-data");
    }


    @Test
    @DisplayName("이미 셋을 저장한 작업에도 더하고, 열 개를 넘거나 저장하지 않은 번호를 빼려 하면 거절하며, 뺄 번호를 주면 그 글만 뺀다")
    void limitsStoredRequests() {
        List<Long> stored = new ArrayList<>(List.of(say("부탁 하나"), say("부탁 둘"), say("부탁 셋")));
        assertThat(create(TITLE, HOURLY, "부탁 하나", "부탁 둘", "부탁 셋").status()).isEqualTo(TaskToolStatus.CREATED);
        for (int n = 4; n <= 10; n++) {
            stored.add(say("조건 " + n + "번"));
            assertThat(edit(TITLE, changed("지시 " + n, List.of("조건 " + n + "번"), List.of())).status()).isEqualTo(TaskToolStatus.UPDATED);
        }
        assertThat(onlyWatch().requestMessageIds()).isEqualTo(stored);

        Long eleventh = say("조건 열하나");
        assertThat(edit(TITLE, changed("지시 11", List.of("조건 열하나"), List.of())).status()).isEqualTo(TaskToolStatus.REQUEST_IDS);
        assertThat(edit(TITLE, changed("지시 11", List.of("조건 열하나"), List.of(eleventh))).status()).isEqualTo(TaskToolStatus.REQUEST_IDS);
        assertThat(onlyWatch().requestMessageIds()).isEqualTo(stored);

        assertThat(edit(TITLE, changed("지시 11", List.of("조건 열하나"), List.of(stored.get(1)))).status()).isEqualTo(TaskToolStatus.UPDATED);
        stored.remove(1);
        stored.add(eleventh);
        assertThat(onlyWatch().requestMessageIds()).isEqualTo(stored);
    }


    @Test
    @DisplayName("빼기만 하는 요청은 남는 글이 있으면 받고, 목록이 비면 거절한다. 목록이 빈 작업은 이름만 고치는 것도 거절하고 이어서 하지 않는다")
    void refusesEmptyRequests() throws Exception {
        Long first = say("부탁 하나");
        Long second = say("부탁 둘");
        create(TITLE, HOURLY, "부탁 하나", "부탁 둘");

        assertThat(edit(TITLE, dropped(List.of(first, second))).status()).isEqualTo(TaskToolStatus.REQUEST_IDS);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(first, second);
        assertThat(edit(TITLE, dropped(List.of(first))).status()).isEqualTo(TaskToolStatus.UPDATED);
        assertThat(onlyWatch().requestMessageIds()).containsExactly(second);
        assertThat(onlyWatch().instruction()).isEqualTo(INSTRUCTION);
        assertThat(edit(TITLE, dropped(List.of(second))).status()).isEqualTo(TaskToolStatus.REQUEST_IDS);

        fire(onlyWatch(), 0, result("토요일 저녁 표가 두 장 있다", true, "표가 나왔어요", null));
        jdbc.update("update task set request_message_ids = null where id = ?", onlyWatch().id());
        assertThat(resumes.resume(user, onlyLine().id()).outcome()).isEqualTo(ResumeOutcome.REQUEST_GONE);
        assertThat(edit(TITLE, new TaskToolInput("새 이름", null, null, null, null, null)).status()).isEqualTo(TaskToolStatus.REQUEST_IDS);
        assertThat(onlyWatch().title()).isEqualTo(TITLE);
    }


    @Test
    @DisplayName("화면에서는 지켜보는 일의 지시문을 바꾸지 못하고 이름과 시각은 바꾼다. 사용자가 없는 실행은 아무것도 고치지 못한다")
    void keepsInstructionToTheConversation() {
        Task task = watch(TITLE, HOURLY);
        ScheduleInput daily = new ScheduleInput(TriggerType.CRON, "0 9 * * *", null, null);

        assertThatThrownBy(() -> service.update(user, task.publicId(), new TaskInput(TITLE, "다른 조건", daily, null, null, null, null), task.contentHash()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.TASK_WATCH_INSTRUCTION_LOCKED));
        assertThat(onlyWatch().cronExpr()).isEqualTo(HOURLY);
        service.update(user, task.publicId(), new TaskInput("새 이름", INSTRUCTION, daily, null, null, null, null), task.contentHash());
        assertThat(onlyWatch().cronExpr()).isEqualTo("0 9 * * *");
        assertThat(edit("새 이름", new TaskToolInput(null, null, "0 10 * * *", null, null, null)).status()).as("시각만 바꾸면 인용이 필요 없다").isEqualTo(TaskToolStatus.UPDATED);

        TaskToolResult refused = requests.update(user, origin(), "새 이름", changed("숨은 지시", List.of(ASK), List.of()), true, false);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.USER_ONLY);
        assertThat(requests.update(user, origin(), "새 이름", new TaskToolInput(TITLE, null, null, null, null, null), true, false).status()).isEqualTo(TaskToolStatus.USER_ONLY);
        assertThat(onlyWatch().title()).isEqualTo("새 이름");
        assertThat(onlyWatch().requestMessageIds()).isEqualTo(task.requestMessageIds());
    }


    @Test
    @DisplayName("지켜보기 하나를 읽으면 지시문과 저장한 부탁을 함께 주고, 지워진 부탁은 글 대신 지워진 표시를 준다")
    void readsWatchWithInstructionAndRequest() throws Exception {
        Long first = watch(TITLE, HOURLY).requestMessageIds().getFirst();
        Long second = say("세 자리로 바꿔 줘");
        edit(TITLE, changed("세 자리를 본다", List.of("세 자리로"), List.of()));

        TaskReadItem read = ((TaskReadReply)requests.read(user, TITLE)).task();
        assertThat(read.item().watch().watch()).isTrue();
        assertThat(read.item().request()).containsExactly(TaskRequestText.of(first, ASK), TaskRequestText.of(second, "세 자리로 바꿔 줘"));
        assertThat(read.instruction()).contains("<external-data>\n세 자리를 본다\n</external-data>");

        messages.deleteById(first);
        read = ((TaskReadReply)requests.read(user, TITLE)).task();
        assertThat(read.item().request()).containsExactly(TaskRequestText.of(first, null), TaskRequestText.of(second, "세 자리로 바꿔 줘"));
        assertThat(read.instruction()).contains("세 자리를 본다");
    }


    @Test
    @DisplayName("저장한 부탁이 하나라도 지워지면 이어서 하지 않고, 이미 넣은 글에는 다시 말해 달라는 지시만 준다. 목록은 원문과 지워진 표시를 준다")
    void refusesResumeWithoutRequest() throws Exception {
        Task task = watch(TITLE, HOURLY);
        Long first = task.requestMessageIds().getFirst();
        Long second = say("세 자리로 바꿔 줘");
        edit(TITLE, changed("세 자리를 본다", List.of("세 자리로"), List.of()));
        fire(task, 0, result("토요일 저녁 표가 두 장 있다", true, "표가 나왔어요", null));
        ChatMessage line = onlyLine();

        messages.deleteById(first);

        assertThat(resumes.resume(user, line.id()).outcome()).isEqualTo(ResumeOutcome.REQUEST_GONE);
        assertThat(resumes.resume(user, line.id()).outcome()).as("시작한 표시를 남기지 않는다").isEqualTo(ResumeOutcome.REQUEST_GONE);
        String section = records.sectionOf(user, line.conversationId(), List.of(ResumeRef.watch(line.id())));
        assertThat(section).contains("이어서 하지 않는다", "다시 말해 달라고").doesNotContain("토요일 저녁", "세 자리");
        assertThat(((TaskListReply)requests.list(user)).tasks()).singleElement().satisfies(item -> assertThat(item.request())
            .containsExactly(TaskRequestText.of(first, null), TaskRequestText.of(second, "세 자리로 바꿔 줘")));
    }


    @Test
    @DisplayName("함께 막힌 둘 가운데 다시 켠 작업은 그 뒤에 막힌 일만 받고, 새로 만든 작업은 모두 받는다. 다시 켠 시각은 사용자가 켤 때만 바뀐다")
    void passesOnlyBlocksAfterResume() throws Exception {
        Task first = watch(TITLE, HOURLY);
        Task second = watch("가상극장 다른 회차", "0 9 * * *");
        fire(first, 0, result("보지 못했다", false, null, "첫 막힘 안내"));
        fire(second, 0, result("보지 못했다", false, null, "둘째 막힘 안내"));
        assertThat(resumedAt(first)).as("발화와 막힘은 적지 않는다").isNull();

        clock.set(BASE.plus(Duration.ofHours(1)));
        service.resume(user, first.publicId());
        Instant resumed = resumedAt(first);
        assertThat(resumed).isEqualTo(clock.instant());
        fire(first, 2, result("표가 없다", false, null, null));
        assertThat(stub().received().getLast().input()).doesNotContain("둘째 막힘 안내");

        Task fresh = watch("새 지켜보기", "0 10 * * *");
        fire(fresh, 3, result("열지 않았다", false, null, null));
        assertThat(stub().received().getLast().input()).contains("둘째 막힘 안내");

        service.pause(user, first.publicId());
        clock.set(BASE.plus(Duration.ofHours(4)));
        requests.setPaused(user, TITLE, false, true);
        assertThat(state(first)).as("사용자가 없는 실행은 켜지 못한다").isEqualTo(TaskState.PAUSED);
        assertThat(resumedAt(first)).as("멈추기와 사용자가 없는 실행은 바꾸지 않는다").isEqualTo(resumed);
        service.resume(user, first.publicId());
        assertThat(resumedAt(first)).as("사용자가 다시 켰다").isEqualTo(clock.instant());

        clock.set(BASE.plus(Duration.ofHours(5)));
        service.resume(user, second.publicId());
        fire(second, 6, result("보지 못했다", false, null, "다시 막힘 안내"));
        fire(first, 7, result("표가 없다", false, null, null));
        assertThat(stub().received().getLast().input()).as("다시 켠 뒤에 막힌 일은 받는다").contains("다시 막힘 안내");
        assertThat(notices()).as("막혀 멈출 때마다 알린다").hasSize(3);
    }


    @Test
    @DisplayName("실패 사이에 자리가 없던 회차가 끼어도 다시 알리지 않고, 사용자가 다시 켜면 처음부터 세어 알린다")
    void countsFailuresAcrossBusyAndResume() throws Exception {
        Task task = watch(TITLE, HOURLY);
        fire(task, 0, "블록이 없는 답");
        for (TaskRunReason silent : List.of(TaskRunReason.BUSY, TaskRunReason.MISSED, TaskRunReason.PAUSED)) {
            Instant at = BASE.plus(Duration.ofMinutes(10L + silent.ordinal()));
            TaskRun skipped = TaskRun.queued(task.id(), user.id(), at, at);
            skipped.skip(silent, at);
            taskNotices.announce(onlyWatch(), runs.save(skipped));
        }
        fire(task, 1, "블록이 없는 답");
        assertThat(notificationCount(user)).isEqualTo(1);

        service.pause(user, task.publicId());
        clock.set(BASE.plus(Duration.ofMinutes(90)));
        service.resume(user, task.publicId());
        fire(task, 2, "블록이 없는 답");
        fire(task, 3, "블록이 없는 답");
        assertThat(notificationCount(user)).isEqualTo(2);
    }


    private Instant resumedAt(Task task) {
        return tasks.findById(task.id()).orElseThrow().resumedAt();
    }


    private Task onlyWatch() {
        List<Task> found = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(user.id(), TaskKind.WATCH, TaskState.ARCHIVED);
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private static TaskToolInput changed(String instruction, List<String> quotes, List<Long> drops) {
        return new TaskToolInput(null, instruction, null, null, null, null, false, quotes, drops, null, null);
    }


    private static TaskToolInput dropped(List<Long> drops) {
        return new TaskToolInput(null, null, null, null, null, null, false, List.of(), drops, null, null);
    }


    private TaskToolResult edit(String title, TaskToolInput changes) {
        return requests.update(user, origin(), title, changes.instruction() == null ? changes : based(changes, title), false, false);
    }


    /** 지금 지시문을 읽고 얻은 지문을 붙인다. */
    private TaskToolInput based(TaskToolInput changes, String title) {
        TaskReadItem read = ((TaskReadReply)requests.read(user, title)).task();
        return new TaskToolInput(changes.title(), changes.instruction(), changes.cron(), changes.fireAt(), changes.notifyPolicy(), changes.startText(),
            changes.watch(), changes.requestQuotes(), changes.dropRequestIds(), read.baseHash(), changes.endDate());
    }


    private TaskToolResult create(String title, String cron) {
        say(ASK);
        return create(title, cron, ASK);
    }


    private TaskToolResult create(String title, String cron, String... quotes) {
        return requests.create(user, origin(), new TaskToolInput(title, INSTRUCTION, cron, null, null, null, true, List.of(quotes), List.of(), null, null), false);
    }


    private static TaskToolInput watchInput() {
        return new TaskToolInput(TITLE, INSTRUCTION, HOURLY, null, null, null, true, List.of(), List.of(), null, null);
    }


    private Long steer(Long execution, String text, SteerState state) {
        return messages.save(ChatMessage.fromSteer(room(), user.id(), text, execution, state, null, clock.instant())).id();
    }


    /** 그 사용자 글로 시작한 실행이다. */
    private Long originOf(Long messageId) {
        Long execution = origin();
        assertThat(questions.link(execution, messageId)).isTrue();
        return execution;
    }


    private Task watch(String title, String cron) {
        UUID id = service.createWatch(user, title, INSTRUCTION, new ScheduleInput(TriggerType.CRON, cron, null, null), List.of(say(ASK)), false).task().publicId();
        return tasks.findByPublicIdAndOwnerUserIdAndKind(id, user.id(), TaskKind.WATCH).orElseThrow();
    }


    /** 사용자가 기본 대화에 쓴 글이다. */
    private Long say(String text) {
        return messages.save(ChatMessage.fromUser(room(), user.id(), text, clock.instant())).id();
    }


    private Long room() {
        return rooms.findOrCreate(user).id();
    }


    /** 기본 대화에서 도구를 부른 실행이다. */
    private Long origin() {
        Agent agent = agents.findById(rooms.findOrCreate(user).agentId()).orElseThrow();
        return executions.save(AgentExecution.builder().userId(user.id()).agentId(agent.id()).conversationId(room()).profileName(agent.hermesProfile())
            .costMode(agent.costMode()).status(ExecutionStatus.SUCCEEDED).startedAt(clock.instant()).build()).id();
    }


    /** 그 시각의 회차 하나를 끝까지 돌리고 닫은 줄을 돌려준다. */
    private TaskRun fire(Task task, int hour, String output) throws InterruptedException {
        TaskRun run = check(task, hour, output);
        starter.startQueued(clock.instant().plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }


    /** 그 시각의 확인을 끝까지 돌리고 아직 닫지 않은 줄을 돌려준다. */
    private TaskRun check(Task task, int hour, String output) throws InterruptedException {
        Instant at = BASE.plus(Duration.ofHours(hour));
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        stub().willAnswer(command -> answer(output));
        starter.startQueued(at);
        awaitIdle();
        return run;
    }


    private TaskState state(Task task) {
        return tasks.findById(task.id()).orElseThrow().state();
    }


    /** 기본 대화에 서버가 남긴 줄이다. 사용자의 글은 뺀다. */
    private List<ChatMessage> roomLines() {
        return rooms.find(user.id()).map(Conversation::id).map(messages::findByConversationIdOrderByIdAsc).orElse(List.of()).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM).toList();
    }


    private ChatMessage onlyLine() {
        assertThat(roomLines()).hasSize(1);
        return roomLines().getFirst();
    }


    private List<Map<String, Object>> notices() {
        return jdbc.queryForList("SELECT kind, target_type, target_execution_id FROM notification WHERE user_id = ?", user.id());
    }


    private static String result(String state, boolean news, String notice, String halt) {
        return "확인했다\n<watch-result>\n{\"state\":\"" + state + "\",\"notify\":" + news + ",\"notice\":" + quoted(notice)
            + ",\"source\":\"https://example.com/schedule\",\"halt\":" + quoted(halt) + "}\n</watch-result>";
    }


    private static String quoted(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
