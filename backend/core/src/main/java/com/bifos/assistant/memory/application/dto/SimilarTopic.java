package com.bifos.assistant.memory.application.dto;

/**
 * 비슷한 주제로 걸린 문서 하나다. 도구 결과에 번호와 주제, collection 만 보인다. 본문은 담지 않는다.
 *
 * @param document 문서(knowledge_write 로 고친다)인가. 거짓이면 기억 항목(memory_remember 로 고친다)이다
 */
public record SimilarTopic(Long id, String title, String collection, boolean document) {

    /** 주제를 빼고 낸다. 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "SimilarTopic[id=" + id + ", collection=" + collection + ", document=" + document + "]";
    }
}
