package com.bifos.assistant.quality.overview.application.dto;

import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 문항 하나를 한 번 돌린 결과다.
 *
 * @param source 이 서버가 돌렸는가, 개발자가 로컬에서 돌려 올렸는가
 * @param attempt 그 평가에서 이 문항을 돌린 회차. 1 부터다
 * @param definitionVersion 돈 문항 글의 버전. 적기 전의 기록이거나 버전을 찾지 못한 로컬 결과면 null
 * @param cause 통과했거나 건너뛰었으면 null
 * @param rule {@code RULES} 일 때 처음 어긴 규칙의 이름
 * @param stoppedTurn 멈춘 차례의 번호. 멈춘 차례가 없거나 차례를 적기 전의 기록이면 null
 * @param mismatched 정한 모델과 다른 모델이 답했는가
 * @param costMicros 확정되지 않았거나 기록이 없으면 null
 */
public record EvalQuestionResult(
    UUID runPublicId,
    int attempt,
    Integer definitionVersion,
    EvalRunSource source,
    Instant startedAt,
    EvalItemStatus status,
    EvalCause cause,
    String reasonCode,
    String rule,
    List<String> failures,
    Integer stoppedTurn,
    String tier,
    PinnedModel model,
    List<ServedModel> served,
    boolean mismatched,
    long elapsedMs,
    Long inputTokens,
    Long outputTokens,
    Long costMicros,
    String currency) {

    public EvalQuestionResult {
        failures = List.copyOf(failures);
        served = List.copyOf(served);
    }
}
