package com.bifos.assistant.connector.secret.application.dto;

import java.io.InputStream;

/**
 * 중계가 Hermes 에 돌려줄 답이다. 원격 서버의 본문을 흘려보낼 때는 {@code stream} 이, 중계가 만든 답은 {@code body} 가 있다. 문자열 표현에 본문과
 * session 을 넣지 않는다.
 *
 * @param stream 흘려보낼 원격 서버의 본문. 부르는 쪽이 다 읽고 닫는다. 없으면 null
 */
public record RelayAnswer(int status, String contentType, String sessionId, byte[] body, InputStream stream) {

    public static RelayAnswer status(int status) {
        return new RelayAnswer(status, null, null, new byte[0], null);
    }


    public static RelayAnswer json(byte[] body, String sessionId) {
        return new RelayAnswer(200, "application/json", sessionId, body, null);
    }


    @Override
    public String toString() {
        return "RelayAnswer[" + status + "]";
    }
}
