package com.bifos.assistant.quality.taskoutcome.domain.type;

/**
 * 사 달라고 맡긴 구매 일 하나의 결과다(docs/features/memory/task-knowledge/spec.md 의 REQ9). 판정 JSON 에 이름 그대로 남으므로 값을
 * 바꾸면 판정 규칙 버전({@code v})을 올린다.
 */
public enum TaskOutcomeKind {
    /** 다시 맡기거나 사람에게 넘기지 않고 결제 넘기기에 닿았다. */
    ONE_SHOT,
    /** 끝낸 뒤 같은 대화에서 곧 다시 맡겼거나, 다른 대화에서 같은 상품의 주문서 준비를 다시 불렀다. */
    RETRIED,
    /** 비서가 주문서에 닿지 못해 사람에게 넘겼고 결제 넘기기에 닿지 않았다. */
    HANDED_OFF,
    /** 위 어느 것도 아니다. */
    FAILED,
    /** 사용자가 사지 않기로 했다. 비율에서 뺀다. */
    ABANDONED,
    /** 읽을 수 없는 줄이 있어 결과를 정하지 못했다. 비율에서 뺀다. */
    UNDECIDED
}
