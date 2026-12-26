package com.bifos.assistant.quality.overview.application.dto;

import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.util.UUID;

/**
 * 같은 문항을 같은 정한 모델이나 단계로 돌린 앞 결과다.
 *
 * @param costMicros 확정되지 않았거나 기록이 없으면 null
 */
public record EvalPreviousResult(
    UUID runPublicId,
    EvalItemStatus status,
    long elapsedMs,
    Long inputTokens,
    Long outputTokens,
    Long costMicros,
    String currency) {
}
