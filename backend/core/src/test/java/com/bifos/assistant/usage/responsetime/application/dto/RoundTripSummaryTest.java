package com.bifos.assistant.usage.responsetime.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.usage.responsetime.application.dto.RoundTripSummary.Call;
import com.bifos.assistant.usage.responsetime.application.dto.RoundTripSummary.Run;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 묶음의 모델 왕복 지표와 누락 수 계산을 고정한다(응답 시간 추이 스펙 REQ10, DECISION24). */
class RoundTripSummaryTest {

    @Test
    @DisplayName("보고가 완전한 실행만 왕복 수와 시간에 들고 나머지는 왕복 기록 없음 수로 센다")
    void incompleteRunsAreMissing() {
        RoundTripSummary summary = RoundTripSummary.of(List.of(
            new Run(true, List.of(call(1000), call(3000), call(2000), call(4000))),
            new Run(true, List.of(call(5000))),
            new Run(false, List.of(call(99_000)))));

        assertThat(summary.missingRuns()).isEqualTo(1);
        assertThat(summary.perRunMedian()).isEqualTo(3L);
        assertThat(summary.durationMedianMs()).isEqualTo(3000L);
    }


    @Test
    @DisplayName("캐시 값이 온 왕복만 비율에 넣고, 확인된 0 은 분모에 들며, 값이 없는 왕복은 수로 센다")
    void cacheRatioUsesReportedCallsOnly() {
        RoundTripSummary summary = RoundTripSummary.of(List.of(new Run(true, List.of(
            new Call(100L, 1000L, 600L), new Call(100L, 1000L, 0L), new Call(100L, 5000L, null)))));

        assertThat(summary.cacheReadRatio()).isEqualTo(0.3);
        assertThat(summary.cacheUnknownCalls()).isEqualTo(1);
    }


    @Test
    @DisplayName("캐시 값이 한 번도 오지 않았으면 비율은 0 이 아니라 비어 있다")
    void noCacheValuesLeavesRatioEmpty() {
        RoundTripSummary summary = RoundTripSummary.of(List.of(new Run(true, List.of(new Call(100L, 1000L, null)))));

        assertThat(summary.cacheReadRatio()).isNull();
        assertThat(summary.cacheUnknownCalls()).isEqualTo(1);
    }


    @Test
    @DisplayName("왕복 기록이 없는 실행만 있으면 왕복 칸이 비고 그 수만 남는다")
    void onlyMissingRuns() {
        RoundTripSummary summary = RoundTripSummary.of(List.of(new Run(false, List.of()), new Run(false, List.of())));

        assertThat(summary.perRunMedian()).isNull();
        assertThat(summary.durationMedianMs()).isNull();
        assertThat(summary.missingRuns()).isEqualTo(2);
        assertThat(summary.json()).isEqualTo(
            "{\"perRunMedian\":null,\"durationMedianMs\":null,\"cacheReadTokens\":0,\"cacheInputTokens\":0,\"missingRuns\":2,\"cacheUnknownCalls\":0}");
    }


    private static Call call(long durationMs) {
        return new Call(durationMs, 100L, 0L);
    }
}
