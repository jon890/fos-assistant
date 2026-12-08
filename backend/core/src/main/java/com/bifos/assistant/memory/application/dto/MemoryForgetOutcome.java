package com.bifos.assistant.memory.application.dto;

/** 대화의 기억 지우기의 결과다(docs/features/memory/memory-capture-rules/design.md 의 「바로 지우기와 되돌리기(PR1)」). */
public enum MemoryForgetOutcome {
    /** 지웠다. 지우기 대기로 바꿨고 되돌리기 시간이 지나면 확정된다. */
    FORGOTTEN,
    /** 일부를 지웠다. 남길 본문과 요약으로 고쳤다. */
    FORGOTTEN_PART,
    /** 가림이 있는 문서를 일부 지우고 가린 칸 구절을 다시 붙였다(docs/features/memory/user-profile/design.md 의 「가린 글로 읽기(PR2)」). */
    FORGOTTEN_PART_HELD,
    /** 남길 본문과 요약이 지금과 같아 지운 것이 없다. */
    UNCHANGED,
    /** 요청자의 쓰는 중 주제 문서가 아니다. 없거나, 남의 것이거나, 이미 지우기 대기다. */
    NOT_FOUND,
    /** 그룹 기억이다. 비서는 지우지 않고 {@code /memory} 에서 관리자가 지운다. */
    GROUP,
    /** 그 실행이 받지 않는 기억 영역의 문서다. 내용을 말하지 않고 {@code /memory} 를 안내한다. */
    NOT_READABLE,
    /** 남길 본문이나 요약에 비밀값이 있어 고치지 않았다. */
    SECRET_REFUSED,
    /** 주인 데이터 key 를 풀지 못해 일부 지우기를 하지 못했다. */
    ENCRYPTION_UNAVAILABLE
}
