package com.bifos.assistant.memory.application.dto;

/**
 * 모델이 지식 문서 하나를 쓰거나 고치려는 요청이다(ADR-20261203 / personal-knowledge). 주인과 범위, collection 은 받지 않는다. 주인은 요청자이고 범위는
 * {@code USER}, collection 은 {@code knowledge} 다. 값 검사는 부르는 쪽이 마쳤다.
 *
 * @param documentKey 새 문서의 key. 고치기면 쓰지 않는다
 * @param memoryId 고칠 문서 번호. 새 문서면 null 이다
 * @param direct 부르는 쪽이 실행의 출처로 판정한 바로 저장 조건. 거짓이면 제안이다
 * @param externalRead 그 대화가 바깥 글을 읽었는가. 기록에 남긴다
 */
public record KnowledgeWriteRequest(
    String documentKey,
    String title,
    String content,
    Long memoryId,
    Long executionId,
    Long conversationId,
    boolean direct,
    boolean externalRead) {
}
