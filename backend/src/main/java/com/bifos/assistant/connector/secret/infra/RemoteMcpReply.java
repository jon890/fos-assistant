package com.bifos.assistant.connector.secret.infra;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;

/**
 * 원격 MCP 서버의 답 하나다. 본문은 부르는 쪽이 읽고 닫는다. 문자열 표현에 본문과 session 을 넣지 않는다.
 *
 * @param sessionId 답의 {@code Mcp-Session-Id}. 없으면 null
 */
public record RemoteMcpReply(int status, String contentType, String sessionId, InputStream body) implements Closeable {

    @Override
    public void close() throws IOException {
        body.close();
    }


    @Override
    public String toString() {
        return "RemoteMcpReply[" + status + "]";
    }
}
