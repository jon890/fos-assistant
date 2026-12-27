package com.bifos.assistant.mcp.tool.contentdraft.application.service;

import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftReadArguments;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftService;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 현재 origin 권한으로 이 대화의 원고를 읽는 도구다. */
@Component
@RequiredArgsConstructor
public class McpContentDraftReadTool implements McpTool<ContentDraftReadArguments> {
    private final ContentDraftService drafts;
    private final ContentDraftCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONTENT_DRAFT_READ;
    }


    @Override
    public int order() {
        return 150;
    }


    @Override
    public String lead() {
        return "Read the content draft of this conversation, optionally at a revision.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<ContentDraftReadArguments> arguments() {
        return ContentDraftReadArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, ContentDraftReadArguments arguments) {
        return calls.guarded(caller, McpToolName.CONTENT_DRAFT_READ, () -> drafts.read(
            caller.user(), caller.originExecution().conversationId(), arguments.draftId(), arguments.revision()));
    }
}
