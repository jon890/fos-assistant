package com.bifos.assistant.connector.secret.application.dto;

/**
 * 중계 경로가 받은 요청 하나다. 문자열 표현에 표식, session, 본문을 넣지 않는다.
 *
 * @param method {@code POST}, {@code GET}, {@code DELETE}
 * @param token 경로의 중계 표식
 * @param sessionId 요청의 {@code Mcp-Session-Id}. 없으면 null
 * @param protocolVersion 요청의 {@code MCP-Protocol-Version}. 없으면 null
 * @param lastEventId 요청의 {@code Last-Event-ID}. 없으면 null
 * @param body {@code POST} 본문. 다른 방법이면 null
 */
public record RelayRequest(String method, String token, String sessionId, String protocolVersion, String lastEventId, byte[] body) {

    @Override
    public String toString() {
        return "RelayRequest[" + method + "]";
    }
}
