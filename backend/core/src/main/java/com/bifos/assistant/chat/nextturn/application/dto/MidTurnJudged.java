package com.bifos.assistant.chat.nextturn.application.dto;

/**
 * 답 중 글 판단 한 번의 결과다(docs/features/chat/mid-turn-message/design.md 의 「판단 호출」).
 *
 * @param executionId 판단 줄 번호. 줄을 만들지 못했으면 null 이다
 * @param elapsedMs 판단 실행을 시작해 결과를 확인하기까지
 */
public record MidTurnJudged(MidTurnVerdict verdict, Long executionId, long elapsedMs) {
}
