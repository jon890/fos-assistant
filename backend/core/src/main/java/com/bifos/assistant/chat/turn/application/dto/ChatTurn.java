package com.bifos.assistant.chat.turn.application.dto;

import java.util.UUID;

/**
 * 대화 한 turn 의 결과다.
 *
 * @param conversationPublicId 사건과 응답에 싣는 대화의 공개 식별자
 * @param executionId 이 답을 만든 루트 실행
 * @param messageId 저장한 답 메시지의 번호. 스트림이 마지막에 이 번호를 보낸다
 * @param noticeSummary 예약 작업의 답 끝에서 뗀 알림용 요약 한 줄. 다른 turn 이거나 모델이 쓰지 않았으면 null 이다(알림 스펙 DECISION25)
 */
public record ChatTurn(
    Long conversationId,
    UUID conversationPublicId,
    Long executionId,
    String assistantText,
    Long messageId,
    boolean cancelled,
    String noticeSummary) {

    public ChatTurn(
        Long conversationId, UUID conversationPublicId, Long executionId, String assistantText, Long messageId, boolean cancelled) {
        this(conversationId, conversationPublicId, executionId, assistantText, messageId, cancelled, null);
    }
}
