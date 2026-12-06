package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 보낼 모델과 그 모델로 시작한 실행이다.
 *
 * @param appliedRevision 개인 구독 범주 실행이 시작할 때 그 profile 에 반영됐다고 확인한 토큰 번호. 공용 범주이거나 확인한 번호가 없으면
 * null 이다. 인증 실패를 거절로 볼지 정할 때 쓴다(Claude 구독 설계 「인증 실패를 거절로 보는 조건」)
 */
public record StartedModelExecution<T>(ResolvedModelTier model, T execution, String appliedRevision) {

    public StartedModelExecution(ResolvedModelTier model, T execution) {
        this(model, execution, null);
    }
}
