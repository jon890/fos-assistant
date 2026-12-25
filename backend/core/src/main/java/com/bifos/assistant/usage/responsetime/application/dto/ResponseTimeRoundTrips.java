package com.bifos.assistant.usage.responsetime.application.dto;

import com.bifos.assistant.usage.responsetime.domain.RoundTripSummary;

/** 묶음의 모델 왕복과 도구 시간 집계를 관리자 화면에 내는 값이다. 칸의 뜻은 {@link RoundTripSummary} 가 갖는다. */
public record ResponseTimeRoundTrips(
    Long perRunMedian, Long durationMedianMs, Double cacheReadRatio, int missingRuns, int cacheUnknownCalls,
    Long toolTimeMedianMs, Integer toolTimeUnknownCalls, Integer describeRoundTrips) {

    public static ResponseTimeRoundTrips from(RoundTripSummary summary) {
        return new ResponseTimeRoundTrips(summary.perRunMedian(), summary.durationMedianMs(), summary.cacheReadRatio(), summary.missingRuns(),
            summary.cacheUnknownCalls(), summary.toolTimeMedianMs(), summary.toolTimeUnknownCalls(), summary.describeRoundTrips());
    }
}
