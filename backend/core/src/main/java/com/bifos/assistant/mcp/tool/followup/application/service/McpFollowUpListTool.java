package com.bifos.assistant.mcp.tool.followup.application.service;

import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.tool.followup.application.support.FollowUpReplies;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.RunRetryBudget;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 에이전트가 요청자의 할 일을 읽는 도구다(스펙 service-concepts REQ12). 제목은 로그에 남기지 않고, 결과에서는 바깥 글 표지로 감싼다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpFollowUpListTool implements McpTool<NoArguments> {
    private final RunRetryBudget retries = new RunRetryBudget();
    private final FollowUpAgentRequests requests;
    private final FollowUpReplies replies;


    @Override
    public McpToolName name() {
        return McpToolName.FOLLOW_UP_LIST;
    }


    @Override
    public int order() {
        return 360;
    }


    @Override
    public String lead() {
        return "List the follow-ups currently tracked for the user.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<NoArguments> arguments() {
        return NoArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, NoArguments arguments) {
        try {
            return McpToolResult.external(requests.openOf(caller.user()).stream().map(replies::item).toList());
        } catch (RuntimeException ex) {
            warn(caller, ex);
            return RetryFailure.temporary(ex) ? RetryFailure.server(retries, caller, McpToolName.FOLLOW_UP_LIST) : replies.unavailable();
        }
    }


    private static void warn(McpCaller caller, RuntimeException ex) {
        log.warn("follow-up tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
    }
}
