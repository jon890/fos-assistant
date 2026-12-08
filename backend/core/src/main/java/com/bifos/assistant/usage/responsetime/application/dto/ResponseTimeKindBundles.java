package com.bifos.assistant.usage.responsetime.application.dto;

import java.util.List;

/**
 * 종류 하나의 묶음 목록이다. 가장 최근 묶음부터 최대 10개다.
 *
 * @param awaitingResults 맡긴 결과를 기다려 아직 묶음에 넣지 않은 실행 수
 * @param nextBefore 더 앞 묶음을 읽을 때 넘길 번호. 더 없으면 null 이다
 */
public record ResponseTimeKindBundles(String kind, int awaitingResults, List<ResponseTimeBundle> bundles, Integer nextBefore) {
}
