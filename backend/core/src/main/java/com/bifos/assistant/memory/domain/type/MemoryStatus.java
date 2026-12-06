package com.bifos.assistant.memory.domain.type;

public enum MemoryStatus {
    PROPOSED,
    ACCEPTED,
    REJECTED,
    /** 대화의 기억 지우기가 지운 줄이다. 되돌리기 시간 동안 값을 들고 있다가 확정 때 지워진다. 없는 줄로 본다. */
    FORGOTTEN
}
