package com.bifos.assistant.memory.application.dto;

/**
 * 지식 문서 쓰기나 보관 한 번의 결과와 그 문서 번호다. 도구 결과 글은 {@code McpKnowledgeTools} 가 갖는다.
 *
 * @param memoryId 만들거나 고치거나 이미 있던 문서의 번호. 저장하지 않은 결과면 null 이다
 */
public record KnowledgeResult(Outcome outcome, Long memoryId) {

    public static KnowledgeResult of(Outcome outcome) {
        return new KnowledgeResult(outcome, null);
    }


    public enum Outcome {
        /** 새 문서를 바로 만들었다. */
        CREATED,
        /** 문서 본문을 바로 고쳤다. */
        UPDATED,
        /** 문서를 바로 보관했다. */
        ARCHIVED,
        /** 새 문서를 제안으로 남겼다. */
        PROPOSED,
        /** 문서를 대신할 고치기 제안을 남겼다. */
        UPDATE_PROPOSED,
        /** 문서를 대신할 보관 제안을 남겼다. */
        ARCHIVE_PROPOSED,
        /** 같은 내용이 이미 있다. */
        ALREADY_KNOWN,
        /** 같은 제안이 이미 있다. */
        ALREADY_PROPOSED,
        /** 사용자가 같은 제안을 거절했다. */
        REJECTED_BEFORE,
        /** 같은 key 의 받아들인 문서가 있다. 번호는 그 문서다. */
        KEY_EXISTS,
        /** 고치거나 보관할 문서를 찾지 못했다. */
        TARGET_NOT_FOUND,
        /** 이미 보관한 문서다. */
        ALREADY_ARCHIVED,
        /** 이 실행이 남길 수 있는 기록 수를 넘었다. */
        TOO_MANY,
        /** 주인 데이터 key 를 풀지 못했다. */
        ENCRYPTION_UNAVAILABLE
    }
}
