package com.bifos.assistant.quality.overview.application.dto;

import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import java.util.List;

/**
 * 정한 모델이나 단계 하나의 합계다.
 *
 * @param tier 단계로 돈 평가의 단계. 모델을 고정했거나 기본 단계가 없었으면 null
 * @param model 고정한 모델. 단계로 돌았으면 null
 * @param served 실제로 답한 모델. 처음 나온 순서이고 겹치지 않는다
 * @param averageElapsedMs 보낸 문항의 평균 시간. 보낸 문항이 없으면 null
 * @param mismatched 정한 모델과 다른 모델이 답한 문항 수
 * @param costMicros 비용을 아는 문항의 합. 아는 문항이 없거나 화폐가 섞이면 null
 * @param costUnknown 비용을 모르는 문항 수. 화폐가 섞이면 센 문항 모두
 */
public record EvalModelUsage(
    String tier,
    PinnedModel model,
    List<ServedModel> served,
    int ran,
    int passed,
    Long averageElapsedMs,
    long inputTokens,
    long outputTokens,
    Long costMicros,
    String currency,
    int costUnknown,
    int mismatched) {

    public EvalModelUsage {
        served = List.copyOf(served);
    }
}
