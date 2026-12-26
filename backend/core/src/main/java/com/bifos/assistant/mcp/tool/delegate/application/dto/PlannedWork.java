package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.purchase.application.dto.PurchaseReachText;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 계획 카드를 만들거나 고친 결과다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlannedWork(
    @JsonProperty("work_id") Long workId, Status status, List<Subtask> subtasks, String note, @JsonProperty("purchase_reach") @Nullable PurchaseReachText purchaseReach) {

    public enum Status {
        /** 실행 대기열에 넣었다 */
        WAITING,
        /** 답을 기다리거나 계획만 보였다 */
        PLANNED
    }

    public record Subtask(@JsonProperty("subtask_id") Long subtaskId) {
    }
}
