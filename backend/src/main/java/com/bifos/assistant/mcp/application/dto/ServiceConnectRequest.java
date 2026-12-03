package com.bifos.assistant.mcp.application.dto;

/**
 * 대화의 사이트 연결 도구 인자다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」).
 *
 * @param url 연결할 서비스의 공식 웹 주소
 * @param then 연결과 함께 부탁한 일이 있는가
 */
public record ServiceConnectRequest(String url, boolean then) {
}
