package com.bifos.assistant.memory.application.dto;

/** {@code memory_remember} 한 번의 결과다. 도구 결과 글은 {@code McpMemoryRemember} 가 갖는다(ADR-20261204 / memory-auto-save). */
public enum MemoryRememberOutcome {
    /** 바로 저장해 새 항목을 만들었다. */
    REMEMBERED,
    /** 바로 저장해 기존 항목을 고쳤다. */
    UPDATED,
    /** 가림이 있는 기존 항목을 고치고 가린 칸 구절을 다시 붙였다(docs/features/memory/user-profile/design.md 의 「가린 글로 읽기(PR2)」). */
    UPDATED_HELD,
    /** 본문을 그대로 두고 종류만 바꿨거나 이미 그 종류다. */
    KINDS_UPDATED,
    /** 종류를 붙일 번호가 그룹 기억이다. 종류는 개인 기억과 문서에만 붙인다. */
    KIND_NOT_ALLOWED,
    /** 같은 제목과 본문이 이미 저장돼 있다. */
    ALREADY_KNOWN,
    /**
     * 같은 글이나 고칠 항목이 있지만 다른 기억이 대체해 실리지 않는다(ADR-20261202 / table-drop-steps).
     */
    SUPERSEDED_BEFORE,
    /** 같은 글이나 고칠 항목이 보관돼 있다. 아무것도 바꾸지 않았다. */
    ARCHIVED_COPY,
    /** 고칠 번호가 이 도구가 아니라 {@code knowledge_write} 로 고칠 문서다. */
    WRONG_TOOL,
    /** 그 에이전트가 받지 않는 영역에 같은 글이 있다. 있다는 사실과 번호를 알리지 않는다. */
    NOT_ALLOWED,
    /** 그 에이전트가 받지 않는 collection 이다. */
    COLLECTION_NOT_ALLOWED,
    /** 고칠 항목을 찾지 못했다. 없거나, 남의 것이거나, 이 에이전트가 받지 않거나, 승인 전이다. */
    UPDATE_TARGET_NOT_FOUND,
    /** 제목, 요약, 본문에 비밀값이 있어 저장하지 않았다(ADR-20261204 / memory-auto-save). */
    SECRET_REFUSED,
    /** 하루 정리 트리에서 합칠 옛 문서나 옮길 제안 없이 새로 만들거나, 깨진 연결이 없는 문서를 고치려 했다. */
    NO_SOURCE,
    /** 하루 정리 트리에서 예매와 딸린 기록의 묶음을 새로 쓰거나 고치거나 합치려 했다. 묶음은 읽고 보관만 한다. */
    LINKED_RECORD,
    /** 하루 정리의 그날 합치기와 보관이 하루 상한에 닿았다. */
    DAILY_LIMIT,
    /** 주인 데이터 key 를 풀지 못했다. */
    ENCRYPTION_UNAVAILABLE
}
