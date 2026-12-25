package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import java.util.Collection;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 하위 작업 줄과 일 카드의 상태를 계산한다(docs/features/agent/multi-task-card/design.md 의 「하위 작업의 상태」 줄 상태 표, 「카드 응답」 의 {@code state}).
 * 저장 상태와 그 줄의 판정 줄만 보는 순수 계산이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class WorkCardState {

    /**
     * 줄 상태다. {@code WAITING} 은 앞 하위 작업이 모두 끝남이면 차례 대기, 실패나 못 함이 있으면 못 함, 그만둠이 있으면 그만둠, 아니면 앞 작업 대기다.
     * 앞이 실패하거나 그만둔 {@code WAITING} 줄은 전이가 바로 바꾸므로 사건을 놓쳤을 때만 보인다.
     *
     * @param previous 앞 하위 작업들의 저장 상태
     * @param needsAction 이 줄의 실행이 낸 판정 줄과 카드 가운데 사람 손을 기다리는 것이 있다
     * @param timedOut 이 줄의 실행이 띄운 카드 가운데 수명이 지난 것이 있다. 사람 손이 함께 있으면 확인 필요가 먼저다
     */
    static SubtaskLineState line(SubtaskStatus status, Collection<SubtaskStatus> previous, boolean needsAction, boolean timedOut) {
        return switch (status) {
            case RUNNING -> SubtaskLineState.RUNNING;
            case PAUSED -> needsAction ? SubtaskLineState.NEEDS_ACTION : timedOut ? SubtaskLineState.TIMED_OUT : SubtaskLineState.RUNNING;
            case BROWSER_WAIT -> SubtaskLineState.BROWSER_WAIT;
            case WAITING -> waiting(previous);
            case SUCCEEDED -> SubtaskLineState.SUCCEEDED;
            case FAILED -> SubtaskLineState.FAILED;
            case SKIPPED -> SubtaskLineState.SKIPPED;
            case LOGIN_EXPIRED -> SubtaskLineState.TIMED_OUT;
            case STOPPED, UNSTARTED -> SubtaskLineState.STOPPED;
            // 계획 카드의 줄은 시작 전이다. 카드 상태는 계획 칸이 따로 정한다(docs/features/agent/plan-preview/design.md 의 「카드 응답」)
            case PLANNED -> SubtaskLineState.QUEUED;
        };
    }


    /**
     * 카드 상태다. 확인 필요인 줄이 있으면 확인 필요, 진행 중이거나 기다리는 줄이 있거나 결과 답을 쓰는 중이면 진행 중, 시간 지남 줄이 있으면 시간 지남이다.
     * 그 밖에 일을 그만뒀으면 그만둠, 끝남이 있으면 끝남, 실패나 못 함이 있으면 실패, 아니면 그만둠이다(스펙 REQ5, DECISION20, DECISION27, 구매 흐름
     * 스펙 REQ15).
     */
    static TaskCardState card(Collection<SubtaskLineState> lines, boolean workStopped, boolean summarizing) {
        return card(lines, workStopped, summarizing, false);
    }


    static TaskCardState card(Collection<SubtaskLineState> lines, boolean workStopped, boolean summarizing, boolean endedWithLoginExpiry) {
        if (lines.contains(SubtaskLineState.NEEDS_ACTION)) {
            return TaskCardState.NEEDS_ACTION;
        }
        if (summarizing || lines.stream().anyMatch(SubtaskLineState::moving)) {
            return TaskCardState.RUNNING;
        }
        if (endedWithLoginExpiry) {
            if (lines.contains(SubtaskLineState.SUCCEEDED)) {
                return TaskCardState.SUCCEEDED;
            }
            return lines.contains(SubtaskLineState.FAILED) ? TaskCardState.FAILED : TaskCardState.TIMED_OUT;
        }
        if (lines.contains(SubtaskLineState.TIMED_OUT)) {
            return TaskCardState.TIMED_OUT;
        }
        if (workStopped) {
            return TaskCardState.STOPPED;
        }
        if (lines.contains(SubtaskLineState.SUCCEEDED)) {
            return TaskCardState.SUCCEEDED;
        }
        if (lines.contains(SubtaskLineState.FAILED) || lines.contains(SubtaskLineState.SKIPPED)) {
            return TaskCardState.FAILED;
        }
        return TaskCardState.STOPPED;
    }


    private static SubtaskLineState waiting(Collection<SubtaskStatus> previous) {
        if (previous.contains(SubtaskStatus.FAILED) || previous.contains(SubtaskStatus.SKIPPED)
            || previous.contains(SubtaskStatus.LOGIN_EXPIRED)) {
            return SubtaskLineState.SKIPPED;
        }
        if (previous.contains(SubtaskStatus.STOPPED)) {
            return SubtaskLineState.STOPPED;
        }
        return previous.stream().allMatch(status -> status == SubtaskStatus.SUCCEEDED)
            ? SubtaskLineState.QUEUED
            : SubtaskLineState.WAITING_PREVIOUS;
    }
}
