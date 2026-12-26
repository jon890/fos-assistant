package com.bifos.assistant.mcp.tool.followup.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 요청자가 챙기는 할 일을 읽는 도구다. */
@Component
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
    public McpToolResult call(McpCaller caller, NoArguments none) {
        try {
            return McpToolResult.external(requests.openOf(caller.user()).stream().map(replies::item).toList());
        } catch (RuntimeException ex) {
            FollowUpReplies.warn(caller, ex);
            return RetryFailure.temporary(ex) ? RetryFailure.server(retries, caller, McpToolName.FOLLOW_UP_LIST) : replies.unavailable();
        }
    }
}
