package com.bifos.assistant.quality.overview.application.dto;

/**
 * 문항 하나의 앞 결과다.
 *
 * @param previous 앞 결과. 없으면 null
 */
public record EvalComparisonItem(String bundle, String question, EvalPreviousResult previous) {
}
