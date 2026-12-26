package com.bifos.assistant.quality.overview.application.dto;

/**
 * 한 기간의 합계다. 시간, 토큰, 비용은 문항 대화의 실행만 더하고 채점 모델이 쓴 것은 빠진다.
 *
 * @param runs 돈 문항이 하나라도 있는 평가 수
 * @param items 돈 문항 수. 건너뛴 문항은 빼고 평가 환경 때문에 재지 못한 문항은 넣는다
 * @param costMicros 비용을 아는 문항의 합. 아는 문항이 없거나 화폐가 섞이면 null
 * @param costUnknown 비용을 모르는 문항 수. 화폐가 섞이면 센 문항 모두
 */
public record EvalTotals(
    int runs,
    int items,
    int passed,
    EvalCauseCounts causes,
    int skipped,
    long elapsedMs,
    long inputTokens,
    long outputTokens,
    Long costMicros,
    String currency,
    int costUnknown) {
}
