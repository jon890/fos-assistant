package com.bifos.assistant.mcp.tool.contentdraft.application.service;

import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftPreviewArguments;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftBindingAccess;
import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftSnapshots;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 기존 원고의 불변 preview 를 만드는 도구다. */
@Component
@RequiredArgsConstructor
public class McpContentDraftPreviewTool implements McpTool<ContentDraftPreviewArguments> {
    private final ContentDraftSnapshots snapshots;
    private final ContentDraftBindingAccess bindings;
    private final ContentDraftCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONTENT_DRAFT_PREVIEW;
    }


    @Override
    public int order() {
        return 170;
    }


    @Override
    public String lead() {
        return "Compile a draft revision into a fixed preview for saving to a connected service.";
    }


    @Override
    public Class<ContentDraftPreviewArguments> arguments() {
        return ContentDraftPreviewArguments.class;
    }


    /** 지정한 바인딩 번호도 같은 에이전트와 요청자 범위인지 preview 가 검사한다. */
    @Override
    public McpToolResult call(McpCaller caller, ContentDraftPreviewArguments arguments) {
        return calls.guarded(caller, () -> {
            var origin = caller.originExecution();
            Long binding = arguments.bindingId() == null ? bindings.soleSnapshotBinding(caller.user(), origin.agentId()) : arguments.bindingId();
            return snapshots.preview(caller.user(), origin.conversationId(), arguments.draftId(), arguments.revision(), binding, origin.id());
        });
    }
}
