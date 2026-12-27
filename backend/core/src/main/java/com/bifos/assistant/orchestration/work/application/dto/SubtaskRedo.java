package com.bifos.assistant.orchestration.work.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import java.util.List;

/**
 * 사람의 고침으로 새 지시로 같은 자리에서 다시 하는 하위 작업 하나다(docs/features/agent/multi-task-card/spec.md 의 DECISION32).
 *
 * @param summary 서버 안내를 붙이기 전 모델 지시의 첫 줄
 * @param afterNew 먼저 끝나야 하는, 같은 요청이 더하는 줄의 순번
 * @param afterExisting 먼저 끝나야 하는 같은 일의 하위 작업 번호
 * @param purchaseScope 이 요청이 적은 구매 범위. 구매는 같은 자리에서 다시 하지 않으므로 있으면 거절한다
 * @param modelTier 다시 할 때 쓸 모델 단계. null 이면 고른 단계가 없어 비서와 같은 단계로 돈다
 */
public record SubtaskRedo(Long subtaskId, String name, Long agentId, String task, String summary, List<Integer> afterNew, List<Long> afterExisting,
    PurchaseScope purchaseScope, ModelTier modelTier) {

    public SubtaskRedo {
        afterNew = List.copyOf(afterNew);
        afterExisting = List.copyOf(afterExisting);
    }
}
