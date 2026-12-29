package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import java.util.List;

/**
 * 모델이 개인 문서 하나를 쓰거나 고치려는 요청이다. 주인과 범위는 받지 않는다. 주인은 요청자이고 범위는 {@code USER} 다.
 * 새 문서의 collection 은 모델이 고르고, 주지 않으면 {@code knowledge} 다({@code docs/features/memory/memory-topic-thread/design.md} 의 「모델이 영역을 고르는 길(PR1)」).
 * 값 검사는 부르는 쪽이 마쳤다. 출처와 상관없이 바로 쓴다(ADR-20261204 / memory-auto-save).
 *
 * @param documentKey 새 문서의 key. 고치기면 쓰지 않는다
 * @param memoryId 고칠 문서 번호. 새 문서면 null 이다
 * @param externalRead 그 대화가 바깥 글을 읽었는가. 기록에 남긴다
 * @param provenance 쓰거나 고친 문서에 더할 출처 표시. 없으면 빈 목록이다
 * @param summary 매 실행의 요약 구역에 들 한 줄 요약. null 이면 새 문서는 빈 글, 고치기는 지금 요약을 둔다
 * @param replaces 새 문서가 합쳐 대신할 옛 주제 문서 번호. 합치기가 아니면 빈 목록이다
 * @param collection 새 문서를 둘 collection. null 이면 {@code knowledge} 다. 고치기는 그 문서의 collection 을 그대로 둔다
 * @param kinds 붙일 종류. 주지 않았으면 null 이고 지금 종류를 둔다
 * @param changeNote 고칠 때 대화에 보일 바뀐 점 한 줄. 없으면 null 이고, 새 문서면 쓰지 않는다
 */
public record KnowledgeWriteRequest(
    String documentKey,
    String title,
    String content,
    Long memoryId,
    Long executionId,
    Long conversationId,
    boolean externalRead,
    List<Mark> provenance,
    String summary,
    List<Long> replaces,
    String collection,
    MemoryKinds kinds,
    String changeNote) {

    public KnowledgeWriteRequest {
        provenance = provenance == null ? List.of() : List.copyOf(provenance);
        replaces = replaces == null ? List.of() : List.copyOf(replaces);
    }


    /** 종류를 주지 않는 요청이다. */
    public KnowledgeWriteRequest(
        String documentKey, String title, String content, Long memoryId, Long executionId, Long conversationId, boolean externalRead,
        List<Mark> provenance, String summary, List<Long> replaces, String collection) {
        this(documentKey, title, content, memoryId, executionId, conversationId, externalRead, provenance, summary, replaces, collection, null, null);
    }


    /** collection 을 고르지 않는 요청이다. 새 문서는 {@code knowledge} 에 둔다. */
    public KnowledgeWriteRequest(
        String documentKey, String title, String content, Long memoryId, Long executionId, Long conversationId, boolean externalRead,
        List<Mark> provenance, String summary, List<Long> replaces) {
        this(documentKey, title, content, memoryId, executionId, conversationId, externalRead, provenance, summary, replaces, null);
    }


    /** 합치지 않는 요청이다. */
    public KnowledgeWriteRequest(
        String documentKey, String title, String content, Long memoryId, Long executionId, Long conversationId, boolean externalRead,
        List<Mark> provenance, String summary) {
        this(documentKey, title, content, memoryId, executionId, conversationId, externalRead, provenance, summary, List.of());
    }


    /** 요약을 주지 않는 요청이다. 작업 지식 쓰기처럼 요약 칸이 없는 쪽이 쓴다. */
    public KnowledgeWriteRequest(
        String documentKey, String title, String content, Long memoryId, Long executionId, Long conversationId, boolean externalRead,
        List<Mark> provenance) {
        this(documentKey, title, content, memoryId, executionId, conversationId, externalRead, provenance, null);
    }
}
