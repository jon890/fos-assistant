package com.bifos.assistant.memory.domain.type;

/** 판 하나가 지금 값에서 물러난 까닭이다. */
public enum MemoryChangeType {
    /** 고쳐서 다음 판이 생겼다. */
    UPDATED,
    /** 지웠다. 이 판이 그 항목의 마지막 값이다. */
    DELETED,
    /** 대화의 기억 지우기가 지우기 대기로 바꾸기 직전 값이다. 확정되면 값이 빈 값이 된다. */
    FORGOTTEN
}
