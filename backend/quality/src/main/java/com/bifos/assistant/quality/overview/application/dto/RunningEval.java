package com.bifos.assistant.quality.overview.application.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 도는 중인 평가의 지금 자리다. 문항과 문항 사이면 문항의 칸이 null 이다.
 *
 * @param finishedItems 끝낸 문항 수. 건너뛴 문항도 넣는다
 * @param turn 지금 차례의 번호. 차례를 저장하기 전이라 늘 null 이다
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
