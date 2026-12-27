package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 승인 줄을 만든 하위 작업이 그만둠인지 본다(docs/features/agent/multi-task-card/design.md 의 「그만두기」). 사람의 승인과 같은 승인으로 이어 가기가
 * 사용자 행과 승인 줄을 잠근 뒤 부른다. 그만두기의 정리가 실패하거나 서버가 다시 켜져 승인이 남아도, 이미 그만둔 일의 외부 동작이 실행되지 않게 하는 마지막 확인이다.
 */
@Component
@RequiredArgsConstructor
public class StoppedSubtaskActions {

    private final SubtaskExecutionRepository subtaskExecutions;
    private final DelegatedSubtaskRepository subtasks;


    /** 그 줄을 만든 실행의 하위 작업이 그만둠이면 참이다. 하위 작업 밖의 줄은 거짓이다. */
    public boolean stopped(ConnectorAction action) {
        Long subtaskId = subtaskExecutions.findSubtaskId(action.originExecutionId());
        return subtaskId != null && subtasks.findById(subtaskId).filter(row -> row.status() == SubtaskStatus.STOPPED).isPresent();
    }
}
