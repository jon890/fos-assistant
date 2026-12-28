package com.bifos.assistant.mcp.tool.task.application.service;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskCreateArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 예약 작업을 승인 카드 없이 바로 만드는 도구다(스펙 service-concepts REQ8). */
@Component
@RequiredArgsConstructor
public class McpTaskCreateTool implements McpTool<TaskCreateArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;
    private final FollowUpRights rights;
    private final ServiceTimeProperties serviceTime;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_CREATE;
    }


    @Override
    public int order() {
        return 312;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.OPENS_NEW_RUN);
    }


    @Override
    public Class<TaskCreateArguments> arguments() {
        return TaskCreateArguments.class;
    }


    /** 시각의 기준은 서비스 시간대라 설정에서 채우고, 시작 글의 상한은 인자를 보는 상수에서 채운다. */
    @Override
    public ToolVariant variant() {
        return ToolVariant.builder().shared(List.of(new ToolVariant.Shared("write-rules", InstructionCatalog.TASK_WRITE_RULES)))
            .fills(List.of(new ToolVariant.Fill("service-time", serviceTime.name()),
                new ToolVariant.Fill("start-text-max", String.valueOf(TaskToolInput.START_TEXT_MAX))))
            .build();
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskCreateArguments arguments) {
        return guard.withStartText(caller, arguments.startText(),
            () -> requests.create(caller.user(), caller.originExecution().id(), arguments.input(), rights.instructedByPerson(caller)));
    }
}
