package com.bifos.assistant.memory.application.dto;

import java.util.List;

/**
 * 에이전트가 남기려는 사실 하나다. 모양 검사를 마친 값이다.
 *
 * @param summary 한 줄 요약. 주지 않았으면 null 이고, 빈 글이면 요약이 없다
 * @param collection 둘 collection. 고르지 않았으면 기본 collection 이다
 * @param memoryId 같은 사실을 고칠 기존 항목 번호. 새 항목이면 null 이다
 * @param executionId 이 호출의 origin 실행 번호
 * @param conversationId 그 실행의 대화 번호. 대화 밖의 실행이면 null 이다
 * @param sensitive 모델이 민감한 내용이라고 했는가. 참이면 늘 제안이다. 저장하는 값이 아니다
 * @param direct 바로 저장 조건을 모두 만족하는가. 민감해 보이는지와 collection 은 여기서 다시 본다
 * @param externalRead 그 대화가 이 호출 전에 바깥 글을 읽는 도구를 불렀는가. 승인 카드가 보인다
 * @param archivable 모델이 자동 보관을 허락했는가. 새 항목에만 적는다(ADR-20261015 / memory-maintenance)
 * @param replaces 새 항목이 대신할 옛 항목 번호. 합치기가 아니면 빈 목록이다(docs/features/memory/memory/spec.md 의 REQ6)
 */
public record MemoryRememberRequest(
    String title,
    String content,
    String summary,
    String collection,
    boolean sensitive,
    Long memoryId,
    Long executionId,
    Long conversationId,
    boolean direct,
    boolean externalRead,
    boolean archivable,
    List<Long> replaces) {

    public MemoryRememberRequest {
        replaces = replaces == null ? List.of() : List.copyOf(replaces);
    }


    /** 합치기가 아닌 요청이다. */
    public MemoryRememberRequest(
        String title,
        String content,
        String summary,
        String collection,
        boolean sensitive,
        Long memoryId,
        Long executionId,
        Long conversationId,
        boolean direct,
        boolean externalRead,
        boolean archivable) {
        this(title, content, summary, collection, sensitive, memoryId, executionId, conversationId, direct, externalRead,
            archivable, List.of());
    }


    /** 제목과 본문을 빼고 낸다. 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemoryRememberRequest[collection=" + collection + ", sensitive=" + sensitive + ", memoryId="
            + memoryId + ", executionId=" + executionId + ", direct=" + direct + ", externalRead=" + externalRead + ", archivable=" + archivable + ", replaces=" + replaces + "]";
    }
}
