package com.bifos.assistant.finishedwork.application.dto;

import java.util.UUID;

/**
 * 「대화에서 보기」 가 갈 곳이다. 지우지 않은 기본 대화 안의 답 하나와, 있으면 그 아래 카드 하나다.
 *
 * @param conversationId 기본 대화의 공개 번호
 * @param executionId 갈 답의 실행 번호. {@code messageId} 가 있으면 null
 * @param messageId 질문 메시지 아래 카드면 그 메시지 번호. 아니면 null
 * @param card 카드 열쇠({@code task:<번호>}, {@code work:<번호>}). 카드가 없는 줄은 null
 */
public record ChatPlace(UUID conversationId, Long executionId, Long messageId, String card) {
}
