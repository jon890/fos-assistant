package com.bifos.assistant.quality.application.dto;

/**
 * 관리자가 고를 시나리오 하나다.
 *
 * @param stable 하루 한 번 자동 실행의 대상인가. 아니면 관리자가 골라야만 돈다
 */
public record ScenarioDefinitionView(String id, String title, int version, int stepCount, boolean stable) {
}
