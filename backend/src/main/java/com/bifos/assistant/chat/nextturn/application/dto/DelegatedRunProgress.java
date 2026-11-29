package com.bifos.assistant.chat.nextturn.application.dto;

/**
 * 다른 에이전트에게 맡긴 실행의 마지막 중간 안내가 실행 줄에 적혔다. 대화를 보는 창이 맡긴 일 카드를 다시 읽게 한다(spec mobile-default-chat
 * REQ8).
 *
 * <p>안내 글은 싣지 않는다. 화면은 카드 조회로 읽는다. 받는 쪽이 대화의 turn 이 바로 맡긴 위임인지 다시 읽어 정한다.
 *
 * @param conversationId 맡긴 실행의 대화
 * @param executionId 안내를 적은 맡긴 실행
 */
public record DelegatedRunProgress(Long conversationId, Long executionId) {
}
