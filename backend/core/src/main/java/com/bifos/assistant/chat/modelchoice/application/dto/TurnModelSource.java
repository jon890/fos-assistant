package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.model.domain.type.ModelTier;

/**
 * 대화의 turn 이 AI 계정과 단계를 어디서 읽는지다.
 *
 * @param accepted 결과를 전할 일이 받을 때 정한 계정. 있으면 다른 칸보다 먼저 본다. 없으면 null 이다
 * @param followedExecutionId 이미 시작한 일을 이으면 계정을 따를 실행. 아니거나 모르면 null 이다
 * @param followsItself 그 실행 자신을 따른다. 거짓이면 그 실행이 속한 트리의 루트, 곧 일을 맡기거나 카드를 띄운 turn 을 따른다
 * @param followsConversation 대화가 고른 모델을 읽는다. 거짓이면 사용자 기본 모델이다
 * @param tier 자동 turn 이 정해 둔 단계. 없으면 null 이다
 */
public record TurnModelSource(AcceptedAccount accepted, Long followedExecutionId, boolean followsItself, boolean followsConversation, ModelTier tier) {
}
