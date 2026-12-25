package com.bifos.assistant.memory.application.dto;

/**
 * 사용자가 질문 카드에서 보고 고른 저장 내용이다.
 *
 * @param agentId 물은 실행의 에이전트. 그 에이전트가 받는 영역에만 저장한다
 * @param executionId 물은 실행
 * @param external 물을 때 그 대화가 바깥 글을 읽었는가
 */
public record CardMemory(
    Long userId, Long agentId, Long conversationId, Long executionId, String title, String content, String collection, boolean external) {

    /** 제목과 본문을 빼고 낸다. 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "CardMemory[executionId=" + executionId + ", collection=" + collection + ", external=" + external + "]";
    }
}
