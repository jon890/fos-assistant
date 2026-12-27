package com.bifos.assistant.mcp.tool.contentdraft.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftPreviewArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftSaveArguments;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftBindingAccess;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftSaveRequests;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftSnapshots;
import com.bifos.assistant.mcp.domain.McpToolRule;
import lombok.RequiredArgsConstructor;

/** 기존 원고의 불변 preview 를 만들고 그 snapshot 의 임시저장을 승인 카드 없이 시작한다. */
@McpToolBean
@RequiredArgsConstructor
public class McpContentDraftSnapshots {
    private final ContentDraftSnapshots snapshots;
    private final ContentDraftSaveRequests saves;
    private final ContentDraftBindingAccess bindings;
    private final McpContentDraftTools drafts;


    /** 지정한 바인딩 번호도 같은 에이전트와 요청자 범위인지 preview 가 검사한다. */
    @McpToolMethod(name = McpToolName.CONTENT_DRAFT_PREVIEW, order = 170, lead = "Compile a draft revision into a fixed preview for saving to a connected service.")
    public McpToolResult preview(McpCaller caller, ContentDraftPreviewArguments arguments) {
        return drafts.guarded(caller, () -> {
            var origin = caller.originExecution();
            Long binding = arguments.bindingId() == null ? bindings.soleSnapshotBinding(caller.user(), origin.agentId()) : arguments.bindingId();
            return snapshots.preview(caller.user(), origin.conversationId(), arguments.draftId(), arguments.revision(), binding, origin.id());
        });
    }


    /** 같은 snapshot 의 재호출은 앞의 job 을 돌려주며 시작한 저장을 다시 시작하지 않는다. */
    @McpToolMethod(name = McpToolName.CONTENT_DRAFT_SAVE, order = 180, lead = "Start saving a draft preview to the connected service as a draft.",
        rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
    public McpToolResult save(McpCaller caller, ContentDraftSaveArguments arguments) {
        return drafts.guarded(caller, McpToolName.CONTENT_DRAFT_SAVE, () -> saves.save(caller.user(), caller.originExecution().id(), arguments.snapshotId()));
    }
}
