package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.domain.QualityRun;

/**
 * 시나리오 줄을 열어 본 결과다.
 *
 * @param created 새로 만들었으면 참. 이미 도는 시나리오를 돌려줬으면 거짓
 */
public record OpenedScenario(QualityRun run, boolean created) {
}
