package com.bifos.assistant.connector.action.application.dto;

/**
 * 새 답에 자리를 내준 로그인 카드의 탭이다. 그 탭이 연 창도 하나씩 따로 둔다.
 *
 * @param cardId 자리를 내준 카드
 * @param document 자리를 넘길 때 그 탭에 있던 문서가 열린 시각({@code performance.timeOrigin})
 */
public record YieldedLoginTab(Long cardId, double document) {
}
