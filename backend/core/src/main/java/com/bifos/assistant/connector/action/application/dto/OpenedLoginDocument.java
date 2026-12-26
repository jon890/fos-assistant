package com.bifos.assistant.connector.action.application.dto;

/**
 * 로그인 카드의 자리를 넘겨받은 turn 이 그 카드의 탭에 연 새 문서다.
 *
 * @param cardId 자리를 내준 카드
 * @param document 그 문서가 열린 시각({@code performance.timeOrigin})
 */
public record OpenedLoginDocument(Long cardId, double document) {
}
