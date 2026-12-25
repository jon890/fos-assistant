package com.bifos.assistant.chat.nextturn.application.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * 답 중 글 판단 한 번을 실행 기록 사건의 {@code detail} 에 적는 값이다. 칸 이름과 차례가 저장되는 JSON 그대로이고, 값이 없는 칸도 null 로 적는다.
 *
 * @param pendingId 판단한 대기 글의 번호
 * @param intent 모델이 고른 뜻. 고르지 못했으면 null
 * @param target 모델이 낸 멈출 대상
 * @param card 모델이 낸 카드 번호
 * @param applied 실제로 반영한 결과
 * @param failure 판단이나 멈춤이 실패한 까닭. 없으면 null
 */
@JsonPropertyOrder({"pendingId", "intent", "ambiguous", "target", "card", "followUp", "applied", "failure", "elapsedMs"})
public record MidTurnJudgeDetail(
    Long pendingId, String intent, boolean ambiguous, String target, String card, boolean followUp, String applied, String failure,
    long elapsedMs) {
}
