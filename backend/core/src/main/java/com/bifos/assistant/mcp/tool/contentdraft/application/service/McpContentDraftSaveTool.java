package com.bifos.assistant.mcp.tool.contentdraft.application.service;

import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftSaveArguments;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftSaveRequests;
import com.bifos.assistant.mcp.domain.McpToolRule;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 원고 snapshot 의 임시저장을 승인 카드 없이 시작하는 도구다. */
@Component
@RequiredArgsConstructor
public class McpContentDraftSaveTool implements McpTool<ContentDraftSaveArguments> {
    private final ContentDraftSaveRequests saves;
    private final ContentDraftCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONTENT_DRAFT_SAVE;
    }


    @Override
    public int order() {
        return 180;
    }


    @Override
    public String lead() {
        return "Start saving a draft preview to the connected service as a draft.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY);
    }


    @Override
    public Class<ContentDraftSaveArguments> arguments() {
        return ContentDraftSaveArguments.class;
    }


    /** 같은 snapshot 의 재호출은 앞의 job 을 돌려주며 시작한 저장을 다시 시작하지 않는다. */
    @Override
    public McpToolResult call(McpCaller caller, ContentDraftSaveArguments arguments) {
        return calls.guarded(caller, McpToolName.CONTENT_DRAFT_SAVE, () -> saves.save(caller.user(), caller.originExecution().id(), arguments.snapshotId()));
    }
}
