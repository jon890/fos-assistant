package com.bifos.assistant.connector.handoff.application.dto;

/** 맡긴 일 카드 그만두기의 답이다. 화면 글은 {@code docs/features/chat/single-chat-ui/design.md} 의 「그만두기(PR4)」 가 갖는다. */
public enum TaskStopResult {
    /** 이 요청이 그 일을 멈췄다. */
    STOPPED,
    /** 그 일이 이미 끝났거나 다른 요청이 먼저 멈췄다. 바꾼 것이 없다. */
    ALREADY_ENDED,
    /** 그 일에 승인한 실행이 돌고 있다. 바꾼 것이 없다. */
    APPROVED_RUNNING
}
