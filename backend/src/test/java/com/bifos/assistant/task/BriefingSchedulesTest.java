package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 아침 브리핑 일정은 사용자마다 하나이고 기본으로 켜진 07:00 이다(docs/features/chat/single-chat-ui/spec.md 의 REQ11). */
@BackendIntegrationTest
class BriefingSchedulesTest {

    /** Asia/Seoul 2026-12-01 06:00 이다. */
    private static final Instant NOW = Instant.parse("2026-11-30T21:00:00Z");

    @Autowired
    BriefingSchedules briefings;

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
    TestPrimaryAgents primaries;

    @Autowired
    TestClock clock;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    private CurrentUser owner;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        clean();
        owner = member();
        primaries.make(owner, agentOf(owner));
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("기존 사용자도 켜짐 07:00(Asia/Seoul) 줄 하나를 받고, 다시 불러도 줄이 늘지 않는다")
    void ensuresOneActiveRowAtSeven() {
        briefings.ensure(owner.id());
        briefings.ensure(owner.id());

        List<Task> rows = briefingsOf(owner.id());
        assertThat(rows).singleElement().satisfies(task -> {
            assertThat(task.state()).isEqualTo(TaskState.ACTIVE);
            assertThat(task.cronExpr()).isEqualTo("0 7 * * *");
            assertThat(task.timeZone()).isEqualTo("Asia/Seoul");
            assertThat(task.nextFireAt()).isEqualTo(Instant.parse("2026-11-30T22:00:00Z"));
        });
        BriefingSetting setting = briefings.get(owner);
        assertThat(setting.enabled()).isTrue();
        assertThat(setting.time()).isEqualTo("07:00");
    }


    @Test
    @DisplayName("끈 브리핑은 다시 만들기를 불러도 꺼진 채다")
    void keepsPausedRow() {
        briefings.update(owner, false, "07:00");

        briefings.ensure(owner.id());

        assertThat(briefingsOf(owner.id())).singleElement()
            .extracting(Task::state)
            .isEqualTo(TaskState.PAUSED);
        assertThat(briefings.get(owner).nextFireAt()).isNull();
    }


    @Test
    @DisplayName("평가 전용 사용자와 기본 비서가 없는 사용자에게는 만들지 않는다")
    void skipsEvaluationAndUsersWithoutPrimary() {
        CurrentUser evaluation = member();
        primaries.make(evaluation, agentOf(evaluation));
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), NOW));
        CurrentUser lonely = member();

        assertThat(briefings.ensure(evaluation.id())).isEmpty();
        assertThat(briefings.ensure(lonely.id())).isEmpty();
        assertThat(briefingsOf(evaluation.id())).isEmpty();
        assertThat(briefingsOf(lonely.id())).isEmpty();
    }


    @Test
    @DisplayName("시각을 08:30 으로 바꾸면 다음 예정 시각을 다시 계산한다")
    void reschedulesOnUpdate() {
        BriefingSetting saved = briefings.update(owner, true, "08:30");

        assertThat(saved.time()).isEqualTo("08:30");
        assertThat(saved.nextFireAt()).isEqualTo(Instant.parse("2026-11-30T23:30:00Z"));
    }


    @Test
    @DisplayName("하루 발화 상한에 닿은 사용자도 브리핑은 발화하고, 브리핑 발화는 그 수에 들지 않는다")
    void briefingIgnoresDailyLimit() {
        Task briefing = briefings.ensure(owner.id()).orElseThrow();
        Task turn = Task.create(owner.id(), briefing.agentId(), "다른 작업", "알린다", ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        turn.reschedule(TriggerType.CRON, "0 9 * * *", null, ZoneId.of("Asia/Seoul"), Instant.parse("2026-12-01T00:00:00Z"));
        turn.changeMissedPolicy(MissedPolicy.SKIP);
        Task other = tasks.save(turn);
        for (int i = 0; i < 48; i++) {
            runs.save(TaskRun.queued(other.id(), owner.id(), NOW.minusSeconds(60L * (i + 1)), NOW.minusSeconds(60)));
        }

        clock.set(Instant.parse("2026-11-30T22:00:30Z"));
        firing.fireDue(clock.instant());

        assertThat(runs.findAll()).filteredOn(run -> run.taskId().equals(briefing.id()))
            .singleElement()
            .extracting(TaskRun::status)
            .isEqualTo(TaskRunStatus.QUEUED);
        assertThat(runs.countRecentExcludingKind(owner.id(), NOW.minusSeconds(86_400), TaskRunStatus.SKIPPED, TaskKind.BRIEFING))
            .isEqualTo(48);
    }


    @Test
    @DisplayName("첫 로그인처럼 사용자 저장 트랜잭션 안에서 부르면 커밋 뒤 새 트랜잭션에서 줄을 만든다")
    void ensuresAfterCommit() throws InterruptedException {
        transactions.executeWithoutResult(status -> {
            briefings.ensureAfterCommit(owner.id());
            assertThat(briefingsOf(owner.id())).as("커밋 전에는 만들지 않는다").isEmpty();
        });
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(briefingsOf(owner.id())).singleElement().extracting(Task::state).isEqualTo(TaskState.ACTIVE);
    }


    @Test
    @DisplayName("끈 브리핑은 7시 tick 에 발화 줄을 만들지 않고, 놓친 7시는 MISSED 로 건너뛴다")
    void pausedDoesNotFireAndMissedIsSkipped() {
        briefings.update(owner, false, "07:00");
        clock.set(Instant.parse("2026-11-30T22:00:30Z"));
        firing.fireDue(clock.instant());
        assertThat(runs.findAll()).isEmpty();

        briefings.update(owner, true, "07:00");
        // 다음 07:00(2026-12-01T22:00Z)보다 30분 늦게 서버가 돈다.
        clock.set(Instant.parse("2026-12-01T22:30:00Z"));
        firing.fireDue(clock.instant());

        assertThat(runs.findAll()).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
            assertThat(run.reason()).isEqualTo(TaskRunReason.MISSED);
        });
    }


    private List<Task> briefingsOf(Long userId) {
        return tasks.findAll().stream()
            .filter(task -> task.kind() == TaskKind.BRIEFING && userId.equals(task.ownerUserId()))
            .toList();
    }


    private void clean() {
        runs.deleteAll();
        tasks.deleteAll();
    }


    private CurrentUser member() {
        String email = "briefing-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser user) {
        String code = "br-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, user.id()));
    }
}
