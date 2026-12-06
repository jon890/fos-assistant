package com.bifos.assistant.task.application.dto;

import com.bifos.assistant.proactive.check.domain.ResumeItems;

/**
 * 브리핑 답과 항목 번호로 찾은 짚은 일이다.
 *
 * @param checkId 그 답을 남긴 브리핑 줄
 * @param conversationId 그 답이 있는 기본 대화
 * @param answerMessageId 누른 답 메시지 번호
 */
public record ResumeFound(Long checkId, Long conversationId, Long answerMessageId, ResumeItems.Item item) {
}
