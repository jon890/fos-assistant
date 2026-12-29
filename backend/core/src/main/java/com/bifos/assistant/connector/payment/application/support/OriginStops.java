package com.bifos.assistant.connector.payment.application.support;

import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 내역을 보고한 실행을 사람이 멈췄는지 본다. 하위 작업의 실행은 대화를 멈춰도 이어지므로 그 하위 작업을 그만뒀는지를 보고, 그 밖의 실행은 실행 트리의 답을 멈췄는지 본다.
 */
@Component
@RequiredArgsConstructor
public class OriginStops {
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final DelegatedSubtaskRepository subtasks;
    private final TurnCancellation turns;
    private final DelegationRuns delegations;


    /** 중지를 요청한 때부터 참이다. 이미 닫힌 답은 실행 줄의 취소로 안다. */
    public boolean stopped(Long executionId) {
        AgentExecution execution = executionId == null ? null : executions.findById(executionId).orElse(null);
        if (execution == null) {
            return false;
        }
        if (execution.status() == ExecutionStatus.CANCELLED || delegations.stopping(execution)) {
            return true;
        }
        Long subtaskId = subtaskExecutions.findSubtaskId(executionId);
        if (subtaskId != null) {
            return subtasks.findById(subtaskId).filter(task -> task.status() == SubtaskStatus.STOPPED).isPresent();
        }
        Long rootId = execution.treeRootId();
        return turns.isCancelled(rootId) || !Objects.equals(rootId, executionId)
            && executions.findById(rootId).filter(root -> root.status() == ExecutionStatus.CANCELLED).isPresent();
    }
}
