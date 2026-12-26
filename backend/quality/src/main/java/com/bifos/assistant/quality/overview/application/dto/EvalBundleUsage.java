package com.bifos.assistant.quality.overview.application.dto;

/**
 * 묶음 하나의 합계다.
 *
 * @param costMicros 비용을 아는 문항의 합. 아는 문항이 없거나 화폐가 섞이면 null
 * @param costUnknown 비용을 모르는 문항 수. 화폐가 섞이면 센 문항 모두
 */
public record EvalBundleUsage(
    String bundle,
    String bundleTitle,
    int ran,
    int passed,
    long elapsedMs,
    Long costMicros,
    String currency,
    int costUnknown) {
}
