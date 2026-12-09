package com.bifos.assistant.quality.application.dto;

/** 뜻 판정 결과다. {@code reason} 이 비어 있으면 까닭 줄을 남기지 않는다. */
public record ScenarioJudgement(boolean match, String reason) {
}
