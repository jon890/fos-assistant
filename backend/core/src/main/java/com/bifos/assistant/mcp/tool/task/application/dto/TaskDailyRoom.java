package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * 하루 한도로 거절할 때 사용자가 무엇을 멈출지 고를 재료다.
 *
 * @param watches 켜져 있는 지켜보기
 */
public record TaskDailyRoom(
    @JsonProperty("daily_limit") int dailyLimit, @JsonProperty("daily_used") int dailyUsed, @JsonProperty("daily_remaining") int dailyRemaining,
    List<TaskToolItem> watches) {
}
