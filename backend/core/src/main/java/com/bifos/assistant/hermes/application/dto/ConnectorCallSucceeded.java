package com.bifos.assistant.hermes.application.dto;

/**
 * Control Plane 이 대시보드로 보낸 플러그인 도구 호출 하나가 성공했다. 승인한 실행처럼 Hermes 가 도구 기록을 보내지 않는 호출이다. 연결 확인은 내지 않는다.
 *
 * @param profile 호출한 profile
 * @param connectorId 플러그인 ID
 */
public record ConnectorCallSucceeded(String profile, String connectorId) {
}
