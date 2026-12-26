package com.bifos.assistant.quality.overview.application.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 도는 중인 평가의 지금 자리다. 문항과 문항 사이면 문항의 칸이 null 이다.
 *
 * @param finishedItems 끝낸 문항 수. 건너뛴 문항도 넣는다
 * @param turn 지금 차례의 번호. 1 부터다. 첫 차례를 시작하기 전이면 null
 */
public record RunningEval(
    UUID publicId,
    Instant startedAt,
    int itemCount,
    int finishedItems,
    String bundle,
    String bundleTitle,
    String question,
    Instant questionStartedAt,
    Integer turn) {
}
