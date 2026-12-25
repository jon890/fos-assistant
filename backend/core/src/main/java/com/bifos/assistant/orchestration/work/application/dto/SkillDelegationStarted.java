package com.bifos.assistant.orchestration.work.application.dto;

import com.bifos.assistant.chat.conversation.domain.Conversation;

/**
 * 스킬 맡기기를 하위 작업 하나인 일로 저장한 결과다. 줄을 서 있어 아직 시작하지 않았을 수 있다.
 *
 * @param conversation 질문을 남긴 대화
 * @param executionId 맡긴 실행 번호. 아직 시작하지 않았으면 null
 */
public record SkillDelegationStarted(Conversation conversation, Long executionId) {
}
