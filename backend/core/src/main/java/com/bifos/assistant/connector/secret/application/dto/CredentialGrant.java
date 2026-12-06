package com.bifos.assistant.connector.secret.application.dto;

/**
 * 표식이 묶인 것이다.
 *
 * @param decisionId 허용한 판정 줄 번호. 허용한 줄은 바뀌지 않아 받을 때 다시 읽지 않는다
 */
public record CredentialGrant(
    long decisionId, long connectionId, String connectorId, long userId, String profile, String rootSessionId, String sessionId,
    String toolCallId) {

    /** session 과 호출 id 를 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "CredentialGrant[connectionId=" + connectionId + "]";
    }
}
