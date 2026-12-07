package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 시작 전 계획 줄({@code PLANNED})이 지금 차례 정하기와 훑기에서 시작되지 않고, 접기와 기한 정리가 계획 줄만 바꾸는 것을 고정한다
 * (docs/features/agent/plan-preview/design.md 의 「계획 저장」, 「기한」, 「접기」).
 */
@BackendIntegrationTest
class WorkPlanRowsTest extends SubtaskTestSupport {

    private static final String PLAN_JSON = "{\"v\":1,\"questions\":[],\"known\":[],\"steps\":[{\"summary\":\"찾는다\"}],\"loginCheck\":false}";

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    SubtaskTexts texts;


    /** 남은 계획 줄을 접어 공통 정리가 끝 상태를 기다리다 멈추지 않게 한다. 하위 클래스의 정리가 먼저 돈다. */
    @AfterEach
    void foldLeftPlans() {
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
    }


    @Test
    @DisplayName("계획 줄은 차례 정하기와 1분 훑기가 지나도 PLANNED 이고 실행이 없으며 4자리 셈에 들지 않는다")
    void plannedRowsAreNeverStarted() {
        AgentExecution origin = originTurn();
        Long workId = plan(origin, Instant.now(), 2);

        scheduler.schedule(dad.id());
        scheduler.sweepOnce();

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.PLANNED, SubtaskStatus.PLANNED);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(workId)).allSatisfy(row -> assertThat(row.currentExecutionId()).isNull());
        assertThat(subtasks.countRunningSlots(dad.id())).isZero();
        assertThat(submitted("[P1]")).as("대역 Hermes 에 지시가 가지 않는다").isFalse();
        assertThat(row(workId, 0).workFinishedAt()).as("계획은 마무리한 일이 아니다").isNull();
    }


    @Test
    @DisplayName("계획 JSON 은 이름과 같은 key 로 감싸 저장하고 SubtaskTexts.plan 으로 풀린다")
    void sealsPlanJsonWithTextKey() {
        Long workId = plan(originTurn(), Instant.now(), 1);

        DelegatedSubtask first = row(workId, 0);

        assertThat(first.textKeyId()).isNotNull();
        assertThat(first.workPlanText()).doesNotContain("찾는다");
        assertThat(texts.plan(first)).contains(PLAN_JSON);
        assertThat(store.name(first)).isEqualTo("[P1] 이름");
    }


    @Test
    @DisplayName("계획 접기는 PLANNED 줄만 UNSTARTED 로 바꾸고 마무리 시각을 적으며 진행 중인 일은 건드리지 않는다")
    void foldsOnlyPlannedRows() {
        AgentExecution origin = originTurn();
        Long planId = plan(origin, Instant.now(), 2);
        Long running = create(origin, step(held("[R1]")));
        eventually(() -> row(running, 0).status() == SubtaskStatus.RUNNING, "진행 중인 일이 돈다");

        Integer folded = transactions.execute(status -> subtasks.foldPlan(planId, now()));
        Integer notPlan = transactions.execute(status -> subtasks.foldPlan(running, now()));

        assertThat(folded).isEqualTo(2);
        assertThat(notPlan).isZero();
        assertThat(statuses(planId)).containsExactly(SubtaskStatus.UNSTARTED, SubtaskStatus.UNSTARTED);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(planId))
            .allSatisfy(row -> assertThat(row.workFinishedAt()).isNotNull().isEqualTo(row.endedAt()));
        assertThat(row(running, 0).status()).isEqualTo(SubtaskStatus.RUNNING);
        release("[R1]");
    }


    @Test
    @DisplayName("기한 정리는 만든 지 24시간이 지난 계획과 누른 지 24시간이 지난 시작 중 계획만 접고, 접힌 계획만 남은 사용자는 훑기 대상에서 빠진다")
    void expiresOnlyPlansPastDeadline() {
        AgentExecution origin = originTurn();
        Instant now = now();
        Long stale = plan(origin, now.minus(Duration.ofHours(25)), 1);
        Long fresh = plan(origin, now.minus(Duration.ofHours(23)), 1);
        Long starting = plan(origin, now.minus(Duration.ofHours(30)), 1);
        jdbc.update("UPDATE delegated_subtask SET start_requested_at = ? WHERE work_id = ?", Timestamp.from(now.minus(Duration.ofHours(1))), starting);

        Integer expired = transactions.execute(status -> subtasks.expirePlans(dad.id(), now.minus(Duration.ofHours(24)), now));

        assertThat(expired).isEqualTo(1);
        assertThat(statuses(stale)).containsExactly(SubtaskStatus.UNSTARTED);
        assertThat(statuses(fresh)).containsExactly(SubtaskStatus.PLANNED);
        assertThat(statuses(starting)).as("누른 때부터 센다").containsExactly(SubtaskStatus.PLANNED);

        transactions.execute(status -> subtasks.expirePlans(dad.id(), now.plus(Duration.ofDays(2)), now));
        assertThat(subtasks.findUsersWithOpenWork(Arrays.stream(SubtaskStatus.values()).filter(SubtaskStatus::terminal).toList()))
            .doesNotContain(dad.id());
    }


    /** 계획 줄 {@code count} 개인 일을 저장한다. 계획 서비스 없이 저장소로 바로 둔다. */
    private Long plan(AgentExecution origin, Instant plannedAt, int count) {
        Instant at = plannedAt.truncatedTo(ChronoUnit.MICROS);
        String key = "plan-" + UUID.randomUUID();
        return transactions.execute(status -> {
            Long workId = null;
            for (int seq = 0; seq < count; seq++) {
                String mark = "[P" + (seq + 1) + "]";
                DelegatedSubtask row = subtasks.saveAndFlush(DelegatedSubtask.waiting(workId, seq, key + ":" + seq, dad.id(),
                    origin.conversationId(), origin.id(), null, worker.id(), mark + " 이름", mark + " 를 한다", List.of(),
                    RunSession.newSessionId(), null, at).planned(PLAN_JSON, at));
                if (workId == null) {
                    row.joinWork(row.id());
                    workId = row.id();
                }
                texts.seal(row);
            }
            subtasks.flush();
            return workId;
        });
    }


    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
