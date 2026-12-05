package com.bifos.assistant.chat.nextturn.application.dto;

/**
 * 점검 자리에서 사람 없이 이어진 turn 의 답이다. {@code CheckSpotAnswers} 가 결과 메시지로 바꾼다.
 *
 * @param userId 대화 주인
 * @param conversationId 점검 자리의 대화 번호
 * @param agentId 점검 자리의 에이전트. 살펴보기 줄을 찾지 못할 때의 이름표다
 * @param rootExecutionId 이어진 turn 의 루트 실행 번호
 * @param text 답 글
 */
public record CheckSpotAnswer(Long userId, Long conversationId, Long agentId, Long rootExecutionId, String text) {
}
