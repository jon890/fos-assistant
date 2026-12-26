package com.bifos.assistant.quality.overview.application.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 마지막 결과까지 두 번 이상 이어서 통과하지 못한 문항이다. 수와 합은 고른 기간의 것이다.
 *
 * @param bundleTitle 묶음 파일에 없는 옛 묶음이면 식별자
 * @param streak 이어진 횟수. 건너뛴 결과와 도는 문항은 세지도 끊지도 않는다
 * @param lastStoppedTurn 마지막 결과가 멈춘 차례의 번호. 차례를 적기 전의 기록이거나 차례를 시작하지 못했으면 null
 * @param lastPassedAt 고른 기간 안에 통과한 적이 없으면 null
 * @param costMicros 비용을 아는 문항의 합. 아는 문항이 없거나 화폐가 섞이면 null
 * @param costUnknown 비용을 모르는 문항 수. 화폐가 섞이면 센 문항 모두
 */
public record StuckQuestion(
    String bundle,
    String bundleTitle,
    String question,
    int ran,
    int notPassed,
    int streak,
    EvalCauseCounts streakCauses,
    String lastReasonCode,
    String lastRule,
    Integer lastStoppedTurn,
    Instant lastStartedAt,
    Instant lastPassedAt,
    long elapsedMs,
    Long costMicros,
    String currency,
    int costUnknown,
    UUID lastRunPublicId) {
}
