package com.bifos.assistant.usage.execution.application.dto;

import java.time.Instant;

/**
 * 하위 작업 하나의 모든 실행(손자 포함)이 마친 도구 호출 수와 마지막으로 마친 시각이다.
 *
 * @param steps 마친 도구 호출 수. 일 카드 줄의 조작 수다(docs/features/agent/multi-task-card/spec.md 의 DECISION58)
 * @param lastAt 마지막으로 도구 호출을 마친 시각. 진행 띠가 가장 최근에 움직인 일을 고른다(docs/features/agent/work-in-view/spec.md 의 REQ5)
 */
public record SubtaskStepTally(long steps, Instant lastAt) {
}
