package com.bifos.assistant.usage.execution.application.dto;

import com.bifos.assistant.usage.execution.domain.ModelCallExtras;
import java.time.Instant;

/**
 * 받은 모델 왕복 하나다.
 *
 * @param turnKey Hermes 턴 ID 의 SHA-256
 * @param sequence 턴 안의 왕복 순번
 * @param endedAt 왕복이 끝난 시각. 끝을 모르면 시작 시각
 * @param durationMs 걸린 시간. 모르면 null
 * @param inputTokens 캐시 버킷까지 더한 전체 입력 토큰. 모르면 null
 * @param outputTokens 출력 토큰. 모르면 null
 * @param cacheReadTokens 캐시 읽기 토큰. 모르면 null
 * @param extras 추론 토큰, 캐시 쓰기 토큰, 도구 설명 읽기 수. 모르는 값은 null
 * @param receivedAt Control Plane 이 받은 시각
 */
public record ModelRoundTrip(
    String turnKey,
    int sequence,
    Instant endedAt,
    Long durationMs,
    Long inputTokens,
    Long outputTokens,
    Long cacheReadTokens,
    ModelCallExtras extras,
    Instant receivedAt) {
}
