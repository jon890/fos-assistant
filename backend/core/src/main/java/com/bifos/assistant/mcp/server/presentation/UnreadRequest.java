package com.bifos.assistant.mcp.server.presentation;

import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;

/**
 * 번호를 읽지 못한 요청의 답이다. JSON-RPC 는 번호를 null 로 답하게 하는데 SDK 의 답은 null 인 번호를 받지 않아 따로 둔다.
 * 도구 호출에 이르지 못해 모델에게 가지 않으므로 다음 방법을 붙이지 않는다.
 */
public record UnreadRequest(String jsonrpc, String id, JSONRPCError error) {


    /** 본문이 JSON 객체가 아니다. */
    public static final UnreadRequest PARSE_ERROR = of(ErrorCodes.PARSE_ERROR, "Parse error");
    /** JSON 이지만 JSON-RPC 메시지가 아니다. */
    public static final UnreadRequest INVALID_REQUEST = of(ErrorCodes.INVALID_REQUEST, "Invalid Request");

    private static UnreadRequest of(int code, String message) {
        return new UnreadRequest(McpSchema.JSONRPC_VERSION, null, new JSONRPCError(code, message));
    }
}
