package com.bifos.assistant.chat.nextturn.application.dto;

import com.bifos.assistant.chat.conversation.domain.Conversation;

/**
 * 스킬 맡기기의 질문을 저장한 결과다(docs/features/chat/assistant-hub/spec.md 의 REQ10).
 *
 * @param conversation 질문을 저장한 대화
 * @param messageId 저장한 질문 메시지 번호
 */
public record SkillDelegationQuestion(Conversation conversation, Long messageId) {
}
