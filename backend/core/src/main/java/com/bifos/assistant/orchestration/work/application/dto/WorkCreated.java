package com.bifos.assistant.orchestration.work.application.dto;

import java.util.List;

/**
 * 일을 만들거나 더한 결과다. 거절이면 {@code refusal} 이 있고 아무것도 저장하지 않았다.
 *
 * @param workId 일 번호. 거절이면 null
 * @param subtaskIds 이번 요청이 저장한 하위 작업 번호. 저장한 순서다. 같은 요청이 다시 오면 먼저 저장한 줄이다
 * @param refusal 거절 까닭
 * @param detail 거절을 고칠 방법을 담은 한국어 한 줄. 거절이 아니면 null
 */
public record WorkCreated(Long workId, List<Long> subtaskIds, Refusal refusal, String detail) {

    public WorkCreated {
        subtaskIds = List.copyOf(subtaskIds);
    }


    public static WorkCreated saved(Long workId, List<Long> subtaskIds) {
        return new WorkCreated(workId, subtaskIds, null, null);
    }


    public static WorkCreated refused(Refusal refusal, String detail) {
        return new WorkCreated(null, List.of(), refusal, detail);
    }


    public boolean accepted() {
        return refusal == null;
    }


    /** 거절 까닭이다. 모델에게 가는 코드다. */
    public enum Refusal {
        /** 키, {@code after}, 순환처럼 목록 모양이 틀렸다 */
        INVALID_STEPS,
        /** 그만두지 않은 하위 작업이 상한을 넘는다 */
        TOO_MANY_STEPS,
        AGENT_UNAVAILABLE,
        AGENT_DISABLED,
        ORIGINAL_UNAVAILABLE,
        /** 고른 모델 단계가 없거나 비었다. 글에 고를 수 있는 단계를 담는다 */
        MODEL_TIER_UNAVAILABLE,
        /** 마무리했거나 그만둔 일에 더하려 했다 */
        WORK_FINISHED,
        /** 요청자의 그 대화의 일이나 하위 작업이 아니다. 없는 번호와 같다 */
        NOT_FOUND,
        /** 바꾸려는 하위 작업에서 승인한 실행이 돈다 */
        APPROVED_RUNNING,
        /** 하위 작업 안이나 일을 만들지 않는 실행에서 불렀다 */
        NOT_ALLOWED,
        /** 실패한 일을 다시 맡길 수 있는 횟수를 다 썼다(docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」) */
        REDELEGATION_LIMIT,
        /** 시작하지 않은 계획에 더하거나 다시 하려 했다. 계획은 preview 로 고친다(docs/features/agent/plan-preview/design.md 의 「계획을 지키는 검사」) */
        PLAN_NOT_STARTED,
        /** 열린 일이나 계획에서 구매를 바꾸거나 더하려 했다. 구매는 새 일로만 맡긴다(docs/features/connectors/purchase-flow/design.md 의 「이전 승인 흐름의 실패와 일관성」) */
        PURCHASE_NOT_REPLACEABLE,
        /** 고치려는 계획이 이미 시작했거나 접혔거나 열린 계획이 아니다 */
        PLAN_CLOSED
    }
}
