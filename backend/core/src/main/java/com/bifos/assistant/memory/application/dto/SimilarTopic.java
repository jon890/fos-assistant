package com.bifos.assistant.memory.application.dto;

/** 비슷한 주제로 걸린 문서 하나다. 도구 결과에 번호와 주제, collection 만 보인다. 본문은 담지 않는다. */
public record SimilarTopic(Long id, String title, String collection) {

    /** 주제를 빼고 낸다. 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "SimilarTopic[id=" + id + ", collection=" + collection + "]";
    }
}
