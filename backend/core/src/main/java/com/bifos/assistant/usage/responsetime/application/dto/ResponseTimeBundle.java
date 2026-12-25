package com.bifos.assistant.usage.responsetime.application.dto;

import com.bifos.assistant.usage.responsetime.domain.Percentiles;
import com.bifos.assistant.usage.responsetime.domain.RoundTripSummary;
import java.time.LocalDate;

/**
 * 종류 하나의 20건 묶음 하나다(응답 시간 추이 스펙 REQ5, REQ10).
 *
 * @param number 가장 오래된 묶음이 1 인 묶음 번호
 * @param count 든 실행 수. 가장 최근 묶음은 20 보다 작을 수 있다
 * @param firstDate 든 실행 가운데 가장 먼저 끝난 날(서비스 시간대)
 * @param lastDate 가장 늦게 끝난 날
 * @param failed 실패한 실행 수
 * @param cancelled 중지했거나 맡긴 결과가 전해지지 않은 실행 수
 * @param completed 성공한 실행만의 완료 시간
 * @param prepMedianMs 앞 turn 대기를 뺀 준비 시간의 중앙값
 * @param waitCount 앞 turn 대기가 있었던 실행 수
 * @param waitMedianMs 그 실행들의 앞 turn 대기 중앙값
 */
public record ResponseTimeBundle(
    int number,
    int count,
    LocalDate firstDate,
    LocalDate lastDate,
    int failed,
    int cancelled,
    Percentiles firstDisplay,
    Percentiles firstAnswer,
    Percentiles completed,
    Long prepMedianMs,
    int waitCount,
    Long waitMedianMs,
    RoundTripSummary roundTrips) {
}
