package com.bifos.assistant.orchestration.subtask.application.dto;

/**
 * 맡은 실행이 올린 질문의 상태다. 저장하지 않고 질문 칸과 하위 작업 상태로 계산한다(docs/features/agent/delegated-ask/design.md 의 「질문의 상태」).
 */
public enum AskState {
    /** 답을 기다린다. 하위 작업이 끝 상태가 아니다 */
    OPEN,
    /** 답했다 */
    ANSWERED,
    /** 답하지 않은 채 하위 작업이 끝났다 */
    CLOSED
}
