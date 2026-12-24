package com.bifos.assistant.usage.responsetime.application.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 묶음 하나의 모델 왕복과 도구 시간 집계다(응답 시간 추이 스펙 REQ10, DECISION16, DECISION24).
 *
 * <p>사용자 대화 turn 자신(루트 session)의 왕복만 센다. 보고가 완전한 실행만 왕복 수와 시간에 넣고, 나머지는 왕복 기록 없음 수로 센다. 캐시 읽기 비율은 캐시 값이
 * 온 왕복만 모아 그 캐시 읽기 합을 입력 합으로 나눈다. 값이 오지 않은 왕복은 비율에서 빼고 그 수를 센다. 확인된 0 은 분모에 든다.
 *
 * <p>도구 시간은 왕복 보고와 상관없이 묶음의 모든 실행에서 센다. 도구 시간과 도구 설명 읽기를 더하기 전에 적은 집계는 뒤 세 칸이 null 이다.
 *
 * @param perRunMedian 실행당 왕복 수의 중앙값
 * @param durationMedianMs 묶음 안 모든 왕복의 걸린 시간 중앙값
 * @param cacheReadTokens 캐시 값이 온 왕복의 캐시 읽기 합
 * @param cacheInputTokens 그 왕복들의 입력(캐시 읽기 포함) 합
 * @param missingRuns 왕복 기록이 없거나 불완전한 실행 수
 * @param cacheUnknownCalls 캐시 값이 오지 않은 왕복 수
 * @param toolTimeMedianMs 실행마다 도구 시간을 더한 값의 중앙값. 도구를 부르지 않은 실행은 0 으로 든다
 * @param toolTimeUnknownCalls 걸린 시간을 몰라 합에서 뺀 도구 호출 수
 * @param describeRoundTrips 도구 설명 읽기를 부른 왕복 수. 그 수를 알린 왕복이 하나도 없으면 null 이다
 */
public record RoundTripSummary(
    Long perRunMedian, Long durationMedianMs, long cacheReadTokens, long cacheInputTokens, int missingRuns, int cacheUnknownCalls,
    Long toolTimeMedianMs, Integer toolTimeUnknownCalls, Integer describeRoundTrips) {

    /** 실행 하나의 루트 session 왕복과 도구 시간이다. {@code complete} 가 거짓이면 왕복 보고를 모르는 실행이다. */
    public record Run(boolean complete, List<Call> calls, long toolTimeMs, int toolTimeUnknownCalls) {
    }

    /** 왕복 하나의 걸린 시간, 토큰과 도구 설명 읽기 수다. 모르는 값은 null 이다. */
    public record Call(Long durationMs, Long inputTokens, Long cacheReadTokens, Integer describeCalls) {
    }


    public static RoundTripSummary of(List<Run> runs) {
        List<Long> counts = new ArrayList<>();
        List<Long> durations = new ArrayList<>();
        long cacheRead = 0;
        long cacheInput = 0;
        int missing = 0;
        int unknown = 0;
        List<Long> toolTimes = new ArrayList<>();
        int toolUnknown = 0;
        Integer describes = null;
        for (Run run : runs) {
            toolTimes.add(run.toolTimeMs());
            toolUnknown += run.toolTimeUnknownCalls();
            if (!run.complete()) {
                missing++;
                continue;
            }
            counts.add((long)run.calls().size());
            for (Call call : run.calls()) {
                durations.add(call.durationMs());
                if (call.describeCalls() != null) {
                    describes = (describes == null ? 0 : describes) + (call.describeCalls() > 0 ? 1 : 0);
                }
                if (call.cacheReadTokens() == null || call.inputTokens() == null) {
                    unknown++;
                } else {
                    cacheRead += call.cacheReadTokens();
                    cacheInput += call.inputTokens();
                }
            }
        }
        return new RoundTripSummary(Percentiles.of(counts).median(), Percentiles.of(durations).median(), cacheRead, cacheInput, missing,
            unknown, Percentiles.of(toolTimes).median(), toolUnknown, describes);
    }


    /** 캐시 읽기 비율이다. 캐시 값이 온 왕복의 입력 합이 0 이면 비율을 낼 수 없어 null 이다. */
    public Double cacheReadRatio() {
        return cacheInputTokens == 0 ? null : (double)cacheReadTokens / cacheInputTokens;
    }


    /** 20번째 실행에 적는 글이다. 칸 순서는 바뀌지 않는다. */
    public String json() {
        return "{\"perRunMedian\":" + perRunMedian + ",\"durationMedianMs\":" + durationMedianMs + ",\"cacheReadTokens\":" + cacheReadTokens
            + ",\"cacheInputTokens\":" + cacheInputTokens + ",\"missingRuns\":" + missingRuns + ",\"cacheUnknownCalls\":" + cacheUnknownCalls
            + ",\"toolTimeMedianMs\":" + toolTimeMedianMs + ",\"toolTimeUnknownCalls\":" + toolTimeUnknownCalls
            + ",\"describeRoundTrips\":" + describeRoundTrips + "}";
    }
}
