package com.bifos.assistant.usage.responsetime.application.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 묶음 하나의 모델 왕복 집계다(응답 시간 추이 스펙 REQ10, DECISION16, DECISION24).
 *
 * <p>사용자 대화 turn 자신(루트 session)의 왕복만 센다. 보고가 완전한 실행만 왕복 수와 시간에 넣고, 나머지는 왕복 기록 없음 수로 센다. 캐시 읽기 비율은 캐시 값이
 * 온 왕복만 모아 그 캐시 읽기 합을 입력 합으로 나눈다. 값이 오지 않은 왕복은 비율에서 빼고 그 수를 센다. 확인된 0 은 분모에 든다.
 *
 * @param perRunMedian 실행당 왕복 수의 중앙값
 * @param durationMedianMs 묶음 안 모든 왕복의 걸린 시간 중앙값
 * @param cacheReadTokens 캐시 값이 온 왕복의 캐시 읽기 합
 * @param cacheInputTokens 그 왕복들의 입력(캐시 읽기 포함) 합
 * @param missingRuns 왕복 기록이 없거나 불완전한 실행 수
 * @param cacheUnknownCalls 캐시 값이 오지 않은 왕복 수
 */
public record RoundTripSummary(
    Long perRunMedian, Long durationMedianMs, long cacheReadTokens, long cacheInputTokens, int missingRuns, int cacheUnknownCalls) {

    /** 실행 하나의 루트 session 왕복이다. {@code complete} 가 거짓이면 보고를 모르는 실행이다. */
    public record Run(boolean complete, List<Call> calls) {
    }

    /** 왕복 하나의 걸린 시간과 토큰이다. 모르는 값은 null 이다. */
    public record Call(Long durationMs, Long inputTokens, Long cacheReadTokens) {
    }


    public static RoundTripSummary of(List<Run> runs) {
        List<Long> counts = new ArrayList<>();
        List<Long> durations = new ArrayList<>();
        long cacheRead = 0;
        long cacheInput = 0;
        int missing = 0;
        int unknown = 0;
        for (Run run : runs) {
            if (!run.complete()) {
                missing++;
                continue;
            }
            counts.add((long)run.calls().size());
            for (Call call : run.calls()) {
                durations.add(call.durationMs());
                if (call.cacheReadTokens() == null || call.inputTokens() == null) {
                    unknown++;
                } else {
                    cacheRead += call.cacheReadTokens();
                    cacheInput += call.inputTokens();
                }
            }
        }
        return new RoundTripSummary(Percentiles.of(counts).median(), Percentiles.of(durations).median(), cacheRead, cacheInput, missing,
            unknown);
    }


    /** 캐시 읽기 비율이다. 캐시 값이 온 왕복의 입력 합이 0 이면 비율을 낼 수 없어 null 이다. */
    public Double cacheReadRatio() {
        return cacheInputTokens == 0 ? null : (double)cacheReadTokens / cacheInputTokens;
    }


    /** 20번째 실행에 적는 글이다. 칸 순서는 바뀌지 않는다. */
    public String json() {
        return "{\"perRunMedian\":" + perRunMedian + ",\"durationMedianMs\":" + durationMedianMs + ",\"cacheReadTokens\":" + cacheReadTokens
            + ",\"cacheInputTokens\":" + cacheInputTokens + ",\"missingRuns\":" + missingRuns + ",\"cacheUnknownCalls\":" + cacheUnknownCalls
            + "}";
    }
}
