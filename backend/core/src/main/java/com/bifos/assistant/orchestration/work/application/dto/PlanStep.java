package com.bifos.assistant.orchestration.work.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import java.util.List;

/**
 * 비서가 계획으로 넘긴 단계 하나다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」).
 *
 * @param key 같은 요청 안에서 이 단계를 가리키는 이름
 * @param name 줄 이름. 시작하면 큰 작업 카드의 하위 작업 줄 이름이 된다
 * @param summary 계획 카드에 보일 무엇을 하는지 한 줄
 * @param agentCode 맡을 에이전트. 비우면 계획을 만든 turn 의 에이전트다
 * @param task 맡을 에이전트에게 줄 지시
 * @param afterKeys 먼저 끝나야 하는 같은 요청의 {@code key}
 * @param purchaseSites 사용자가 말한 구매 사이트의 도메인. 비서가 적은 그대로이고 결제가 확인되지 않은 사이트를 알리는 데만 쓴다
 * @param modelTier 비서가 고른 모델 단계의 이름. 비서가 적은 그대로이고 저장하기 전에 확인한다. 고르지 않았으면 null
 */
public record PlanStep(String key, String name, String summary, String agentCode, String task, List<String> afterKeys, PurchaseScope purchaseScope,
    List<String> purchaseSites, String modelTier) {

    public PlanStep(String key, String name, String summary, String agentCode, String task, List<String> afterKeys) {
        this(key, name, summary, agentCode, task, afterKeys, null);
    }


    public PlanStep(String key, String name, String summary, String agentCode, String task, List<String> afterKeys, PurchaseScope purchaseScope) {
        this(key, name, summary, agentCode, task, afterKeys, purchaseScope, List.of(), null);
    }


    public PlanStep {
        afterKeys = afterKeys == null ? List.of() : List.copyOf(afterKeys);
        purchaseSites = List.copyOf(purchaseSites);
    }
}
