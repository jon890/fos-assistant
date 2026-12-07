package com.bifos.assistant.worktree.domain.type;

/** 작업 보드 카드 한 장의 종류다(docs/features/agent/work-tree/design.md 의 「작업 하나의 모양」). 저장하지 않는다. */
public enum WorkTreeKind {
    /** 맡긴 일과 큰 작업 */
    TASK,
    /** 할 일 */
    FOLLOW_UP,
    /** 승인 */
    APPROVAL,
    /** 넘기기와 로그인 */
    HANDOFF,
    /** 답의 선택 카드 */
    ASK
}
