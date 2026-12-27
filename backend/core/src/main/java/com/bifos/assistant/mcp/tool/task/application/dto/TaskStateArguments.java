package com.bifos.assistant.mcp.tool.task.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/** 멈추거나 다시 켤 작업과 바꿀 상태다. */
public record TaskStateArguments(@ToolField(TaskRefArguments.TASK) String task, TaskSwitch state) {

    /** 작업 이름일 수 있어 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskStateArguments[state=" + state + "]";
    }
}
