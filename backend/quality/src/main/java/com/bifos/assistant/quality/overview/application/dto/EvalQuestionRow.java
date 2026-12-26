package com.bifos.assistant.quality.overview.application.dto;

/**
 * 묶음의 문항 하나와 마지막 결과다.
 *
 * @param lastResult 읽는 기간 안에 끝난 결과가 없으면 null
 */
public record EvalQuestionRow(String question, String tag, int turnCount, EvalQuestionResult lastResult) {
}
