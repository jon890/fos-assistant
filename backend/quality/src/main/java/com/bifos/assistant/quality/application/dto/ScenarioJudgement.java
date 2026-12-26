package com.bifos.assistant.quality.application.dto;

/**
 * 뜻 판정 결과다.
 *
 * @param match 모델이 나눈 조건이 모두 맞으면 참
 * @param reason 틀린 조건의 근거를 앞에 두고 이은 글. 비어 있으면 까닭 줄을 남기지 않는다
 */
public record ScenarioJudgement(boolean match, String reason) {
}
