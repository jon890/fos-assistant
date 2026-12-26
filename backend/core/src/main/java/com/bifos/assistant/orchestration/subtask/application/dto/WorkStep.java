package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import java.util.List;

/**
 * 비서가 {@code agent_delegate_steps} 로 넘긴 하위 작업 하나다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * @param key 같은 요청 안에서 이 하위 작업을 가리키는 이름
 * @param name 줄 이름
 * @param agentCode 맡을 에이전트
 * @param task 맡을 에이전트에게 줄 지시
 * @param afterKeys 먼저 끝나야 하는 같은 요청의 {@code key}
 * @param afterSubtasks 먼저 끝나야 하는 같은 일의 하위 작업 번호
 * @param replaces 사람이 고쳐 달라고 해 이 지시로 다시 할 같은 일의 하위 작업 번호. 새 하위 작업이면 null
 * @param purchaseSites 사용자가 말한 구매 사이트의 도메인. 비서가 적은 그대로이고 결제가 확인되지 않은 사이트를 알리는 데만 쓴다
 * @param modelTier 비서가 고른 모델 단계의 이름. 비서가 적은 그대로이고 저장하기 전에 확인한다. 고르지 않았으면 null
 */
public record WorkStep(
    String key, String name, String agentCode, String task, List<String> afterKeys, List<Long> afterSubtasks, Long replaces, PurchaseScope purchaseScope,
    List<String> purchaseSites, String modelTier) {

    public WorkStep(String key, String name, String agentCode, String task, List<String> afterKeys, List<Long> afterSubtasks, Long replaces) {
        this(key, name, agentCode, task, afterKeys, afterSubtasks, replaces, null);
    }


    public WorkStep(String key, String name, String agentCode, String task, List<String> afterKeys, List<Long> afterSubtasks, Long replaces, PurchaseScope purchaseScope) {
        this(key, name, agentCode, task, afterKeys, afterSubtasks, replaces, purchaseScope, List.of(), null);
    }


    public WorkStep {
        afterKeys = List.copyOf(afterKeys);
        afterSubtasks = List.copyOf(afterSubtasks);
        purchaseSites = List.copyOf(purchaseSites);
    }


    /** 지시의 첫 줄을 줄 이름 길이로 자른다. 이름 없이 하나만 맡긴 일의 줄 이름이다. */
    public static String nameOf(String task, int maxChars) {
        String first = task.strip().lines().findFirst().orElse("").strip();
        return first.codePointCount(0, first.length()) <= maxChars
            ? first
            : first.substring(0, first.offsetByCodePoints(0, maxChars - 1)) + "…";
    }
}
