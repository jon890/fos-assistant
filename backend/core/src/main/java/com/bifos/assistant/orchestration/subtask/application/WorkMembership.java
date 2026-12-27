package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.delegation.application.port.PromotedWorkMemory;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 실행이 어느 일에 속하는지와, 그 일 때문에 기억을 읽기만 하는지 읽는다. */
@Service
@RequiredArgsConstructor
public class WorkMembership implements PromotedWorkMemory {

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ResultDeliveryReads resultDeliveries;


    /** 위임이 질문을 올려 같은 호출 중에 일로 올라왔을 수 있어 저장한 번호를 읽는다. */
    public boolean inWork(Long executionId) {
        return subtaskExecutions.findSubtaskId(executionId) != null;
    }


    public boolean inPromotedWork(Long executionId) {
        Long id = subtaskExecutions.findSubtaskId(executionId);
        return id != null && subtasks.findById(id).map(DelegatedSubtask::promoted).orElse(false);
    }


    /** 별도로 올라온 일과 그 결과 답의 실행에서는 기억을 읽기만 한다. */
    @Override
    public boolean memoryReadOnly(Long executionId, Long rootId) {
        return inPromotedWork(executionId) || resultDeliveries.workOfAttempt(rootId)
            .flatMap(subtasks::findById).map(DelegatedSubtask::promoted).orElse(false);
    }


    /**
     * 일의 결과를 전하는 비서 답의 실행인가. 그 답이 다시 맡긴 하위 실행과 일 자체의 실행은 아니다. 예매와 딸린 기록의 묶음만 쓰게 할 때 본다
     * ({@code docs/features/proactive/linked-change/design.md} 의 「결과 답에서 묶음 쓰기」).
     */
    public boolean deliversWorkResult(Long executionId, Long rootId) {
        return executionId.equals(rootId) && resultDeliveries.workOfAttempt(rootId).isPresent();
    }
}
