package com.bifos.assistant.mcp.tool.delegate.application.support;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.shared.util.ToolFailureText;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 일이나 하위 작업 번호로 찾지 못했거나 찾을 수 없는 실행일 때의 답이다. 상태 읽기와 멈추기가 함께 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WorkLookupFailure {
    private static final String NOT_FOUND = "일이나 하위 작업을 찾을 수 없습니다.";
    private static final String NOT_ALLOWED = "work_id 와 subtask_id 는 대화 답에서 맡긴 일에만 쓴다.";


    public static McpToolResult notAllowed() {
        return McpToolResult.failed(new DelegateFailure("NOT_ALLOWED", NOT_ALLOWED), ToolFailureText.alternative(NOT_ALLOWED, "execution_id 로 묻거나 멈춘다"));
    }


    public static McpToolResult notFound() {
        return McpToolResult.failed(new DelegateFailure("NOT_FOUND", NOT_FOUND),
            ToolFailureText.alternative(NOT_FOUND, "agent_status 를 인자 없이 불러 번호를 다시 읽는다"));
    }
}
