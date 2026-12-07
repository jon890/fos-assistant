package com.bifos.assistant.worktree.domain.type;

/** 작업의 단계 한 줄의 종류다(docs/features/agent/work-tree/design.md 의 「단계 목록」). 저장하지 않는다. */
public enum WorkTreeStepKind {
    /** 승인 줄. 맡긴 일 카드 안의 줄과 승인 묶음의 한 건이다 */
    APPROVAL,
    /** 넘기기 줄 */
    HANDOFF,
    /** 큰 작업의 하위 작업 줄 */
    SUBTASK,
    /** 선택 카드의 질문 하나 */
    QUESTION
}
