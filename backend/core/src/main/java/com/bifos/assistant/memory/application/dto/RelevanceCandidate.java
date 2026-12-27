package com.bifos.assistant.memory.application.dto;

/**
 * 관련도를 셀 기억 항목 하나다.
 *
 * @param memoryId 항목 번호
 * @param title 제목
 * @param plainBody 본문. null 이면 그 항목은 제목만으로 센다
 * @param ownerId 주인 사용자 번호. 임베딩 지문을 만들 주인 key 를 고른다
 * @param keywordOnly 참이면 의미 점수를 매기지 않는다. 가린 글의 복사본은 저장된 임베딩이 원문으로 만든 것이라 키워드 점수만 쓴다
 */
public record RelevanceCandidate(Long memoryId, String title, String plainBody, Long ownerId, boolean keywordOnly) {

    public RelevanceCandidate(Long memoryId, String title, String plainBody, Long ownerId) {
        this(memoryId, title, plainBody, ownerId, false);
    }


    @Override
    public String toString() {
        return "RelevanceCandidate[memoryId=" + memoryId + "]";
    }
}
