package com.bifos.assistant.mcp.application;

import java.util.LinkedHashMap;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.shared.util.RunRetryBudget;
import java.util.Map;

/** 도구가 일시 실패했을 때 실행과 사유마다 한 번만 모델에 다음 시도를 제안한다. 인자와 예외 원문은 보관하지 않는다. */
public final class McpToolRetries {
    private final RunRetryBudget budget = new RunRetryBudget();


    public static boolean temporary(RuntimeException failure) {
        return !(failure instanceof ApiException api) || api.code() == ErrorCode.INTERNAL_ERROR;
    }


    public Map<String, Object> server(McpCaller caller, String tool) {
        return server(caller, tool, "unavailable");
    }


    public Map<String, Object> server(McpCaller caller, String tool, String status) {
        return offer(caller, tool, Map.of("code", "INTERNAL_ERROR", "status", status), "server_error",
            "서버에서 도구 요청을 처리하지 못했다.", "잠시 기다렸다가 요청 번호를 포함한 모든 인자를 그대로 두고 같은 도구를 한 번만 다시 부른다");
    }


    public Map<String, Object> offer(McpCaller caller, String status, String reason, String message, String next) {
        return offer(caller, status, Map.of("status", status), reason, message, next);
    }


    public Map<String, Object> recheck(McpCaller caller, String tool, String code, String message, String next) {
        return offer(caller, tool, Map.of("code", code), "state_changed", message, next);
    }


    private Map<String, Object> offer(McpCaller caller, String key, Map<String, String> fields, String reason, String message, String next) {
        boolean retry = budget.take(caller.executionId(), key + "/" + reason);
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("reason", retry ? reason : "retry_exhausted");
        body.put("message", message);
        body.put("remaining_attempts", retry ? 1 : 0);
        body.put("retry_after_seconds", retry ? 2 : 0);
        return McpToolService.jsonFailure(body, retry ? ToolFailureText.alternative(message, next) : ToolFailureText.askUser(message));
    }
}
