package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolBody;
import tools.jackson.databind.JsonNode;

/**
 * {@code agent_delegate_steps} 의 인자다. {@code preview} 가 참이면 계획이고, 없거나 거짓이면 바로 맡기기다. 둘은 받는 칸이 다르고 선택 칸의 {@code null} 도 칸마다 뜻이 달라
 * 인자 전체를 받는다.
 */
@ToolBody("agent_delegate_steps")
public record AgentDelegateStepsArguments(JsonNode body) {
    /** 계획 카드를 켰을 때 알리는 스키마 파일이다. */
    public static final String SCHEMA_WITH_PLAN = "agent_delegate_steps_plan";


    /** 거짓인 {@code preview} 만 바로 맡기기다. {@code null} 이나 글은 계획의 틀린 인자다. */
    public boolean plan() {
        JsonNode preview = body.get("preview");
        return preview != null && !(preview.isBoolean() && !preview.booleanValue());
    }
}
