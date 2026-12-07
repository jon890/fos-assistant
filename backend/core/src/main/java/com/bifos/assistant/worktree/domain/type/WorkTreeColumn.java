package com.bifos.assistant.worktree.domain.type;

/** 작업 보드의 열이다. 완료 열은 완료한 일 API 가 준다(docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」). 저장하지 않는다. */
public enum WorkTreeColumn {
    /** 사람이 할 차례다 */
    WAITING,
    /** 비서나 맡은 에이전트가 돌고 있거나 차례를 기다린다 */
    RUNNING
}
