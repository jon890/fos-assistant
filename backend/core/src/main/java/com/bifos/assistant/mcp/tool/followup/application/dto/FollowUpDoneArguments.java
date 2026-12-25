package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/** @param followUp 할 일 목록의 id, 작업 보드 구역의 key({@code follow-up:<id>}), 제목 */
public record FollowUpDoneArguments(@ToolField(name = "follow_up", minLength = 1) String followUp) {

    /** 제목일 수 있어 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "FollowUpDoneArguments[]";
    }
}
