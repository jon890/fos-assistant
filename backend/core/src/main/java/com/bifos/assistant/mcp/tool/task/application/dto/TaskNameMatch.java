package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/** 이름이 같은 작업이 여럿일 때 사용자에게 되물을 후보다. 다음 시각이 없으면 칸을 남기고 null 을 준다. */
public record TaskNameMatch(String id, String title, @JsonProperty("next_run") @Nullable String nextRun) {
}
