package com.bifos.assistant.mcp.tool.contentdraft.application.service;

import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftImageArguments;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftImages;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 그 대화에서 만든 그림을 원고에 넣을 수 있게 사진 첨부 사본으로 꺼내는 도구다(ADR-20261120 / generated-image-draft). */
@Component
@RequiredArgsConstructor
public class McpContentDraftImageTool implements McpTool<ContentDraftImageArguments> {
    private final ContentDraftImages images;
    private final ContentDraftCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONTENT_DRAFT_IMAGE;
    }


    @Override
    public int order() {
        return 160;
    }


    @Override
    public String lead() {
        return "Turn an image made in this conversation into a draft photo.";
    }


    @Override
    public Class<ContentDraftImageArguments> arguments() {
        return ContentDraftImageArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, ContentDraftImageArguments arguments) {
        return calls.guarded(caller, () -> images.attach(caller.user(), caller.originExecution().conversationId(), arguments.title()));
    }
}
