package com.bifos.assistant.mcp.tool.mediaobservation.application.service;

import com.bifos.assistant.mcp.tool.mediaobservation.application.support.MediaObservationCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationItem;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationRecordArguments;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.attachment.application.MediaObservationInputReader;
import com.bifos.assistant.chat.attachment.application.MediaObservationService;
import com.bifos.assistant.chat.attachment.application.dto.ObservationProvenance;
import com.bifos.assistant.chat.attachment.domain.type.ObservationProvenanceKind;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 서명된 현재 대화의 모델 선언을 저장하는 도구다. 실행 출처와 실제 모델의 검증 여부는 구분한다. */
@Component
@RequiredArgsConstructor
public class McpMediaObservationRecordTool implements McpTool<MediaObservationRecordArguments> {
    private final MediaObservationService observations;
    private final MediaObservationInputReader reader;
    private final MediaObservationCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.RECORD_MEDIA_OBSERVATION;
    }


    @Override
    public int order() {
        return 130;
    }


    @Override
    public String lead() {
        return "Record what you observed in an attached photo.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<MediaObservationRecordArguments> arguments() {
        return MediaObservationRecordArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, MediaObservationRecordArguments arguments) {
        return calls.guarded(caller, McpToolName.RECORD_MEDIA_OBSERVATION, () -> {
            var source = new ObservationProvenance(
                ObservationProvenanceKind.MODEL_RESULT,
                caller.executionId(),
                "UNKNOWN",
                null,
                "UNKNOWN",
                null,
                ObservationProvenance.SCHEMA_VERSION,
                ObservationProvenance.PROMPT_VERSION,
                null);
            var input = reader.read(arguments.observation(), source);
            return MediaObservationItem.of(observations.record(
                caller.user(),
                caller.originExecution().conversationId(),
                MediaObservationInputReader.assetId(arguments.assetId()),
                arguments.expectedRevision(),
                arguments.requestId(),
                input,
                source));
        });
    }
}
