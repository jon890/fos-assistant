package com.bifos.assistant.mcp.tool.mediaobservation.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/** @param afterAssetId 앞 쪽의 마지막 첨부 번호. 없으면 처음부터 읽는다 */
public record MediaObservationListArguments(
    @ToolField(pattern = "^[1-9][0-9]*$", nulls = ToolField.Nulls.SHOWN) @Nullable String afterAssetId,
    @ToolField(min = 1, max = LIMIT, nulls = ToolField.Nulls.SHOWN) @Nullable Integer limit) {
    static final int LIMIT = 30;


    public int limitOrDefault() {
        return limit == null ? LIMIT : limit;
    }
}
