package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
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
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Future;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 발화기가 예정 시각이 된 작업의 발화를 한 번만 만드는지 실제 DB 로 본다. 규칙은 {@code docs/features/proactive/schedule/flow.md} 의 「발화」 다.
 *
 * <p>시각은 검사가 {@link TaskFiring#fireDue} 에 넘기는 값이 정한다. 사용자는 검사마다 새로 만들어 다른 검사의 줄과 섞이지
 * 않게 한다.
 */
@BackendIntegrationTest
class TaskFiringTest {

    /** 매달 1일 서울 9시 예정 시각에서 30초 뒤다. 늦은 것으로 보지 않는 범위 안이다. */
    private static final Instant NOW = Instant.parse("2026-11-01T00:00:30Z");

    private static final Instant NOVEMBER_FIRST = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant DECEMBER_FIRST = Instant.parse("2026-12-01T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    TaskFiring firing;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final List<Long> createdUsers = new ArrayList<>();


    @BeforeEach
    void setUp() {
        clean();
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("예정 시각이 된 매달 작업은 QUEUED 하나를 만들고 다음 시각을 12월 1일로 옮기며, 다시 불러도 하나다")
    void firesMonthlyTaskOnceAndMovesNextFireAt() {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);

        int created = firing.fireDue(NOW);
        int again = firing.fireDue(NOW);

        assertThat(created).as("처음 부른 발화 수").isEqualTo(1);
        assertThat(again).as("같은 시각에 다시 부른 발화 수").isZero();
        assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(run.scheduledFor()).isEqualTo(NOVEMBER_FIRST);
            assertThat(run.ownerUserId()).isEqualTo(fixture.task().ownerUserId());
        });
        Task trigger = tasks.findById(fixture.task().id()).orElseThrow();
        assertThat(trigger.nextFireAt()).as("다음 예정 시각").isEqualTo(DECEMBER_FIRST);
        assertThat(trigger.lastFiredAt()).as("마지막 예정 시각").isEqualTo(NOVEMBER_FIRST);
    }


    @Test
    @DisplayName("두 tick이 같은 작업을 동시에 발화해도 같은 예정 시각의 기록은 하나다")
    void concurrentTicksCreateOneRun() throws Exception {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> tick = () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("tick 시작을 기다리다 만료됐다");
                }
                return firing.fireDue(NOW);
            };
            var first = pool.submit(tick);
            var second = pool.submit(tick);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(runsOf(fixture.task())).singleElement()
            .satisfies(run -> assertThat(run.scheduledFor()).isEqualTo(NOVEMBER_FIRST));
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt()).isEqualTo(DECEMBER_FIRST);
    }


    @Test
    @DisplayName("일정 수정 중 시작한 tick은 잠금 뒤 새 일정을 읽고 수정한 다음 시각을 보존한다")
    void tickWaitsForScheduleEditAndReadsItsCommittedValues() throws Exception {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> tick = new TransactionTemplate(transactionManager).execute(status -> {
                Task editing = tasks.findByIdForUpdate(fixture.task().id()).orElseThrow();
                Future<Integer> pending = pool.submit(() -> firing.fireDue(NOW));
                assertThatThrownBy(() -> pending.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                editing.reschedule(TriggerType.CRON, "0 9 1 * *", null, DECEMBER_FIRST);
                return pending;
            });
            assertThat(tick.get(10, TimeUnit.SECONDS)).isZero();
        }
        assertThat(runsOf(fixture.task())).isEmpty();
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt()).isEqualTo(DECEMBER_FIRST);
    }


    @Test
    @DisplayName("발화를 만든 뒤 다음 시각을 옮기기 전에 서버가 내려간 것처럼 되돌려도 줄은 하나이고 다음 시각만 다시 옮긴다")
    void keepsOneRunWhenNextFireAtWasNotMoved() {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        firing.fireDue(NOW);
        Task rewound = tasks.findById(fixture.task().id()).orElseThrow();
        rewound.moveNext(NOVEMBER_FIRST);
        tasks.save(rewound);

        int created = firing.fireDue(NOW);

        assertThat(created).as("되돌린 뒤 만든 발화 수").isZero();
        assertThat(runsOf(fixture.task())).as("발화 줄").hasSize(1);
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt())
            .as("다시 옮긴 다음 예정 시각")
            .isEqualTo(DECEMBER_FIRST);
    }


    @Test
    @DisplayName("cron 식이 틀린 trigger 가 실패해도 다른 trigger 는 발화하고, 실패한 trigger 는 그대로 남는다")
    void firesHealthyTriggerWhenAnotherFails() {
        Fixture broken = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        Fixture healthy = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        jdbc.update(
            "update task set cron_expr = 'not a cron' where id = ?",
            broken.task().id());

        int created = firing.fireDue(NOW);

        assertThat(created).as("만든 발화 수").isEqualTo(1);
        assertThat(runsOf(healthy.task())).as("정상 작업의 발화").hasSize(1);
        assertThat(runsOf(broken.task())).as("실패한 작업의 발화").isEmpty();
        assertThat(tasks.findById(broken.task().id()).orElseThrow().nextFireAt())
            .as("실패한 trigger 의 다음 예정 시각")
            .isEqualTo(NOVEMBER_FIRST);
    }


    @Test
    @DisplayName("사흘 늦게 부르면 RUN_ONCE 는 마지막 예정 시각 하나를 열고, SKIP 은 알림 없이 MISSED 하나를 남긴다")
    void handlesMissedRunsByPolicy() {
        Fixture runOnce = daily(MissedPolicy.RUN_ONCE);
        Fixture skip = daily(MissedPolicy.SKIP);
        Instant threeDaysLate = Instant.parse("2026-11-04T03:00:00Z");

        firing.fireDue(threeDaysLate);

        assertThat(runsOf(runOnce.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(run.scheduledFor()).as("지금 앞의 가장 늦은 예정 시각").isEqualTo(Instant.parse("2026-11-04T00:00:00Z"));
        });
        assertThat(runsOf(skip.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
            assertThat(run.reason()).isEqualTo(TaskRunReason.MISSED);
        });
        assertThat(notificationsOf(skip.task().ownerUserId())).as("놓친 발화의 알림").isEmpty();
        Instant nextDay = Instant.parse("2026-11-05T00:00:00Z");
        assertThat(tasks.findById(runOnce.task().id()).orElseThrow().nextFireAt())
            .isEqualTo(nextDay);
        assertThat(tasks.findById(skip.task().id()).orElseThrow().nextFireAt())
            .isEqualTo(nextDay);
    }


    @Test
    @DisplayName("SKIP 이어도 밀린 회차 가운데 가장 늦은 것이 유예 안이면 그 회차를 연다")
    void skipFiresLatestMissedRunWithinGrace() {
        Fixture fixture = hourlySkip();

        int created = firing.fireDue(Instant.parse("2026-11-01T01:01:00Z"));

        assertThat(created).isEqualTo(1);
        assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(run.scheduledFor()).isEqualTo(Instant.parse("2026-11-01T01:00:00Z"));
        });
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt()).isEqualTo(Instant.parse("2026-11-01T02:00:00Z"));
    }


    @Test
    @DisplayName("SKIP 은 가장 늦은 회차도 유예를 넘겼으면 첫 회차로 MISSED 하나만 남긴다")
    void skipRecordsOneMissedWhenLatestIsLateToo() {
        Fixture fixture = hourlySkip();

        firing.fireDue(Instant.parse("2026-11-01T01:02:01Z"));

        assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
            assertThat(run.reason()).isEqualTo(TaskRunReason.MISSED);
            assertThat(run.scheduledFor()).isEqualTo(NOVEMBER_FIRST);
        });
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt()).isEqualTo(Instant.parse("2026-11-01T02:00:00Z"));
    }


    @Test
    @DisplayName("멈춘 작업은 예정 시각이 지나도 발화하지 않는다")
    void doesNotFirePausedTask() {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        Task task = tasks.findById(fixture.task().id()).orElseThrow();
        task.pause();
        tasks.save(task);

        int created = firing.fireDue(NOW);

        assertThat(created).isZero();
        assertThat(runsOf(fixture.task())).isEmpty();
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt())
            .isEqualTo(NOVEMBER_FIRST);
    }


    @Test
    @DisplayName("그 사용자의 24시간 안 발화가 48개면 DAILY_LIMIT 로 건너뛰고 그 작업을 가리키는 TASK_SKIPPED 를 알린다")
    void skipsWithDailyLimitAndNotifies() {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        fillRecentRuns(fixture, 48);

        firing.fireDue(NOW);

        TaskRun fired = runs.findAll().stream()
            .filter(run -> run.scheduledFor().equals(NOVEMBER_FIRST))
            .filter(run -> run.taskId().equals(fixture.task().id()))
            .findFirst()
            .orElseThrow();
        assertThat(fired.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(fired.reason()).isEqualTo(TaskRunReason.DAILY_LIMIT);
        assertThat(notificationsOf(fixture.task().ownerUserId()))
            .singleElement()
            .satisfies(notification -> {
                assertThat(notification.kind()).isEqualTo(NotificationKind.TASK_SKIPPED);
                assertThat(notification.title()).isEqualTo("「매달 정리」 실행을 건너뛰었어요");
                assertThat(notification.body()).isEqualTo("하루 실행 횟수를 다 썼어요");
                assertThat(notification.targetType()).isEqualTo(NotificationTargetType.TASK);
                assertThat(notification.targetPublicId())
                    .isEqualTo(fixture.task().publicId());
            });
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt())
            .isEqualTo(DECEMBER_FIRST);
    }


    @Test
    @DisplayName("24시간 안 발화가 47개면 상한 전이라 QUEUED 를 만든다")
    void firesBelowDailyLimit() {
        Fixture fixture = monthly(MissedPolicy.RUN_ONCE, NOVEMBER_FIRST);
        fillRecentRuns(fixture, 47);

        firing.fireDue(NOW);

        TaskRun fired = runs.findAll().stream()
            .filter(run -> run.scheduledFor().equals(NOVEMBER_FIRST))
            .filter(run -> run.taskId().equals(fixture.task().id()))
            .findFirst()
            .orElseThrow();
        assertThat(fired.status()).isEqualTo(TaskRunStatus.QUEUED);
        assertThat(notificationsOf(fixture.task().ownerUserId())).isEmpty();
    }


    @Test
    @DisplayName("한 번 도는 작업은 발화한 뒤 다음 예정 시각이 비고 다시 발화하지 않는다")
    void clearsNextFireAtAfterOnce() {
        AppUser owner = owner();
        Agent agent = agentOf(owner);
        Task task = task(owner, agent, NotifyPolicy.ALWAYS);
        task.reschedule(TriggerType.ONCE, null, NOVEMBER_FIRST, NOVEMBER_FIRST);
        task.changeMissedPolicy(MissedPolicy.RUN_ONCE);
        tasks.save(task);

        firing.fireDue(NOW);
        firing.fireDue(NOW.plus(Duration.ofDays(1)));

        assertThat(runsOf(task))
            .singleElement()
            .satisfies(run -> assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED));
        Task stored = tasks.findById(task.id()).orElseThrow();
        assertThat(stored.nextFireAt()).as("다음 예정 시각").isNull();
        assertThat(stored.lastFiredAt()).isEqualTo(NOVEMBER_FIRST);
    }


    @Test
    @DisplayName("종료일 당일은 실행하고 다음 시각을 비운다. 작업은 켜진 채 남고 다음 날에는 실행하지 않는다")
    void firesOnEndDateAndStops() {
        Fixture fixture = until("0 9 * * *", MissedPolicy.RUN_ONCE, NOVEMBER_FIRST, "2026-11-01");

        firing.fireDue(NOW);
        int nextDay = firing.fireDue(NOW.plus(Duration.ofDays(1)));

        assertThat(nextDay).as("다음 날 만든 발화 수").isZero();
        assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(run.scheduledFor()).isEqualTo(NOVEMBER_FIRST);
        });
        Task stored = tasks.findById(fixture.task().id()).orElseThrow();
        assertThat(stored.nextFireAt()).as("다음 예정 시각").isNull();
        assertThat(stored.state()).isEqualTo(TaskState.ACTIVE);
        assertThat(stored.ended(NOW, SEOUL)).isTrue();
        assertThat(stored.lastBeforeEnd(NOVEMBER_FIRST)).as("그 발화가 마지막이다").isTrue();
    }


    @Test
    @DisplayName("서버가 멈춘 사이 종료일이 지났으면 RUN_ONCE 여도 밀린 실행을 하지 않고 알림 없이 MISSED 하나를 남긴다")
    void doesNotCatchUpAfterEndDate() {
        Fixture fixture = until("0 9 * * *", MissedPolicy.RUN_ONCE, NOVEMBER_FIRST, "2026-11-02");

        firing.fireDue(Instant.parse("2026-11-04T03:00:00Z"));

        assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
            assertThat(run.reason()).isEqualTo(TaskRunReason.MISSED);
        });
        assertThat(notificationsOf(fixture.task().ownerUserId())).isEmpty();
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt()).isNull();
    }


    @Test
    @DisplayName("서버가 종료일 안에 다시 뜨면 RUN_ONCE 는 밀린 실행을 한 번 하고 끝난다")
    void catchesUpWithinEndDate() {
        Fixture fixture = until("0 9 * * *", MissedPolicy.RUN_ONCE, NOVEMBER_FIRST, "2026-11-02");

        firing.fireDue(Instant.parse("2026-11-02T03:00:00Z"));

        assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(run.scheduledFor()).isEqualTo(Instant.parse("2026-11-02T00:00:00Z"));
        });
        assertThat(tasks.findById(fixture.task().id()).orElseThrow().nextFireAt()).isNull();
    }


    @Test
    @DisplayName("종료일 23시 59분 실행은 자정을 막 넘겨 확인해도 제때로 보고 연다. 여러 회차가 밀렸으면 종료일의 마지막 회차를 연다")
    void firesLastMinuteOfEndDateAfterMidnight() {
        Instant lastMinute = Instant.parse("2026-11-01T14:59:00Z");
        Fixture once = until("59 23 * * *", MissedPolicy.RUN_ONCE, lastMinute, "2026-11-01");
        Fixture behind = until("* * * * *", MissedPolicy.SKIP, lastMinute.minus(Duration.ofMinutes(5)), "2026-11-01");

        firing.fireDue(Instant.parse("2026-11-01T15:00:30Z"));

        for (Fixture fixture : List.of(once, behind)) {
            assertThat(runsOf(fixture.task())).singleElement().satisfies(run -> {
                assertThat(run.status()).isEqualTo(TaskRunStatus.QUEUED);
                assertThat(run.scheduledFor()).isEqualTo(lastMinute);
            });
        }
    }


    @Test
    @DisplayName("멈춰 둔 작업은 종료일이 지나도 멈춘 채이고 실행하지 않으며 끝난 것으로 본다")
    void pausedTaskEndsWithoutRunning() {
        Fixture fixture = until("0 9 * * *", MissedPolicy.RUN_ONCE, NOVEMBER_FIRST, "2026-11-01");
        Task paused = tasks.findById(fixture.task().id()).orElseThrow();
        paused.pause();
        tasks.save(paused);
        Instant after = Instant.parse("2026-11-01T15:00:00Z");

        assertThat(firing.fireDue(after)).isZero();

        Task stored = tasks.findById(paused.id()).orElseThrow();
        assertThat(stored.state()).isEqualTo(TaskState.PAUSED);
        assertThat(stored.ended(after.minusNanos(1), SEOUL)).as("종료일이 끝나기 직전").isFalse();
        assertThat(stored.ended(after, SEOUL)).as("한국 시간 자정").isTrue();
    }


    /** 종료일이 있는 작업이다. 다음 예정 시각은 {@code next} 에 멈춰 있다. */
    private Fixture until(String cron, MissedPolicy missed, Instant next, String endDate) {
        AppUser owner = owner();
        Task task = task(owner, agentOf(owner), NotifyPolicy.ALWAYS);
        task.repeatUntil(cron, LocalDate.parse(endDate), next);
        task.changeMissedPolicy(missed);
        tasks.save(task);
        return new Fixture(task);
    }


    /** 그 작업의 주인이 지금 앞 1시간에 만든 발화 {@code count} 개를 넣는다. 예정 시각은 서로 다르다. */
    private void fillRecentRuns(Fixture fixture, int count) {
        for (int i = 0; i < count; i++) {
            runs.save(TaskRun.queued(
                fixture.task().id(),
                fixture.task().ownerUserId(),
                NOVEMBER_FIRST.minus(Duration.ofDays(i + 1L)),
                NOW.minus(Duration.ofHours(1))));
        }
    }


    private Fixture monthly(MissedPolicy missed, Instant nextFireAt) {
        AppUser owner = owner();
        Agent agent = agentOf(owner);
        Task task = task(owner, agent, NotifyPolicy.ALWAYS);
        task.reschedule(TriggerType.CRON, "0 9 1 * *", null, nextFireAt);
        task.changeMissedPolicy(missed);
        tasks.save(task);
        return new Fixture(task);
    }


    /** 매일 서울 9시 작업이다. 다음 예정 시각은 11월 1일에 멈춰 있다. */
    private Fixture daily(MissedPolicy missed) {
        AppUser owner = owner();
        Agent agent = agentOf(owner);
        Task task = task(owner, agent, NotifyPolicy.ALWAYS);
        task.reschedule(TriggerType.CRON, "0 9 * * *", null, NOVEMBER_FIRST);
        task.changeMissedPolicy(missed);
        tasks.save(task);
        return new Fixture(task);
    }


    /** 매시 정각 작업이고 놓친 발화를 건너뛴다. 다음 예정 시각은 11월 1일 서울 9시에 멈춰 있다. */
    private Fixture hourlySkip() {
        AppUser owner = owner();
        Task task = task(owner, agentOf(owner), NotifyPolicy.ALWAYS);
        task.reschedule(TriggerType.CRON, "0 * * * *", null, NOVEMBER_FIRST);
        task.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(task);
        return new Fixture(task);
    }


    private static Task task(AppUser owner, Agent agent, NotifyPolicy notify) {
        return Task.create(
            owner.id(), agent.id(), "매달 정리", "지난달 기록을 보고 정리해 줘", ConversationMode.NEW_PER_RUN, notify);
    }


    private AppUser owner() {
        String email = "firing-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        createdUsers.add(user.id());
        return user;
    }


    private Agent agentOf(AppUser owner) {
        String code = "firing-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            owner.id()));
    }


    private List<TaskRun> runsOf(Task task) {
        return runs.findAll().stream()
            .filter(run -> run.taskId().equals(task.id()))
            .toList();
    }


    private List<Notification> notificationsOf(Long userId) {
        return notifications.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 100));
    }


    private void clean() {
        runs.deleteAll();
        tasks.deleteAll();
        createdUsers.forEach(userId -> notifications.deleteAll(notificationsOf(userId)));
        createdUsers.clear();
    }


    private record Fixture(Task task) {
    }
}
