package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration.FailureKind;

/**
 * 범주 없이 개인 구독 provider 로 돈 실행이 실패했고, 선언의 패턴으로 까닭을 나눴다는 사건이다. 모델을 고정한 품질 확인이 까닭을 적을 때 쓴다.
 *
 * <p>나눈 종류만 담는다. provider 가 준 원문과 계정 정보는 넣지 않는다.
 */
public record PinnedRunFailed(Long agentId, String provider, FailureKind kind) {
}
