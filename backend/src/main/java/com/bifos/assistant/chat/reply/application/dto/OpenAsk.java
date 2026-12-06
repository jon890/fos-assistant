package com.bifos.assistant.chat.reply.application.dto;

import java.time.Instant;

/**
 * 답하지 않은 선택 카드가 든 답 하나다.
 *
 * @param messageId 그 답 메시지 번호
 * @param executionId 그 답을 남긴 실행 번호
 * @param createdAt 그 답을 저장한 때
 * @param place 답하지 않은 첫 카드의 첫 질문 이름표, 없으면 묻는 문장 앞 20자
 * @param askIndex 답하지 않은 첫 카드의 순번. 0부터 센다
 * @param nextQuestionId 알림 줄을 건너뛴 바로 다음 내 글의 번호. 없거나 그 글이 steer 이거나 다른 답을 가리키면 null 이다
 */
public record OpenAsk(Long messageId, Long executionId, Instant createdAt, String place, int askIndex, Long nextQuestionId) {
}
