package com.bifos.assistant.mcp.tool.task.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/** 예약 작업 하나를 짚는 인자다. */
public record TaskRefArguments(@ToolField(TASK) String task) {
    static final String TASK = "task_list 의 id 나 작업 이름. 이름이 같은 작업이 여럿이면 status ambiguous 와 후보만 돌려주고 바꾸지 않으므로 사용자에게 어느 것인지 되묻는다.";


    /** 작업 이름일 수 있어 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskRefArguments[]";
    }
}
