package com.bifos.assistant.mcp.tool.mediaobservation.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** @param observation 관찰 본문. {@code MediaObservationInputReader} 가 검사한다 */
public record MediaObservationRecordArguments(
    @ToolField(pattern = "^[1-9][0-9]*$") String assetId, @ToolField(min = 0) long expectedRevision, UUID requestId,
    @ToolField(schema = "media_observation") JsonNode observation) {

    /** 본문을 빼고 낸다. 사진 속 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MediaObservationRecordArguments[body omitted]";
    }
}
