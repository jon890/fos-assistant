package com.bifos.assistant.browser.lock.application.dto;

/**
 * 사람 차지를 만드는 카드 하나다.
 *
 * @param work 카드를 띄운 일의 차례 열쇠
 * @param answerConversationId 대화의 답이 띄운 카드면 그 대화 번호. 하위 작업처럼 대화의 답이 아닌 일이 띄웠으면 {@code null}
 */
public record HumanCard(String work, Long answerConversationId) {
}
