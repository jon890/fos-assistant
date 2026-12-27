package com.bifos.assistant.mcp.tool.mediaobservation.application.service;

import com.bifos.assistant.mcp.tool.mediaobservation.application.support.MediaObservationCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationListArguments;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationsFound;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.attachment.application.MediaObservationInputReader;
import com.bifos.assistant.chat.attachment.application.MediaObservationPages;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 이 대화에서 남긴 사진 관찰을 읽는 도구다. */
@Component
@RequiredArgsConstructor
public class McpMediaObservationListTool implements McpTool<MediaObservationListArguments> {
    private final MediaObservationPages pages;
    private final MediaObservationCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.LIST_MEDIA_OBSERVATIONS;
    }


    @Override
    public int order() {
        return 120;
    }


    @Override
    public String lead() {
        return "List the photo observations recorded in this conversation.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<MediaObservationListArguments> arguments() {
        return MediaObservationListArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, MediaObservationListArguments arguments) {
        return calls.guarded(caller, McpToolName.LIST_MEDIA_OBSERVATIONS, () -> {
            if (arguments.afterAssetId() != null) {
                MediaObservationInputReader.assetId(arguments.afterAssetId());
            }
            return MediaObservationsFound.of(pages.list(
                caller.user(), caller.originExecution().conversationId(), arguments.afterAssetId(), arguments.limitOrDefault()));
        });
    }
}
