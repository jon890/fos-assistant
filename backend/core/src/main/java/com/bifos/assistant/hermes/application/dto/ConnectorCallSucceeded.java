package com.bifos.assistant.hermes.application.dto;

import java.time.Instant;

/**
 * Control Plane 이 대시보드로 보낸 플러그인 도구 호출 하나가 성공했다. 승인한 실행처럼 Hermes 가 도구 기록을 보내지 않는 호출이다. 연결 확인은 내지 않는다.
 *
 * @param profile 호출한 profile
 * @param connectorId 플러그인 ID
 * @param revision 본문에 넣은 값을 푼 연결의 {@code updatedAt}. 값 없이 보냈으면 null
 */
public record ConnectorCallSucceeded(String profile, String connectorId, Instant revision) {
}
