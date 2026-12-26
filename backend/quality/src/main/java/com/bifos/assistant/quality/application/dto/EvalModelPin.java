package com.bifos.assistant.quality.application.dto;

/**
 * 평가가 고정할 모델이다. 관리자 API 가 받은 값을 그대로 넘기고, 값의 길이와 강도는 대화의 모델 고르기와 같은 규칙으로 평가 시작이 본다.
 *
 * @param reasoningEffort 없으면 그 모델의 기본 강도다
 */
public record EvalModelPin(String provider, String model, String reasoningEffort) {
}
