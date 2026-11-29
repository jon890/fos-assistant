package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 맡긴 일 카드 그만두기의 응답이다.
 *
 * @param card 답을 낸 뒤 다시 읽은 그 카드. 멈춤이 아직 적히지 않았으면 진행 중으로 읽힐 수 있다. 카드가 없어졌으면 null
 */
public record TaskStopView(TaskStopResult result, TaskCardView card) {
}
