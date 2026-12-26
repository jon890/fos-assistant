package com.bifos.assistant.mcp.tool.delegate.application.dto;

/**
 * 맡기기 도구의 거절이다. 다음 방법은 {@code McpToolResult} 가 {@code next} 칸으로 더한다.
 *
 * @param code 거절한 쪽이 정한 코드. 맡기기, 계획, 원문 넘기기, 질문 답이 저마다 갖는다
 */
public record DelegateFailure(String code, String message) {
}
