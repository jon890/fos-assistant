package com.bifos.assistant.worktree.domain.type;

/** 대기 작업에서 사람이 할 일의 종류다(docs/features/agent/work-tree/design.md 의 「지금 단계」). 저장하지 않는다. */
public enum WorkTreeWait {
    /** 승인할 일. 실행하지 못한 승인을 확인할 일도 여기다 */
    APPROVAL,
    /** 답할 질문 */
    ASK,
    /** 넘기기와 로그인 */
    HANDOFF,
    /** 할 일 */
    FOLLOW_UP
}
