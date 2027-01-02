package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import java.util.List;

/**
 * 일 하나에 저장할 하위 작업 하나다.
 *
 * @param name 줄 이름
 * @param agentId 맡을 에이전트. 부르는 쪽이 요청자가 쓸 수 있는 에이전트인지 확인했다
 * @param task 맡을 에이전트에게 줄 지시
 * @param after 먼저 끝나야 하는 같은 요청 안의 순번. 자기보다 앞 순번만 받는다
 * @param afterExisting 먼저 끝나야 하는, 더하는 일에 이미 있는 하위 작업 번호. 부르는 쪽이 같은 일의 그만두지 않은 줄인지 확인했다
 * @param modelTier 비서가 고른 모델 단계. 고르지 않았으면 null 이다. 부르는 쪽이 맡을 에이전트가 돌 범주에서 채운 단계인지 확인했다
 */
public record NewSubtask(String name, Long agentId, String task, List<Integer> after, List<Long> afterExisting, PurchaseScope purchaseScope,
    ModelTier modelTier, DelegationGuidance guidance) {

    public NewSubtask(String name, Long agentId, String task, List<Integer> after, List<Long> afterExisting) {
        this(name, agentId, task, after, afterExisting, null, null, null);
    }


    public NewSubtask(String name, Long agentId, String task, List<Integer> after, List<Long> afterExisting, PurchaseScope purchaseScope, ModelTier modelTier) {
        this(name, agentId, task, after, afterExisting, purchaseScope, modelTier, null);
    }


    public NewSubtask {
        after = List.copyOf(after);
        afterExisting = List.copyOf(afterExisting);
    }


    public NewSubtask(String name, Long agentId, String task, List<Integer> after) {
        this(name, agentId, task, after, List.of());
    }


    public NewSubtask onTier(ModelTier tier) {
        return new NewSubtask(name, agentId, task, after, afterExisting, purchaseScope, tier, guidance);
    }
}
