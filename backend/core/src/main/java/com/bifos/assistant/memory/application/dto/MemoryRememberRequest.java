package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import java.util.List;

/**
 * 에이전트가 남기려는 사실 하나다. 모양 검사를 마친 값이다. 출처와 상관없이 바로 저장한다(ADR-20261204 / memory-auto-save).
 *
 * @param summary 한 줄 요약. 주지 않았으면 null 이고, 빈 글이면 요약이 없다
 * @param collection 둘 collection. 고르지 않았으면 기본 collection 이다
 * @param memoryId 같은 사실을 고칠 기존 항목 번호. 새 항목이면 null 이다
 * @param executionId 이 호출의 origin 실행 번호
 * @param conversationId 그 실행의 대화 번호. 대화 밖의 실행이면 null 이다
 * @param externalRead 그 대화가 이 호출 전에 바깥 글을 읽는 도구를 불렀는가. 기록에 남긴다
 * @param replaces 새 항목이 대신할 옛 항목 번호. 합치기가 아니면 빈 목록이다(docs/features/memory/memory/spec.md 의 REQ6)
 * @param provenance 저장하거나 고친 항목에 더할 출처 표시. 없으면 빈 목록이다
 * @param kinds 붙일 종류. 주지 않았으면 null 이고 지금 종류를 둔다
 * @param changeNote 고칠 때 대화에 보일 바뀐 점 한 줄. 없으면 null 이고, 새 항목이면 쓰지 않는다
 */
public record MemoryRememberRequest(
    String title,
    String content,
    String summary,
    String collection,
    Long memoryId,
    Long executionId,
    Long conversationId,
    boolean externalRead,
    List<Long> replaces,
    List<Mark> provenance,
    MemoryKinds kinds,
    String changeNote) {

    public MemoryRememberRequest {
        replaces = replaces == null ? List.of() : List.copyOf(replaces);
        provenance = provenance == null ? List.of() : List.copyOf(provenance);
    }


    /** 종류를 주지 않는 요청이다. */
    public MemoryRememberRequest(
        String title, String content, String summary, String collection, Long memoryId, Long executionId, Long conversationId, boolean externalRead,
        List<Long> replaces, List<Mark> provenance) {
        this(title, content, summary, collection, memoryId, executionId, conversationId, externalRead, replaces, provenance, null, null);
    }


    /** 제목과 본문을 빼고 낸다. 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemoryRememberRequest[collection=" + collection + ", memoryId=" + memoryId + ", executionId=" + executionId
            + ", externalRead=" + externalRead + ", replaces=" + replaces + ", provenance=" + provenance + "]";
    }
}
