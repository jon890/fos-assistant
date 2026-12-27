package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.List;

/**
 * 지식 문서 쓰기나 보관 한 번의 결과와 그 문서 번호다. 도구 결과 글은 {@code McpKnowledgeWriteTool} 과 {@code McpKnowledgeArchiveTool} 이 갖는다.
 *
 * @param memoryId 만들거나 고치거나 이미 있던 문서의 번호. 저장하지 않은 결과면 null 이다
 * @param replaced 합쳐 지우기 대기로 둔 옛 문서 번호
 * @param notReplaced 요청한 번호 가운데 대신하지 못한 것
 * @param assignedKey 서버가 요청과 다른 key 를 준 새 문서의 key. 대신할 옛 문서의 key 를 다른 영역의 문서도 쓰고 있을 때만 채운다. 아니면 null 이다
 * @param kinds 저장한 뒤 그 문서의 종류. 저장하지 않은 결과면 비어 있다
 */
public record KnowledgeResult(Outcome outcome, Long memoryId, List<Long> replaced, List<Long> notReplaced, String assignedKey, MemoryKinds kinds) {

    public KnowledgeResult {
        replaced = replaced == null ? List.of() : List.copyOf(replaced);
        notReplaced = notReplaced == null ? List.of() : List.copyOf(notReplaced);
    }


    public KnowledgeResult(Outcome outcome, Long memoryId, List<Long> replaced, List<Long> notReplaced) {
        this(outcome, memoryId, replaced, notReplaced, null, MemoryKinds.NONE);
    }


    /** 그 문서를 저장했거나 이미 저장돼 있던 결과다. 지금 종류를 함께 알린다. */
    public static KnowledgeResult saved(Outcome outcome, Memory memory) {
        return new KnowledgeResult(outcome, memory.id(), List.of(), List.of(), null, memory.kinds());
    }


    public KnowledgeResult(Outcome outcome, Long memoryId) {
        this(outcome, memoryId, List.of(), List.of());
    }


    public static KnowledgeResult of(Outcome outcome) {
        return new KnowledgeResult(outcome, null);
    }


    public enum Outcome {
        /** 새 문서를 바로 만들었다. */
        CREATED,
        /** 문서 본문을 바로 고쳤다. */
        UPDATED,
        /** 가림이 있는 문서를 고치고 가린 칸 구절을 다시 붙였다(docs/features/memory/user-profile/design.md 의 「가린 글로 읽기(PR2)」). */
        UPDATED_HELD,
        /** 본문과 요약이 그대로라 종류만 바꿨다. */
        KINDS_UPDATED,
        /** 문서를 바로 보관했다. */
        ARCHIVED,
        /** 같은 내용이 이미 있다. */
        ALREADY_KNOWN,
        /** 같은 글이나 고칠 문서가 보관돼 있다. 아무것도 바꾸지 않았다. */
        ARCHIVED_COPY,
        /** 같은 글이나 고칠 문서를 다른 문서가 대신해 쓰이지 않는다. 아무것도 바꾸지 않았다. */
        SUPERSEDED_COPY,
        /** 고칠 번호가 이 도구가 아니라 {@code memory_remember} 로 고칠 기억이다. */
        WRONG_TOOL,
        /** 그 실행이 받지 않는 영역에 같은 글이 있다. 있다는 사실과 번호를 알리지 않는다. */
        NOT_ALLOWED,
        /** 같은 key 의 받아들인 문서가 있다. 번호는 그 문서다. 그 실행이 받지 않는 영역의 문서거나 보관한 문서면 번호는 null 이다. */
        KEY_EXISTS,
        /** 그 실행이 받지 않는 collection 이거나 문서를 둘 수 없는 collection 이다. */
        COLLECTION_NOT_ALLOWED,
        /** 고치거나 보관할 문서를 찾지 못했다. */
        TARGET_NOT_FOUND,
        /** 이미 보관한 문서다. */
        ALREADY_ARCHIVED,
        /** 같은 key 의 문서가 출처별 지우기로 지우기 대기 중이다. 되돌릴 수 있게 남겨 두므로 다른 key 를 쓴다. */
        KEY_FORGOTTEN,
        /** 제목이나 본문에 비밀값이 있어 쓰지 않았다(ADR-20261204 / memory-auto-save). */
        SECRET_REFUSED,
        /** 하루 정리 트리에서 합칠 옛 문서나 옮길 제안 없이 새로 만들거나, 깨진 연결이 없는 문서를 고치려 했다. */
        NO_SOURCE,
        /** 하루 정리 트리에서 예매와 딸린 기록의 묶음을 새로 쓰거나 고치거나 합치려 했다. 묶음은 읽고 보관만 한다. */
        LINKED_RECORD,
        /** 하루 정리의 그날 합치기와 보관이 하루 상한에 닿았다. */
        DAILY_LIMIT,
        /** 하루 정리가 사람이 되살린 그대로인 문서를 보관하려 했다. 그대로 둔다. */
        RESTORED_KEPT,
        /** 주인 데이터 key 를 풀지 못했다. */
        ENCRYPTION_UNAVAILABLE
    }
}
