package com.bifos.assistant.quality.overview.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * 평가 하나의 문항마다 견줄 앞 결과다.
 */
public record EvalComparison(UUID publicId, List<EvalComparisonItem> items) {

    public EvalComparison {
        items = List.copyOf(items);
    }
}
