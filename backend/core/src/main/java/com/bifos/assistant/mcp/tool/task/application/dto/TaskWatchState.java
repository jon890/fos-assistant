package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * 지켜보기에만 있는 칸이다. 요약의 칸과 같은 층에 나온다.
 *
 * @param watch 늘 참이다
 * @param lastChecked 마지막 확인을 마친 시각. 아직 확인하지 않았으면 칸을 남기고 null 을 준다
 * @param lastState {@code <external-data>} 로 감싼 그때 상태. 없으면 칸을 남기고 null 을 준다
 */
public record TaskWatchState(
    boolean watch, String created, @JsonProperty("last_checked") @Nullable String lastChecked,
    @JsonProperty("last_state") @Nullable String lastState, @JsonProperty("site_blocked") boolean siteBlocked) {

    public TaskWatchState(String created, @Nullable String lastChecked, @Nullable String lastState, boolean siteBlocked) {
        this(true, created, lastChecked, lastState, siteBlocked);
    }
}
