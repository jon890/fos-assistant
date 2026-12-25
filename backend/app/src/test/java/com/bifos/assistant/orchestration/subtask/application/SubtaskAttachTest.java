package com.bifos.assistant.orchestration.subtask.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 하위 작업 실행 줄을 줄에 붙이는 것은 그 줄이 아직 실행 중일 때뿐이다(multi-task-card 설계 「실패와 일관성」). */
@BackendIntegrationTest
class SubtaskAttachTest {

    /** 다른 검사가 남긴 줄과 섞이지 않게 이 검사만 쓰는 큰 번호다. */
    private static final AtomicLong NEXT_ID = new AtomicLong(97_400_000L);

    @Autowired
    SubtaskAttempts attempts;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    SubtaskExecutionRepository subtaskExecutions;

    @Autowired
    JdbcTemplate jdbc;

    private final Long userId = NEXT_ID.incrementAndGet();


    /** 붙인 실행은 {@code RUNNING} 으로 남는다. 도는 하위 작업 실행이 없어지기를 기다리는 다른 검사가 멈추지 않게 만든 줄을 지운다. */
    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM delegated_subtask WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM agent_execution WHERE user_id = ?", userId);
    }


    @Test
    @DisplayName("다시 줄 섰거나 새 시도가 시작된 뒤 앞 시도의 늦은 실행과 실패는 새 시도를 바꾸지 않고, 지금 시도의 실행만 하위 작업과 함께 적힌다")
    void attachesOnlyWhileRunning() {
        DelegatedSubtask row = subtasks.saveAndFlush(DelegatedSubtask.waiting(
            NEXT_ID.incrementAndGet(), 0, "attach-" + UUID.randomUUID(), userId, 1L, 1L, null, 1L, "이름", "지시", List.of(),
            "fos-" + UUID.randomUUID(), null, Instant.parse("2026-12-04T00:00:00Z")));
        Long late = execution();

        Instant firstAttempt = row.updatedAt();
        assertThat(attempts.attach(userId, row.id(), late, firstAttempt)).as("다시 줄 선 줄").isFalse();
        assertThat(subtaskExecutions.findSubtaskId(late)).isNull();
        assertThat(subtasks.findById(row.id()).orElseThrow().currentExecutionId()).isNull();

        // 훑기가 다시 줄 세운 뒤 새 시도를 시작했다. 앞 시도의 늦은 실행은 새 시도에도 붙지 않는다.
        Instant secondAttempt = firstAttempt.plusSeconds(60);
        jdbc.update("update delegated_subtask set status = 'RUNNING', updated_at = ? where id = ?",
            Timestamp.from(secondAttempt), row.id());
        assertThat(attempts.attach(userId, row.id(), late, firstAttempt)).as("앞 시도의 늦은 실행").isFalse();
        assertThat(subtaskExecutions.findSubtaskId(late)).isNull();

        // 앞 시도가 실행 줄을 만들지 못하고 끝나도 새 시도를 실패로 바꾸거나 다시 줄 세우지 않는다.
        attempts.endBeforeRun(userId, row.id(), SubtaskStatus.FAILED, firstAttempt);
        attempts.requeue(userId, row.id(), firstAttempt);
        assertThat(subtasks.findById(row.id()).orElseThrow().status()).as("앞 시도가 끝난 뒤").isEqualTo(SubtaskStatus.RUNNING);

        Long current = execution();
        assertThat(attempts.attach(userId, row.id(), current, secondAttempt)).as("지금 시도의 실행").isTrue();
        assertThat(subtaskExecutions.findSubtaskId(current)).isEqualTo(row.id());
        assertThat(subtasks.findById(row.id()).orElseThrow().currentExecutionId()).isEqualTo(current);
    }


    private Long execution() {
        Long id = NEXT_ID.incrementAndGet();
        jdbc.update("""
            insert into agent_execution (id, user_id, profile_name, cost_mode, status, started_at, event_observation)
            values (?, ?, 'attach-test', 'SUBSCRIPTION', 'RUNNING', current_timestamp, 'UNKNOWN')
            """, id, userId);
        return id;
    }
}
