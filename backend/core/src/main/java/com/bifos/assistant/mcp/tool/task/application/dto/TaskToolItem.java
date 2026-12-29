package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * 예약 작업 하나의 요약이다.
 *
 * @param nextRun 서비스 시간대로 적은 다음 시각. 다음이 없으면 칸을 남기고 null 을 준다
 * @param endDate 되풀이를 끝내는 날. 끝이 없으면 칸이 없다
 * @param ended 종료일까지 다 돌아 더 실행하지 않으면 참. 아니면 칸이 없다
 * @param dailyRuns 되풀이하는 작업이 가장 많이 도는 하루의 횟수. 한 번 도는 작업에는 칸이 없다
 * @param watch 지켜보기의 칸. 보통 작업에는 없다
 * @param startText 시작 글. 저장하지 않았으면 칸이 없다
 * @param writeTarget 묻지 않고 써도 되는 곳. 정하지 않았으면 칸이 없다
 * @param request 지켜보기에 저장한 부탁. 목록과 읽기에서만 준다
 */
@Builder(toBuilder = true)
public record TaskToolItem(
    String id, String title, String state, String schedule, @JsonProperty("next_run") @Nullable String nextRun,
    @JsonProperty("end_date") @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String endDate,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean ended,
    @JsonProperty("notify") String notifyPolicy,
    @JsonProperty("daily_runs") @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer dailyRuns,
    @JsonUnwrapped @Nullable TaskWatchState watch, String link,
    @JsonProperty("start_text") @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String startText,
    @JsonProperty("write_target") @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable TaskWriteTarget writeTarget,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<TaskRequestText> request) {
}
