package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.BROWSER_WAIT;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.NEEDS_ACTION;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.QUEUED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.RUNNING;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.SKIPPED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.STOPPED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.SUCCEEDED;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.TIMED_OUT;
import static com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState.WAITING_PREVIOUS;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 줄 상태와 일 카드 상태 계산을 줄 상태 조합마다 본다(multi-task-card 설계 「하위 작업의 상태」 의 줄 상태 표, 스펙 REQ5, DECISION20). */
class WorkCardStateTest {

    @Test
    @DisplayName("저장 상태와 앞 하위 작업, 사람 손으로 줄 상태를 정한다")
    void lineStates() {
        assertThat(WorkCardState.line(SubtaskStatus.RUNNING, List.of(), false, false)).isEqualTo(RUNNING);
        assertThat(WorkCardState.line(SubtaskStatus.PAUSED, List.of(), true, false)).isEqualTo(NEEDS_ACTION);
        assertThat(WorkCardState.line(SubtaskStatus.PAUSED, List.of(), false, false)).as("승인한 실행만 도는 멈춤").isEqualTo(RUNNING);
        assertThat(WorkCardState.line(SubtaskStatus.BROWSER_WAIT, List.of(), false, false)).isEqualTo(BROWSER_WAIT);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.SUCCEEDED), false, false)).isEqualTo(QUEUED);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.SUCCEEDED, SubtaskStatus.RUNNING), false, false))
            .isEqualTo(WAITING_PREVIOUS);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.FAILED), false, false)).isEqualTo(SKIPPED);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.STOPPED), false, false)).isEqualTo(STOPPED);
        assertThat(WorkCardState.line(SubtaskStatus.SKIPPED, List.of(), false, false)).isEqualTo(SKIPPED);
        assertThat(WorkCardState.line(SubtaskStatus.LOGIN_EXPIRED, List.of(), false, false)).isEqualTo(TIMED_OUT);
        assertThat(WorkCardState.line(SubtaskStatus.WAITING, List.of(SubtaskStatus.LOGIN_EXPIRED), false, false)).isEqualTo(SKIPPED);
    }


    @Test
    @DisplayName("멈춘 줄에 수명이 지난 카드만 있으면 시간 지남이고, 사람 손이 함께 있으면 확인 필요가 먼저다")
    void timedOutLines() {
        assertThat(WorkCardState.line(SubtaskStatus.PAUSED, List.of(), false, true)).isEqualTo(TIMED_OUT);
        assertThat(WorkCardState.line(SubtaskStatus.PAUSED, List.of(), true, true)).isEqualTo(NEEDS_ACTION);
        assertThat(WorkCardState.line(SubtaskStatus.RUNNING, List.of(), false, true)).as("도는 줄은 카드 수명과 상관없이 진행 중").isEqualTo(RUNNING);
    }


    @Test
    @DisplayName("시간 지남 줄은 카드를 진행 중으로 만들지 않고, 확인 필요나 진행 중인 줄이 없으면 카드가 시간 지남이다")
    void timedOutCards() {
        assertThat(card(List.of(SUCCEEDED, TIMED_OUT), false, false)).isEqualTo(TaskCardState.TIMED_OUT);
        assertThat(card(List.of(TIMED_OUT, NEEDS_ACTION), false, false)).isEqualTo(TaskCardState.NEEDS_ACTION);
        assertThat(card(List.of(TIMED_OUT, QUEUED), false, false)).isEqualTo(TaskCardState.RUNNING);
        assertThat(card(List.of(TIMED_OUT), false, true)).as("결과 답을 쓰는 중이면 진행 중").isEqualTo(TaskCardState.RUNNING);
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


    @Test
    @DisplayName("로그인 만료로 닫은 일은 성공과 실패 순으로 집계하고 진행 중인 줄이 있으면 열어 둔다")
    void loginExpiryTotals() {
        assertThat(WorkCardState.card(List.of(TIMED_OUT, SUCCEEDED, SKIPPED), false, false, true)).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(WorkCardState.card(List.of(TIMED_OUT, SubtaskLineState.FAILED), false, false, true)).isEqualTo(TaskCardState.FAILED);
        assertThat(WorkCardState.card(List.of(TIMED_OUT, SKIPPED), false, false, true)).isEqualTo(TaskCardState.TIMED_OUT);
        assertThat(WorkCardState.card(List.of(TIMED_OUT, RUNNING), false, false, false)).isEqualTo(TaskCardState.RUNNING);
    }
}
