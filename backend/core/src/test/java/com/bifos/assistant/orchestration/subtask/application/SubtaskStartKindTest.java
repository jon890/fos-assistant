package com.bifos.assistant.orchestration.subtask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 하위 작업의 시도가 앞 실행을 잇는지 새로 맡긴 일인지 본다(공용 사용량 하루 한도 설계의 "시작 종류"). */
class SubtaskStartKindTest {

    private static final Instant QUEUED = Instant.parse("2026-12-26T00:00:00Z");


    @Test
    @DisplayName("처음 시도는 도는 실행이 맡긴 일이고, 줄 선 뒤 돈 적이 있는 재개와 자동 재시도는 이어 하기다")
    void continuesOnlyAfterRunningSinceQueued() {
        assertThat(kind(null, false, false)).isEqualTo(StartKind.PART_OF_RUN);
        assertThat(kind(QUEUED, false, false)).isEqualTo(StartKind.CONTINUATION);
        assertThat(kind(QUEUED.plusSeconds(1), false, false)).isEqualTo(StartKind.CONTINUATION);
    }


    @Test
    @DisplayName("지시나 에이전트를 고쳐 다시 줄 세운 하위 작업은 지금 실행 번호가 남아 있어도 이어 하기가 아니다")
    void editedSubtaskIsNewlyDelegated() {
        assertThat(kind(QUEUED.minusSeconds(1), false, false)).isEqualTo(StartKind.PART_OF_RUN);
        assertThat(kind(QUEUED.minusSeconds(1), true, false)).isEqualTo(StartKind.PART_OF_RUN);
    }


    @Test
    @DisplayName("사람이 맡긴 스킬의 첫 시도와 답을 받은 손자 질문은 이어 하기다")
    void acceptedSkillAndGrandchildContinue() {
        assertThat(kind(null, true, false)).isEqualTo(StartKind.CONTINUATION);
        assertThat(kind(null, false, true)).isEqualTo(StartKind.CONTINUATION);
    }


    @Test
    @DisplayName("받을 때 계정을 정한 계획의 첫 시도는 도는 실행이 맡긴 일이 아니라 이어 하기다")
    void acceptedPlanContinues() {
        DelegatedSubtask subtask = mock(DelegatedSubtask.class);
        when(subtask.runsAsAccepted()).thenReturn(true);

        assertThat(SubtaskRunner.startKind(subtask, null, false, false)).isEqualTo(StartKind.CONTINUATION);
    }


    /** @param startedAt 줄의 지금 실행이 시작한 때. 돈 적이 없으면 null */
    private static StartKind kind(Instant startedAt, boolean unparented, boolean grandchild) {
        DelegatedSubtask subtask = mock(DelegatedSubtask.class);
        when(subtask.queuedAt()).thenReturn(QUEUED);
        if (startedAt == null) {
            when(subtask.currentExecutionId()).thenReturn(null);
            return SubtaskRunner.startKind(subtask, null, unparented, grandchild);
        }
        AgentExecution current = mock(AgentExecution.class);
        when(current.startedAt()).thenReturn(startedAt);
        when(subtask.currentExecutionId()).thenReturn(9L);
        return SubtaskRunner.startKind(subtask, current, unparented, grandchild);
    }
}
