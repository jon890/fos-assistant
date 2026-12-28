package com.bifos.assistant.connector.oauth.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 관리자 화면에 보일 앱 설정이다. client secret 은 표시할 앞부분만 담는다.
 *
 * @param connectorTitles 이 앱 줄을 쓰는 플러그인의 이름. 카탈로그에 있는 것만 담는다
 */
public record ConnectorOAuthAppStatus(
    String connectorId,
    String connectorTitle,
    List<String> connectorTitles,
    String provider,
    String clientId,
    String appSlug,
    boolean set,
    String prefix,
    Long updatedBy,
    Instant updatedAt) {
}
