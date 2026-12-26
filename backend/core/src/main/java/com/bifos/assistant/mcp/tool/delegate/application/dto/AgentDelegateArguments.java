package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * {@code agent_delegate} 의 인자다. profile 과 사용자는 서명한 호출에서 정한다.
 *
 * @param agentCode 다듬지 않는다. 없는 에이전트의 거절은 맡기기가 한다
 * @param task 앞뒤 공백을 떼지 않고 맡은 에이전트에게 그대로 준다
 * @param waitForResult 결과를 기다릴까. 스키마에 기본값을 알리면서 {@code null} 도 받으려고 값 그대로 받는다
 * @param title 길이는 저장할 때 자른다
 * @param modelTier 맡길 모델 단계의 이름. 없는 이름과 빈 단계는 맡기기가 고를 수 있는 단계를 담아 거절한다
 */
public record AgentDelegateArguments(
    @ToolField(name = "agent_code", asGiven = true) String agentCode,
    @ToolField(minLength = 1, maxLength = TASK_MAX_CHARS, asGiven = true) String task,
    @ToolField(name = "with_user_message") @Nullable Boolean withUserMessage,
    @ToolField(name = "wait", schema = "agent_delegate_wait") @Nullable JsonNode waitForResult,
    @ToolField(maxLength = ExecutionProgress.TITLE_LIMIT, asGiven = true) @Nullable String title,
    @ToolField(value = MODEL_TIER, name = "model_tier", values = {
        "INSTANT", "MEDIUM", "HIGH", "EXTRA_HIGH", "PRO"}, asGiven = true) @Nullable String modelTier){


    /** {@code task} 길이 상한. 대화 메시지 상한과 같다. */
    public static final int TASK_MAX_CHARS = 8000;
    private static final String MODEL_TIER = "이 일을 돌릴 모델 단계다. 비우면 나와 같은 단계다.";

    public AgentDelegateArguments {
        if (task.isBlank() || task.length() > TASK_MAX_CHARS || waitForResult != null && !waitForResult.isBoolean()) {
            throw new McpArgumentsRejected();
        }
    }


    public boolean handsUserMessage() {
        return Boolean.TRUE.equals(withUserMessage);
    }


    public boolean waitsForResult() {
        return waitForResult == null || waitForResult.booleanValue();
    }
}
