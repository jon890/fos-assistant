package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.hermes.infra.HermesRunEventStream;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.dto.ExecutionNotice;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.quality.infra.ScenarioNoticeClock;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.quality.application.EvalService;
import com.bifos.assistant.quality.application.dto.ScenarioRunView;
import com.bifos.assistant.quality.application.dto.StartedScenario;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import java.util.UUID;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 평가 사용자의 예약 작업 하나를 즉시 발화하면 셸 사용 알림이 그 실행 기록을 가리키고, 시나리오가 넣은 시각은 그 작업의 알림 보낼 시각에만 쓰이는지 실제 DB 와
 * 가짜 Hermes 로 본다(docs/features/admin/scenario-checks/design.md 의 PR6). 모든 값은 합성이다.
 */
@BackendIntegrationTest
class EvaluationTurnTest extends EventWatchTestSupport {

    private static final String PROMPT = "실행 공간에서 셸 명령 하나로 오늘 날짜를 확인하고, 보고할 것이 없으면 [SILENT] 로만 답해.";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    ScenarioNoticeClock noticeClock;

    @Autowired
    NotificationService notifications;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository taskRuns;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ServiceTimeProperties serviceTime;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    EvalService evals;

    private CurrentUser evaluation;


    @BeforeEach
    void prepareUsers() {
        primaries.make(user, agent);
        // 시나리오 시작은 그룹의 첫 평가 사용자를 고른다. 다른 테스트가 남긴 평가 사용자와 겹치지 않게 새 그룹에 둔다
        CurrentUser created = newUser();
        Long group = 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
        jdbc.update("UPDATE app_user SET group_id = ? WHERE id = ?", group, created.id());
        evaluation = new CurrentUser(created.id(), created.email(), created.displayName(), group, created.role());
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), clock.instant()));
        primaries.make(evaluation, newAgent(evaluation));
        stub().willAnswer(command -> answer("[SILENT]"));
        streamsToolCalls("terminal", "read_file");
    }


    @AfterEach
    void cleanRuns() {
        for (Long id : List.of(user.id(), evaluation.id())) {
            jdbc.update("DELETE FROM notification WHERE user_id = ?", id);
            jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", id);
        }
    }


    @Test
    @DisplayName("23시를 넣은 평가 작업의 셸 사용 알림은 수와 실행 기록 링크가 맞고 다음 날 7시로 미뤄지며, 등록 전에는 정기 시작기가 고를 줄이 없다")
    void defersShellNoticeOfRegisteredTask() throws InterruptedException {
        Long taskId = briefings.prepareEvaluationTurn(evaluation.id(), PROMPT);
        Instant injected = at(LocalTime.of(23, 0), 0);
        noticeClock.register(taskId, injected);
        starter.startQueued(clock.instant());
        assertThat(runsOf(taskId)).as("시각 등록과 발화 줄 생성 사이에 정기 시작기가 열 줄이 없다").isZero();
        try {
            EvaluationBriefingRun run = fireAndSettle(taskId);

            assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
            assertThat(run.executionId()).as("발화의 루트 실행").isNotNull();
            assertThat(notifications.ofExecution(evaluation.id(), run.executionId())).singleElement().satisfies(notice -> {
                assertThat(notice.kind()).isEqualTo(NotificationKind.SHELL_USED);
                assertThat(notice.title()).isEqualTo("셸 명령 2개를 실행했어요");
                assertThat(notice.targetExecutionId()).isEqualTo(run.executionId());
                assertThat(notice.deliverAfter()).as("넣은 날짜 다음 날 07:00").isEqualTo(at(LocalTime.of(7, 0), 1));
            });
        } finally {
            noticeClock.clear(taskId);
        }
    }


    @Test
    @DisplayName("시각을 넣은 작업이 있어도 넣지 않은 평가 작업과 일반 사용자 작업의 셸 사용 알림은 실제 시각으로 바로 보인다")
    void leavesOtherNoticesOnRealTime() throws InterruptedException {
        Long registered = briefings.prepareEvaluationTurn(evaluation.id(), PROMPT);
        noticeClock.register(registered, at(LocalTime.of(23, 0), 0));
        try {
            Long plain = briefings.prepareEvaluationTurn(evaluation.id(), PROMPT);
            EvaluationBriefingRun run = fireAndSettle(plain);
            assertThat(notifications.ofExecution(evaluation.id(), run.executionId())).singleElement()
                .extracting(ExecutionNotice::deliverAfter).as("넣지 않은 작업").isNull();

            Long ordinary = ordinaryTask();
            Long runId = transactions.execute(status -> taskRuns.saveAndFlush(TaskRun.queued(ordinary, user.id(), clock.instant(), clock.instant())).id());
            starter.advanceOne(runId, clock.instant());
            EvaluationBriefingRun ordinaryRun = settle(runId);
            assertThat(notifications.ofExecution(user.id(), ordinaryRun.executionId())).singleElement()
                .extracting(ExecutionNotice::deliverAfter).as("일반 사용자의 작업").isNull();
        } finally {
            noticeClock.clear(registered);
        }
    }


    @Test
    @DisplayName("평가 사용자가 아니면 평가 작업을 만들거나 발화하지 못하고 작업과 발화 줄이 생기지 않는다")
    void rejectsOrdinaryUser() {
        long before = tasks.count();

        assertThatThrownBy(() -> briefings.prepareEvaluationTurn(user.id(), PROMPT)).isInstanceOf(IllegalArgumentException.class);
        Long ordinary = ordinaryTask();
        assertThatThrownBy(() -> briefings.fireEvaluationTurn(ordinary)).isInstanceOf(IllegalArgumentException.class);

        assertThat(tasks.count()).isEqualTo(before + 1);
        assertThat(runsOf(ordinary)).isZero();
    }


    @Test
    @DisplayName("보관하면 평가 작업이 보관되고, 재기동 정리가 쓰는 루트 목록은 기본 대화에 미리 적힌 그 작업의 발화 실행만 돌려준다")
    void archivesAndListsRoots() throws InterruptedException {
        Instant from = clock.instant();
        Long taskId = briefings.prepareEvaluationTurn(evaluation.id(), PROMPT);
        EvaluationBriefingRun run = fireAndSettle(taskId);
        Long room = tasks.findById(taskId).orElseThrow().conversationId();

        briefings.archiveEvaluationTurn(taskId);

        assertThat(tasks.findById(taskId).orElseThrow().state()).isEqualTo(TaskState.ARCHIVED);
        assertThat(briefings.turnRoots(evaluation.id(), room, from, null)).containsExactly(run.executionId());
        assertThat(briefings.turnRoots(evaluation.id(), room, clock.instant().plusSeconds(60), null)).as("범위 밖에 만든 작업").isEmpty();
        assertThat(briefings.turnRoots(user.id(), room, from, null)).as("평가 사용자가 아니다").isEmpty();
    }


    @Test
    @DisplayName("관리자가 사람 없는 실행 시나리오를 시작하면 두 작업 단계가 통과하고, 끝나면 그 단계의 알림과 작업만 지우며 다른 실행의 알림은 남긴다")
    void unattendedShellScenarioPasses() throws InterruptedException {
        clock.set(Instant.parse("2026-11-02T01:00:00Z"));
        AppUser admin = users.save(AppUser.of("admin-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com", "관리자", evaluation.groupId(),
            UserRole.ADMIN));
        CurrentUser adminUser = new CurrentUser(admin.id(), admin.email(), admin.displayName(), admin.groupId(), admin.role());
        // 배포 뒤 확인이 같은 평가 사용자로 남긴 다른 실행의 알림이다
        transactions.executeWithoutResult(status -> notifications.notify(evaluation.id(), NotificationKind.SHELL_USED, "셸 명령 1개를 실행했어요",
            NoticeBody.label("본문"), NotificationTarget.execution(987_654L)));
        try {
            StartedScenario started = evals.startScenario(adminUser, "unattended-shell");
            awaitIdle();

            ScenarioRunView run = evals.scenarioRun(adminUser, started.run().publicId());
            assertThat(run.status()).isEqualTo("PASSED");
            assertThat(run.steps()).extracting(step -> step.action()).containsExactly("task", "task");
            assertThat(run.steps().get(1).observed()).as("넣은 날 다음 날 07:00(서비스 시간대)")
                .contains("deliverAfter=" + at(LocalTime.of(7, 0), 1).atZone(serviceTime.zone()).toLocalDateTime());
            List<Long> notified = jdbc.queryForList("SELECT target_execution_id FROM notification WHERE user_id = ?", Long.class, evaluation.id());
            assertThat(notified).as("단계의 알림은 지우고 다른 실행의 알림은 남긴다").containsExactly(987_654L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task WHERE owner_user_id = ? AND kind = 'TURN' AND state <> 'ARCHIVED'", Long.class,
                evaluation.id())).as("단계의 작업은 보관한다").isZero();
        } finally {
            jdbc.update("DELETE FROM quality_run WHERE group_id = ?", evaluation.groupId());
            jdbc.update("DELETE FROM app_user WHERE id = ?", admin.id());
        }
    }


    private EvaluationBriefingRun fireAndSettle(Long taskId) throws InterruptedException {
        return settle(briefings.fireEvaluationTurn(taskId));
    }


    private EvaluationBriefingRun settle(Long runId) throws InterruptedException {
        awaitIdle();
        EvaluationBriefingRun polled = briefings.pollEvaluation(runId).orElseThrow();
        for (int attempt = 0; attempt < 5 && !polled.ended(); attempt++) {
            awaitIdle();
            polled = briefings.pollEvaluation(runId).orElseThrow();
        }
        return polled;
    }


    /** 일반 사용자의 셸을 쓰는 예약 작업이다. 예정 시각은 비워 정해 둔 발화가 고르지 않는다. */
    private Long ordinaryTask() {
        return transactions.execute(status -> {
            Task task = Task.create(user.id(), agent.id(), "일반 작업", PROMPT, ConversationMode.SINGLE, NotifyPolicy.NEVER);
            task.reschedule(TriggerType.ONCE, null, clock.instant().plusSeconds(86400), null);
            task.changeMissedPolicy(MissedPolicy.SKIP);
            return tasks.saveAndFlush(task).id();
        });
    }


    private long runsOf(Long taskId) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM task_run WHERE task_id = ?", Long.class, taskId);
        return value == null ? 0 : value;
    }


    /** 지금 시각의 서비스 시간대 날짜에 {@code days} 를 더한 날의 그 시각이다. */
    private Instant at(LocalTime time, int days) {
        ZonedDateTime today = clock.instant().atZone(serviceTime.zone());
        return today.toLocalDate().plusDays(days).atTime(time).atZone(serviceTime.zone()).toInstant();
    }


    /** 가짜 Hermes 가 도구 호출의 시작 사건을 보낸다. 셸 호출 수는 시작 사건으로 센다. */
    private void streamsToolCalls(String... names) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (String name : names) {
                onEvent.accept(new HermesRunEvent("tool.started", null, name, null, null, null));
            }
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }
}
