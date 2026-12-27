package com.bifos.assistant.mcp.tool.contentdraft.application.service;

import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftWriteArguments;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftInputReader;
import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftService;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftCreationContext;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 현재 origin 권한으로 이 대화의 원고를 쓰고 고치는 도구다. */
@Component
@RequiredArgsConstructor
public class McpContentDraftWriteTool implements McpTool<ContentDraftWriteArguments> {
    private final ContentDraftService drafts;
    private final ContentDraftInputReader reader;
    private final ContentDraftCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONTENT_DRAFT_WRITE;
    }


    @Override
    public int order() {
        return 140;
    }


    @Override
    public String lead() {
        return "Write or revise the content draft of this conversation.";
    }


    @Override
    public Class<ContentDraftWriteArguments> arguments() {
        return ContentDraftWriteArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, ContentDraftWriteArguments arguments) {
        UUID draftId = arguments.draftId();
        return calls.guarded(caller, draftId == null ? McpToolName.CONTENT_DRAFT_WRITE : null, () -> {
            var input = reader.read(arguments.draft());
            var origin = caller.originExecution();
            if (draftId != null) {
                return drafts.revise(caller.user(), origin.conversationId(), draftId, arguments.expectedRevision(), input);
            }
            var ctx = caller.context();
            var scope = new ContentDraftCreationContext(caller.user().id(), origin.conversationId(), origin.profileName(),
                origin.id(), origin.rootExecutionId() == null ? origin.id() : origin.rootExecutionId(),
                ctx.rootSessionId(), ctx.sessionId(), ctx.toolCallId());
            return drafts.createIdempotent(caller.user(), scope, arguments.requestId(), input);
        });
    }
}
