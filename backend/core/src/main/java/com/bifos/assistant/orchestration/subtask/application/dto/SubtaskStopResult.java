package com.bifos.assistant.orchestration.subtask.application.dto;

/** 하위 작업이나 일 그만두기의 답이다. 화면 글은 지금 맡긴 일 카드 그만두기와 같다(docs/features/agent/multi-task-card/design.md 의 「그만두기」). */
public enum SubtaskStopResult {
    /** 이 요청이 그만뒀다. */
    STOPPED,
    /** 그만둘 줄이 이미 모두 끝났다. 바꾼 것이 없다. */
    ALREADY_ENDED,
    /** 그만둘 줄에 승인한 실행이 돈다. 바꾼 것이 없다. */
    APPROVED_RUNNING,
    /** 비서가 멈추려 했는데 결제를 이미 보냈고 결과가 정해지지 않았다. 바꾼 것이 없다. 사용자의 그만두기는 이 답을 받지 않는다. */
    PAYMENT_SENT,
    /** {@link #PAYMENT_SENT} 와 같지만 그 결제를 할 일로 옮겨 두었다. 비서가 확인하고 있지 않아 사람이 할 일에서 정해야 한다. 바꾼 것이 없다. */
    PAYMENT_DEFERRED
}
