package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.util.Comparator;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 맡긴 일 카드의 상태를 계산한다. 상태 모델은 {@code docs/features/chat/mobile-default-chat/design.md} 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 * 실행 줄과 판정 줄만 보는 순수 계산이다. 일 카드는 {@link WorkCardState} 가 계산한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TaskCardStates {

    /**
     * 확인 필요, 진행 중, 그만둠, 끝 상태 순으로 앞선다. 그만두기가 거절한 승인이 있거나 기준 실행이 끝난 뒤 그 아래가 멈췄으면 그만둠이다. 끝 상태는 기준 실행과 묶인 turn 가운데 가장 늦게 시작한 것이 정한다. 그 뒤에 닫은 넘기기가 그만둠이나
     * 이어 갈 수 없음이면 그것이 정한다.
     */
    static TaskCardState of(
        AgentExecution anchor, List<AgentExecution> bound, List<AgentExecution> members, List<TaskActionRow> its) {
        if (its.stream().anyMatch(TaskActionRow::needsAction)) {
            return TaskCardState.NEEDS_ACTION;
        }
        if (members.stream().anyMatch(execution -> execution.status() == ExecutionStatus.RUNNING)
            || its.stream().anyMatch(row -> row.status() == ActionStatus.EXECUTING)) {
            return TaskCardState.RUNNING;
        }
        // 그만두기가 승인만 거절하고 멈출 실행이 없던 카드도 그만둠이다. 그만둔 일은 다시 시작하지 않는다.
        if (its.stream().anyMatch(row -> row.status() == ActionStatus.REJECTED
            && ConnectorActionService.TASK_STOPPED.equals(row.errorCode()))) {
            return TaskCardState.STOPPED;
        }
        // 기준 실행이 끝난 뒤 그 아래가 멈췄으면 그만둠이다. 끝난 실행은 자식을 멈추지 못하므로 그 멈춤은 사람이 했다.
        if (bound.isEmpty() && anchor.finishedAt() != null && members.stream().anyMatch(execution -> execution.status() == ExecutionStatus.CANCELLED && execution.finishedAt() != null
            && execution.finishedAt().isAfter(anchor.finishedAt()))) {
            return TaskCardState.STOPPED;
        }
        AgentExecution last = bound.isEmpty() ? anchor : bound.getLast();
        TaskActionRow closed = its.stream()
            .filter(row -> row.closedAt() != null)
            .max(Comparator.comparing(TaskActionRow::closedAt))
            .orElse(null);
        if (closed != null && !last.startedAt().isAfter(closed.closedAt())) {
            if (closed.outcome() == HandoffOutcome.STOPPED) {
                return TaskCardState.STOPPED;
            }
            if (closed.outcome() == HandoffOutcome.UNAVAILABLE) {
                return TaskCardState.FAILED;
            }
        }
        return switch (last.status()) {
            case SUCCEEDED -> TaskCardState.SUCCEEDED;
            case FAILED -> TaskCardState.FAILED;
            case CANCELLED -> TaskCardState.STOPPED;
            case RUNNING -> TaskCardState.RUNNING;
        };
    }
}
