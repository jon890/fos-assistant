package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.purchase.application.dto.PurchaseReachText;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 일 하나와 그 하위 작업의 상태다.
 *
 * @param purchaseReach 결제가 확인되지 않아 이번에 알릴 사이트
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkState(
    @JsonProperty("work_id") Long workId, List<WorkSubtask> subtasks, @JsonProperty("purchase_reach") @Nullable PurchaseReachText purchaseReach, @Nullable String note) {
}
