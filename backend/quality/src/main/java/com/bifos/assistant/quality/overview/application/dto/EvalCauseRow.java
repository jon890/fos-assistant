package com.bifos.assistant.quality.overview.application.dto;

import com.bifos.assistant.quality.domain.type.EvalCause;

/**
 * 까닭 하나의 합계다. 문항 결과 하나는 한 줄에만 들어 비용을 두 번 세지 않는다.
 *
 * @param rule {@code RULES} 일 때 처음 어긴 규칙의 이름. 남지 않았으면 null
 * @param questions 서로 다른 문항 수
 * @param costMicros 비용을 아는 문항의 합. 아는 문항이 없거나 화폐가 섞이면 null
 * @param costUnknown 비용을 모르는 문항 수. 화폐가 섞이면 센 문항 모두
 */
public record EvalCauseRow(
    EvalCause cause,
    String reasonCode,
    String rule,
    int count,
    int questions,
    Long costMicros,
    String currency,
    int costUnknown) {
}
