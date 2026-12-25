package com.bifos.assistant.orchestration.subtask.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 맡긴 일이 사람이 시작하지 않은 일에서 나왔는지의 판정이다. */
class DelegatedSubtaskOriginTest {

    private static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");
    private static final Long SCHEDULED = 10L;
    private static final Long HUMAN = 20L;


    @Test
    @DisplayName("맡긴 실행이 있으면 그 실행의 값을 쓴다")
    void followsDelegatingExecution() {
        assertThat(judge(waiting("create", SCHEDULED, null))).isTrue();
        assertThat(judge(waiting("create", HUMAN, null))).isFalse();
    }


    @Test
    @DisplayName("사람이 보낸 메시지로 맡긴 일은 맡긴 실행이 없어도 사람이 시작한 일이다")
    void messageDelegationIsHuman() {
        assertThat(judge(waiting("create", null, 5L))).isFalse();
    }


    @Test
    @DisplayName("질문을 올려 따로 도는 일은 질문을 올린 실행의 값을 쓴다")
    void promotedWorkFollowsAskingExecution() {
        assertThat(judge(promoted(SCHEDULED))).isTrue();
        assertThat(judge(promoted(HUMAN))).isFalse();
    }


    @Test
    @DisplayName("맡긴 실행도 질문을 올린 실행도 알 수 없으면 사람이 시작하지 않은 일로 본다")
    void unknownOriginIsUnattended() {
        assertThat(judge(waiting("create", null, null))).isTrue();
        assertThat(judge(waiting("ask:not-a-number", null, null))).isTrue();
    }


    private static boolean judge(DelegatedSubtask subtask) {
        return subtask.startedFromUnattendedWork(id -> id == null || Set.of(SCHEDULED).contains(id));
    }


    private static DelegatedSubtask waiting(String createKey, Long originExecutionId, Long questionMessageId) {
        return DelegatedSubtask.waiting(
            null, 0, createKey, 1L, 2L, originExecutionId, questionMessageId, 3L, "이름", "할 일", List.of(), "session", null, NOW);
    }


    private static DelegatedSubtask promoted(Long executionId) {
        return DelegatedSubtask.promoted(1L, 2L, 3L, executionId, "이름", "할 일", "session", NOW);
    }
}
