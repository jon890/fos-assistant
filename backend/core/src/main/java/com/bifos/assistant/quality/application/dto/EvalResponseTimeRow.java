package com.bifos.assistant.quality.application.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 같은 묶음 평가 한 번의 응답 시간 한 줄이다(응답 시간 추이 스펙 REQ11, DECISION19). 밀리초이고 관측한 문항이 없으면 null 이다.
 *
 * @param tier 평가가 실제로 쓴 모델 단계. 모델을 고정했으면 null 이다
 * @param model 고정한 모델 이름. 단계로 돌았으면 null 이다
 * @param measuredItems 시간 기록이 있는 문항 수
 */
public record EvalResponseTimeRow(
    UUID publicId,
    Instant startedAt,
    String tier,
    String model,
    Long firstDisplayMedianMs,
    Long firstAnswerMedianMs,
    Long completedMedianMs,
    int measuredItems) {
}
