package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.BROWSER_WAIT;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.NEEDS_ACTION;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.QUEUED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.RUNNING;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.SKIPPED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.STOPPED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.SUCCEEDED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.WAITING_PREVIOUS;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 줄 상태와 일 카드 상태 계산을 줄 상태 조합마다 본다(multi-task-card 설계 「하위 작업의 상태」 의 줄 상태 표, 스펙 REQ5, DECISION20). */
class WorkCardStateTest {

    @Test
    @DisplayName("저장 상태와 앞 하위 작업, 사람 손으로 줄 상태를 정한다")
    void lineStates() {
        assertThat(WorkCardState.line(SubtaskStatus.RUNNING, List.of(), false)).isEqualTo(RUNNING);
        assertThat(WorkCardState.line(SubtaskStatus.PAUSED, List.of(), true)).isEqualTo(NEEDS_ACTION);
        assertThat(WorkCardState.line(SubtaskStatus.PAUSED, List.of(), false)).as("승인한 실행만 도는 멈춤").isEqualTo(RUNNING);
        assertThat(WorkCardState.line(SubtaskStatus.BROWSER_WAIT, List.of(), false)).isEqualTo(BROWSER_WAIT);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.SUCCEEDED), false)).isEqualTo(QUEUED);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.SUCCEEDED, SubtaskStatus.RUNNING), false))
            .isEqualTo(WAITING_PREVIOUS);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.FAILED), false)).isEqualTo(SKIPPED);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.STOPPED), false)).isEqualTo(STOPPED);
        assertThat(WorkCardState.line(SubtaskStatus.SKIPPED, List.of(), false)).isEqualTo(SKIPPED);
    }


    @Test
    @DisplayName("확인 필요가 앞서고, 기다리는 줄만 남거나 결과를 정리하는 중이면 진행 중이다")
    void openCards() {
        assertThat(card(List.of(RUNNING, NEEDS_ACTION, SUCCEEDED), false, false)).isEqualTo(TaskCardState.NEEDS_ACTION);
        assertThat(card(List.of(QUEUED, WAITING_PREVIOUS), false, false)).isEqualTo(TaskCardState.RUNNING);
        assertThat(card(List.of(SUCCEEDED, SUCCEEDED), false, true)).isEqualTo(TaskCardState.RUNNING);
    }


    @Test
    @DisplayName("모두 끝나면 끝남이 있을 때 끝남, 실패나 못 함만 있으면 실패, 그만둠만 있거나 일을 그만뒀으면 그만둠이다")
    void finishedCards() {
        assertThat(card(List.of(SUCCEEDED, SubtaskLineState.FAILED, SKIPPED), false, false)).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(card(List.of(SubtaskLineState.FAILED, SKIPPED), false, false)).isEqualTo(TaskCardState.FAILED);
        assertThat(card(List.of(STOPPED, STOPPED), false, false)).isEqualTo(TaskCardState.STOPPED);
        assertThat(card(List.of(SUCCEEDED, STOPPED), true, false)).isEqualTo(TaskCardState.STOPPED);
    }


    private static TaskCardState card(List<SubtaskLineState> lines, boolean stopped, boolean summarizing) {
        return WorkCardState.card(lines, stopped, summarizing);
    }
}
