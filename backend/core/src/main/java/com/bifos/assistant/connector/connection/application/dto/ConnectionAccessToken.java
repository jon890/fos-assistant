package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.hermes.domain.ConnectorCallError;

/**
 * 단추로 연결한 원격 플러그인의 헤더에 넣을 access token 이거나 받지 못한 까닭이다.
 *
 * @param value access token. 받지 못했으면 null
 * @param failure 다시 연결해야 하면 {@code CREDENTIAL_REJECTED}, 서비스나 앱 설정 문제로 지금 받지 못했으면 {@code UNAVAILABLE}. 받았으면 null
 */
public record ConnectionAccessToken(String value, ConnectorCallError failure) {

    public static ConnectionAccessToken of(String value) {
        return new ConnectionAccessToken(value, null);
    }


    public static ConnectionAccessToken failed(ConnectorCallError failure) {
        return new ConnectionAccessToken(null, failure);
    }


    /** 토큰을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "ConnectionAccessToken[failure=" + failure + "]";
    }
}
