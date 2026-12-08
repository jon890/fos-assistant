package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;

/**
 * 시나리오 단계 하나의 판정이다. 통과면 까닭이 없다.
 *
 * @param reason 통과하지 못한 까닭. 결과의 {@code reason} 칸에 그대로 들어간다
 */
public record ScenarioVerdict(ScenarioStepStatus status, String reason) {

    public static final ScenarioVerdict PASSED = new ScenarioVerdict(ScenarioStepStatus.PASSED, null);


    public static ScenarioVerdict failed(String reason) {
        return new ScenarioVerdict(ScenarioStepStatus.FAILED, reason);
    }
}
