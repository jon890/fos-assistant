package com.bifos.assistant.proactive;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.RunNowOutcome;
import com.bifos.assistant.task.application.dto.RunNowResult;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.task.presentation.BriefingController;
import com.bifos.assistant.task.presentation.TaskController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 「지금 실행」 이 정해 둔 발화와 같은 시작으로 한 번만 도는지 실제 DB 와 가짜 Hermes 로 본다. 규칙은 {@code docs/features/proactive/schedule/flow.md} 의
 * 「지금 실행」 이다. 도는 중인 실행은 가짜 Hermes 의 답을 붙들어 만든다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class TaskRunNowTest extends EventWatchTestSupport {

    private static final Duration UNTIL_NEXT = Duration.ofHours(5);

    @Autowired
    TaskFiring firing;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskService service;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    BriefingWebReads webSettings;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    TestPrimaryAgents primaries;

    private final CountDownLatch answered = new CountDownLatch(1);
    private Instant next;


    @BeforeEach
    void prepareRunNow() {
        primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        next = clock.instant().plus(UNTIL_NEXT);
        stub().willAnswer(command -> answer("정리한 답"));
    }


    @AfterEach
    void cleanRuns() throws InterruptedException {
        answered.countDown();
        awaitIdle();
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("누르면 한 번 돌고 다음 예정 시각은 그대로다")
    void runsOnceAndKeepsNextFire() throws Exception {
        Task task = turnTask();

        mvc().perform(post("/api/v1/tasks/{taskId}/runs", task.publicId()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.outcome").value("STARTED"))
            .andExpect(jsonPath("$.reason").isEmpty());
        settle();

        assertThat(runsOf(task)).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
            assertThat(run.scheduledFor()).isEqualTo(clock.instant());
        });
        Task after = tasks.findById(task.id()).orElseThrow();
        assertThat(after.nextFireAt()).isEqualTo(next);
        assertThat(after.cronExpr()).isEqualTo("0 9 * * *");
    }


    @Test
    @DisplayName("조건 지켜보기도 누르면 한 번 확인하고 다음 예정 시각은 그대로다")
    void runsWatchOnce() throws InterruptedException {
        Task task = scheduled(Task.watch(user.id(), agent.id(), "가상극장 표", "표가 나왔는지 본다", List.of()));

        assertThat(firing.fireNow(user, task.publicId()).outcome()).isEqualTo(RunNowOutcome.STARTED);
        settle();

        TaskRun run = runsOf(task).getFirst();
        assertThat(checks.findById(run.proactiveCheckId()).orElseThrow().trigger()).isEqualTo(CheckTrigger.WATCH);
        assertThat(tasks.findById(task.id()).orElseThrow().nextFireAt()).isEqualTo(next);
    }


    @Test
    @DisplayName("두 번 눌러도 한 번만 돈다")
    void pressedTwiceRunsOnce() throws Exception {
        Task task = turnTask();
        holdAnswer();
        CountDownLatch go = new CountDownLatch(1);

        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<RunNowResult>> presses = List.of(
                pool.submit(() -> pressAfter(go, task)), pool.submit(() -> pressAfter(go, task)));
            go.countDown();

            assertThat(List.of(presses.get(0).get(20, TimeUnit.SECONDS).outcome(), presses.get(1).get(20, TimeUnit.SECONDS).outcome()))
                .containsExactlyInAnyOrder(RunNowOutcome.STARTED, RunNowOutcome.ALREADY_RUNNING);
        }
        assertThat(runsOf(task)).hasSize(1);
    }


    @Test
    @DisplayName("이미 도는 중이면 새로 만들지 않는다")
    void runningTaskIsNotRunAgain() throws Exception {
        briefings.ensure(user.id());
        holdAnswer();
        mvc().perform(post("/api/v1/briefing/runs")).andExpect(status().isAccepted()).andExpect(jsonPath("$.outcome").value("STARTED"));
        clock.set(clock.instant().plusSeconds(60));

        mvc().perform(post("/api/v1/briefing/runs"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.outcome").value("ALREADY_RUNNING"));

        assertThat(runsOf(briefings.ensure(user.id()).orElseThrow())).hasSize(1);
    }


    @Test
    @DisplayName("브리핑이 끝나면 다음 간격을 기다리지 않고 바로 다시 실행할 수 있다")
    void endedBriefingRunsAgainAtOnce() throws InterruptedException {
        Task briefing = briefings.ensure(user.id()).orElseThrow();
        firing.fireBriefingNow(user);
        awaitIdle();
        clock.set(clock.instant().plusSeconds(1));

        assertThat(firing.fireBriefingNow(user).outcome()).isEqualTo(RunNowOutcome.STARTED);

        assertThat(runsOf(briefing)).hasSize(2);
    }


    @Test
    @DisplayName("꺼 둔 작업은 실행되지 않는다")
    void pausedTaskDoesNotRun() throws Exception {
        Task task = turnTask();
        service.pause(user, task.publicId());
        briefings.update(user, false, "07:00");

        for (var path : List.of("/api/v1/tasks/" + task.publicId() + "/runs", "/api/v1/briefing/runs")) {
            mvc().perform(post(path))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("SKIPPED"))
                .andExpect(jsonPath("$.reason").value("PAUSED"));
        }

        assertThat(count("SELECT COUNT(*) FROM task_run WHERE owner_user_id = ?")).isZero();
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("남의 작업은 실행할 수 없다")
    void othersTaskIsNotFound() throws Exception {
        Task task = turnTask();
        var other = newUser();
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(other);

        mvc(currentUser).perform(post("/api/v1/tasks/{taskId}/runs", task.publicId()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));

        assertThat(runsOf(task)).isEmpty();
    }


    @Test
    @DisplayName("사람이 누른 브리핑도 바깥 서비스를 읽기만 한다")
    void pressedBriefingOnlyReads() throws InterruptedException {
        Task briefing = briefings.ensure(user.id()).orElseThrow();
        Instant scheduled = briefing.nextFireAt();

        assertThat(firing.fireBriefingNow(user).outcome()).isEqualTo(RunNowOutcome.STARTED);
        settle();

        TaskRun run = runsOf(briefing).getFirst();
        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        ProactiveCheck check = checks.findById(run.proactiveCheckId()).orElseThrow();
        assertThat(check.trigger()).as("정해 둔 브리핑과 같은 계기").isEqualTo(CheckTrigger.BRIEFING);
        // 이 두 표시가 있는 실행의 플러그인 쓰기는 서버가 거절한다(WakeWriteBoundaryContractTest)
        Map<String, Object> marks = jdbc.queryForMap("SELECT view_only, unattended FROM agent_execution WHERE id = ?", check.rootExecutionId());
        assertThat(marks).containsEntry("VIEW_ONLY", true).containsEntry("UNATTENDED", true);
        assertThat(tasks.findById(briefing.id()).orElseThrow().nextFireAt()).isEqualTo(scheduled);
    }


    @Test
    @DisplayName("상한에 막히면 까닭이 보인다")
    void dailyLimitTellsReason() throws Exception {
        Task task = turnTask();
        Task busy = turnTask();
        for (int i = 1; i <= 48; i++) {
            runs.save(TaskRun.queued(busy.id(), user.id(), clock.instant().minusSeconds(i), clock.instant()));
        }

        mvc().perform(post("/api/v1/tasks/{taskId}/runs", task.publicId()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.outcome").value("SKIPPED"))
            .andExpect(jsonPath("$.reason").value("DAILY_LIMIT"));

        assertThat(runsOf(task)).isEmpty();
    }


    private RunNowResult pressAfter(CountDownLatch go, Task task) {
        await(go);
        return firing.fireNow(user, task.publicId());
    }


    /** 도는 실행이 테스트가 끝날 때까지 답하지 않게 한다. */
    private void holdAnswer() {
        stub().willAnswer(command -> {
            await(answered);
            return answer("정리한 답");
        });
    }


    /** 매일 9시의 예약 작업이다. 놓친 회차를 건너뛰는 설정이어도 사람이 누른 실행은 돈다. */
    private Task turnTask() {
        return scheduled(Task.create(user.id(), agent.id(), "매일 정리", "할 일을 정리해 줘", ConversationMode.SINGLE, NotifyPolicy.NEVER));
    }


    private Task scheduled(Task task) {
        task.reschedule(TriggerType.CRON, "0 9 * * *", null, next);
        task.changeMissedPolicy(MissedPolicy.SKIP);
        return tasks.saveAndFlush(task);
    }


    /** 뒤에서 도는 turn 과 살펴보기가 끝나고 그 결과를 발화 줄에 적을 때까지 기다린다. */
    private void settle() throws InterruptedException {
        awaitIdle();
        starter.startQueued(clock.instant().plusSeconds(1));
        awaitIdle();
    }


    private List<TaskRun> runsOf(Task task) {
        return runs.findAll().stream().filter(run -> run.taskId().equals(task.id())).toList();
    }


    private MockMvc mvc() {
        var currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        return mvc(currentUser);
    }


    private MockMvc mvc(CurrentUserProvider currentUser) {
        return MockMvcBuilders.standaloneSetup(
            new TaskController(new ServiceTimeProperties("Asia/Seoul"), currentUser, service, firing),
            new BriefingController(currentUser, briefings, webSettings, firing))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }
}
