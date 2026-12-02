package com.bifos.assistant.connector.secret.application.dto;

import java.util.Map;

/**
 * 값 받기의 결과다. 거절이면 {@code rejection} 만 있다.
 *
 * @param oauthTokenUrl 단추 연결이면 본 연결의 토큰 통로 주소, 아니면 null
 */
public record CredentialRedeemed(CredentialRejection rejection, Map<String, String> values, String oauthTokenUrl) {

    /** 값을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "CredentialRedeemed[" + (rejection == null ? "ok" : rejection.word()) + "]";
    }
}
