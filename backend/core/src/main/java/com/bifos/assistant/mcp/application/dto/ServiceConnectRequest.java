package com.bifos.assistant.mcp.application.dto;

/**
 * 대화의 서비스 연결 도구 인자다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」). 주소와 플러그인 번호 가운데 하나만 있다.
 *
 * @param url 연결할 서비스의 공식 웹 주소. 번호로 부르면 {@code null} 이다
 * @param connectorId 연결할 플러그인 번호. 주소로 부르면 {@code null} 이다
 */
public record ServiceConnectRequest(String url, String connectorId) {

    /** 주소로 연결을 청한다. */
    public ServiceConnectRequest(String url) {
        this(url, null);
    }


    /** 플러그인 번호로 연결을 청한다. */
    public static ServiceConnectRequest ofConnector(String connectorId) {
        return new ServiceConnectRequest(null, connectorId);
    }
}
