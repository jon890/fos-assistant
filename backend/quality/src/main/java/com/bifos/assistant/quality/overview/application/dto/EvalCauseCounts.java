package com.bifos.assistant.quality.overview.application.dto;

/**
 * 나눔({@code EvalCause})마다의 문항 결과 수다.
 */
public record EvalCauseCounts(int answer, int environment, int timedOut, int unknown) {
}
