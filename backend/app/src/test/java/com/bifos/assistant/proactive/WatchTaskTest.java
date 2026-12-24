package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.reply.application.port.ResumeRecords;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.application.dto.TaskToolResult;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskAgentRequests;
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
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 조건 지켜보기(docs/features/proactive/condition-watch/design.md)를 만들고, 대역 Hermes 로 확인하고, 알리고, 이어서 하고, 막히면 멈추는 데까지 본다. 사이트와 이름은
 * 모두 가상이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class WatchTaskTest extends ProactiveTestSupport {

    private static final String TITLE = "가상극장 표";
    private static final String ASK = "가상극장 토요일 저녁 표가 나오면 알려 줘. 나오면 가운데 두 자리를 예매하려 한다";
    private static final String HOURLY = "0 * * * *";

    @Autowired
    TaskAgentRequests requests;

    @Autowired
    TaskService service;

    @Autowired
    TaskRunStarter starter;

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

    private CurrentUser user;


    @BeforeEach
    void prepareWatch() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primaries.make(user, newAgent(user));
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", user.id());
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
        assertThat(create(TITLE, HOURLY).body()).containsEntry("status", "exists");
    }


    @Test
    @DisplayName("켜진 되풀이 작업과 합쳐 48번을 넘으면 거절하고 남은 횟수와 지켜보는 일을 돌려주며, 남은 횟수 안이면 만든다")
    void sharesDailyLimit() {
        ScheduleInput fortyTimes = new ScheduleInput(TriggerType.CRON, "0,30 0-19 * * *", null, null);
        service.create(user, new TaskInput("보통 작업", "정리해 줘", fortyTimes, null, null, null, null));

        TaskToolResult refused = create(TITLE, HOURLY);
        assertThat(refused.error()).isTrue();
        assertThat(refused.body()).containsEntry("status", "daily_limit").containsEntry("daily_used", 40).containsEntry("daily_remaining", 8)
            .containsEntry("watches", List.of());
        assertThat(service.overview(user).tasks()).hasSize(1);

        assertThat(create(TITLE, "0 */3 * * *").body()).containsEntry("status", "created");
        assertThat(create("다른 일", "0 9 * * *").body().get("watches")).asList().singleElement()
            .satisfies(item -> assertThat((Map<String, Object>)item).containsEntry("title", TITLE).containsEntry("daily_runs", 8).containsKey("created"));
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
        TaskToolResult narrowed = requests.update(user, "다른 일", new TaskToolInput(null, null, "*/15 * * * *", null, null));
        assertThat(narrowed.body()).containsEntry("status", "daily_limit");
        TaskToolResult once = requests.update(user, "다른 일", new TaskToolInput(null, null, null, "2027-01-02T09:00", null));
        assertThat(once.body()).containsEntry("status", "invalid_schedule");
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
        assertThat(sent.input()).contains(ASK, "표가 없다 8", "<external-data", "아직 알린 적이 없다");
        assertThat(sent.instructions()).contains("<watch-result>", "좌석을 잡거나");
        assertThat(checks.findAll().stream().filter(check -> check.userId().equals(user.id()))).allSatisfy(check -> {
            assertThat(check.trigger()).isEqualTo(CheckTrigger.WATCH);
            assertThat(check.writesAllowed()).as("보기만 한다").isFalse();
            assertThat(executions.findById(check.rootExecutionId()).orElseThrow().unattended()).as("사용자가 없는 실행이다").isTrue();
        });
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
    @DisplayName("이어서 하기는 두 번 눌러도 한 번만 시작하고, 취소하면 다시 누를 수 있다. 화면에서 읽은 글만 바깥 자료로 감싼다")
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
        assertThat(wrapped).contains("토요일 저녁 표가 두 장 있다", "https://example.com/schedule").doesNotContain(ASK);
        assertThat(section.substring(0, section.indexOf("<external-data"))).contains(ASK);
        assertThat(section).contains("지금도 그런지 확인하고", "승인을 받는다");

        events.publishEvent(new PendingResumeCancelled(line.conversationId(), user.id(), ResumeRef.watch(line.id())));
        assertThat(resumes.resume(user, line.id()).outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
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
        assertThat(refused.error()).isTrue();
        assertThat(refused.body()).containsEntry("status", "site_blocked");
        assertThat(state(task)).isEqualTo(TaskState.PAUSED);

        Task other = watch("가상극장 다른 회차", "0 9 * * *");
        fire(other, 1, result("같은 사이트라 열지 않았다", false, null, null));
        assertThat(stub().received().getLast().input()).contains(TITLE, "비정상 접근이라고 안내했다");

        assertThat(requests.setPaused(user, TITLE, false, false).body()).containsEntry("status", "active");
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


    private TaskToolResult create(String title, String cron) {
        Long origin = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM agent_execution WHERE user_id = ?", Long.class, user.id());
        if (origin == 0) {
            origin = originExecution();
        }
        return requests.create(user, origin, new TaskToolInput(title, ASK, cron, null, null, true));
    }


    private Task watch(String title, String cron) {
        UUID id = service.createWatch(user, title, ASK, new ScheduleInput(TriggerType.CRON, cron, null, null)).task().publicId();
        return tasks.findByPublicIdAndOwnerUserIdAndKind(id, user.id(), TaskKind.WATCH).orElseThrow();
    }


    /** 만들기를 부른 실행이다. 매일 깨우기 한 번을 돌려 만든다. */
    private Long originExecution() {
        try {
            Long checkId = wake(user, newAgent(user), nothingNewOutput());
            return checks.findById(checkId).map(ProactiveCheck::rootExecutionId).orElseThrow();
        } catch (InterruptedException ex) {
            throw new IllegalStateException(ex);
        }
    }


    /** 그 시각의 회차 하나를 끝까지 돌리고 닫은 줄을 돌려준다. */
    private TaskRun fire(Task task, int hour, String output) throws InterruptedException {
        Instant at = BASE.plus(Duration.ofHours(hour));
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        stub().willAnswer(command -> answer(output));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }


    private TaskState state(Task task) {
        return tasks.findById(task.id()).orElseThrow().state();
    }


    private List<ChatMessage> roomLines() {
        return rooms.find(user.id()).map(Conversation::id).map(messages::findByConversationIdOrderByIdAsc).orElse(List.of());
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
