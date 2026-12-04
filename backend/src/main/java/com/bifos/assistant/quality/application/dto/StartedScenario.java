package com.bifos.assistant.quality.application.dto;

/**
 * 시나리오를 시작한 결과다.
 *
 * @param created 새로 시작했으면 참. 이미 도는 같은 그룹의 시나리오를 돌려줬으면 거짓
 */
public record StartedScenario(ScenarioRunView run, boolean created) {
}
