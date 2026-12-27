package com.bifos.assistant.mcp.tool.connector.application.dto;

/**
 * {@code connection_resume} 의 결과다.
 *
 * @param guide 이번 답에서 할 일
 */
public record ConnectionResumeReply(ConnectionResumeStatus status, String guide) {
}
