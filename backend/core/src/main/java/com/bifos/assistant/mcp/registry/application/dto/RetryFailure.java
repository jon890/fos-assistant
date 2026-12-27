package com.bifos.assistant.mcp.registry.application.dto;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

/**
 * 한 실행에서 한 번만 다시 부르게 하는 일시 장애의 결과다. 두 번째부터는 멈추고 사용자에게 알리게 한다.
 *
 * @param code 서버 오류의 코드. 없으면 null 이다
 * @param reason 실패의 사유 코드. 더 부를 수 없으면 {@code retry_exhausted} 다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RetryFailure(ErrorCode code, Status status, String reason, String message,
    @JsonProperty("remaining_attempts") int remainingAttempts, @JsonProperty("retry_after_seconds") int retryAfterSeconds) {


    public static final String SERVER_ERROR = "server_error";
    public static final String SERVER_MESSAGE = "서버에서 도구 요청을 처리하지 못했다.";
    public static final String SERVER_NEXT = "잠시 기다렸다가 요청 번호를 포함한 모든 인자를 그대로 두고 같은 도구를 한 번만 다시 부른다";

    /** 다시 부를 수 있는 실패의 상태다. */
    @RequiredArgsConstructor
    public enum Status {
        UNAVAILABLE("unavailable"),
        /** 내 파일 도구가 모델에게 주는 표기다. */
        FILE_UNAVAILABLE("UNAVAILABLE");


        private final String wire;


        @JsonValue
        public String wire() {
            return wire;
        }
    }


    /**
     * 권한 거절 같은 업무 오류는 서버의 일시 장애로 처리하지 않는다. 브라우저를 잠시 쓸 수 없는 것은 거절이 아니라 일시 장애다.
     * 그 밖의 예외는 원문으로 원인을 추측할 수 없어 읽기나 중복 방지가 보장된 요청에서만 한 번 더 시도할 후보로 본다.
     */
    public static boolean temporary(RuntimeException failure) {
        return !(failure instanceof ApiException api) || api.code() == ErrorCode.INTERNAL_ERROR || api.code() == ErrorCode.BROWSER_UNAVAILABLE;
    }


    /** 까닭을 밝히지 않는 서버 오류다. 횟수는 도구마다 센다. */
    public static McpToolResult server(RunRetryBudget budget, McpCaller caller, McpToolName tool) {
        return server(budget, caller, tool, Status.UNAVAILABLE);
    }


    public static McpToolResult server(RunRetryBudget budget, McpCaller caller, McpToolName tool, Status status) {
        return result(budget.take(caller.executionId(), tool.wire() + "/" + SERVER_ERROR), ErrorCode.INTERNAL_ERROR, status, SERVER_ERROR, SERVER_MESSAGE, SERVER_NEXT);
    }


    /** 도구가 까닭과 다음 방법을 정한 실패다. 횟수는 사유마다 센다. */
    public static McpToolResult unavailable(RunRetryBudget budget, McpCaller caller, String reason, String message, String next) {
        return unavailable(budget, caller, Status.UNAVAILABLE, reason, message, next);
    }


    public static McpToolResult unavailable(RunRetryBudget budget, McpCaller caller, Status status, String reason, String message, String next) {
        return result(budget.take(caller.executionId(), status.wire() + "/" + reason), null, status, reason, message, next);
    }


    private static McpToolResult result(boolean retry, ErrorCode code, Status status, String reason, String message, String next) {
        RetryFailure body = new RetryFailure(code, status, retry ? reason : "retry_exhausted", message, retry ? 1 : 0, retry ? 2 : 0);
        return McpToolResult.failed(body, retry ? ToolFailureText.alternative(message, next) : ToolFailureText.askUser(message));
    }
}
