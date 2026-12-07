package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import java.util.List;

/**
 * 모델이 지식 문서 하나를 쓰거나 고치려는 요청이다(ADR-20261203 / personal-knowledge). 주인과 범위, collection 은 받지 않는다. 주인은 요청자이고 범위는
 * {@code USER}, collection 은 {@code knowledge} 다. 값 검사는 부르는 쪽이 마쳤다. 출처와 상관없이 바로 쓴다(ADR-20261204 / memory-auto-save).
 *
 * @param documentKey 새 문서의 key. 고치기면 쓰지 않는다
 * @param memoryId 고칠 문서 번호. 새 문서면 null 이다
 * @param externalRead 그 대화가 바깥 글을 읽었는가. 기록에 남긴다
 * @param provenance 쓰거나 고친 문서에 더할 출처 표시. 없으면 빈 목록이다
 * @param summary 매 실행의 요약 구역에 들 한 줄 요약. null 이면 새 문서는 빈 글, 고치기는 지금 요약을 둔다
 * @param replaces 새 문서가 합쳐 대신할 옛 주제 문서 번호. 합치기가 아니면 빈 목록이다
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
    List<Long> replaces) {

    public KnowledgeWriteRequest {
        provenance = provenance == null ? List.of() : List.copyOf(provenance);
        replaces = replaces == null ? List.of() : List.copyOf(replaces);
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
