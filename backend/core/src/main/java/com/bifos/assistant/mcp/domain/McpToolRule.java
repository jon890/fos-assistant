package com.bifos.assistant.mcp.domain;

/** 도구를 부를 수 있는 조건과 실패한 뒤의 처리다. 도구 곁의 선언이 달고 {@code McpController} 가 부르기 전후에 본다. */
public enum McpToolRule {
    /** 결과를 확인하지 못했을 때 같은 인자로 다시 부를 수 있다. */
    RETRYABLE,
    /** 기억을 쓴다. 사람에게 넘긴 실행을 다시 이을 때는 기억을 읽기만 하므로 받지 않는다. */
    WRITES_MEMORY,
    /** 하루 정리가 그 실행의 영역 집합으로 쓰는 기억 도구다. */
    MEMORY_JOB,
    /** 결과가 저장 여부와 상태를 갖는다(docs/features/memory/career-doc-types/design.md 의 「저장 결과」). */
    REPORTS_SAVE,
    /** 승인이나 사용자의 직접 질문이 필요하거나 사용자의 지난 대화를 읽어 살펴보기에서 받지 않는다. */
    NOT_IN_CHECK,
    /** 사용자에게 질문 카드를 올린다. 비서 제안과 조건 지켜보기에서 받지 않는다. */
    ASKS_USER,
    /** 하루 정리 트리가 부르면 읽기 경계 밖의 새 루트 실행으로 이어진다. */
    OPENS_NEW_RUN,
    /** 사람이 없는 예약 실행과 그 실행이 맡긴 일에서 받지 않는다. */
    ATTENDED_ONLY,
    /** 살펴보기가 부르면 그 점검 대화의 실행에서만 받는다. */
    CHECK_CONVERSATION_ONLY,
    /** 아직 비서에게 주지 않는다. 목록에 없고, 불러도 없는 도구로 답한다. */
    OFF
}
