package com.bifos.assistant.followup.application.dto;

/**
 * 기본 대화가 보일 할 일 한 줄이다.
 *
 * @param answerExecutionId 이 줄을 낸 기본 대화의 답의 실행 번호(루트 실행). 다른 대화에서 났거나 사람이 직접 더했으면 null 이다. 화면은 이 번호의 답 아래에
 * 카드를 그린다
 */
public record RoomFollowUp(FollowUpSnapshot followUp, Long answerExecutionId) {
}
