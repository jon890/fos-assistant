package com.bifos.assistant.mcp.tool.task.application.service;

import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskStateArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskSwitch;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 예약 작업을 멈추거나 다시 켜는 도구다(스펙 service-concepts REQ10). */
@Component
@RequiredArgsConstructor
public class McpTaskStateTool implements McpTool<TaskStateArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;
    private final McpCallerResolver callers;
    private final TypedMessages typed;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_SET_STATE;
    }


    @Override
    public int order() {
        return 314;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.OPENS_NEW_RUN);
    }


    @Override
    public Class<TaskStateArguments> arguments() {
        return TaskStateArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskStateArguments arguments) {
        boolean paused = arguments.state() == TaskSwitch.PAUSED;
        return guard.repeatable(caller, McpToolName.TASK_SET_STATE,
            () -> requests.setPaused(caller.user(), arguments.task(), paused, !paused && withoutPerson(caller)));
    }


    /**
     * 켜 달라고 한 사용자가 없는 실행인가. 예약 실행이 맡긴 일이 질문을 올려 따로 돌면 무인 표시가 없어 출처까지 본다. 예약에서 이어진 답이라도 도는 중에 사용자가 직접 쓴 글이
     * 들어갔으면 사람이 보고 부탁한 대화다.
     */
    private boolean withoutPerson(McpCaller caller) {
        return (caller.fromUnattendedWork() || callers.unattended(caller)) && !typedInto(caller);
    }


    /** 이 답에 사용자가 직접 쓴 글이 들어갔는가. Hermes 내장 위임의 자식은 부모 실행으로 풀리지만 그 글을 받지 않으므로 session 을 견주어 뺀다. */
    private boolean typedInto(McpCaller caller) {
        return caller.context().sessionId().equals(caller.context().rootSessionId())
            && !typed.ofTurn(caller.user().id(), List.of(), List.of(caller.executionId())).isEmpty();
    }
}
