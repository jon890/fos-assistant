package com.bifos.assistant.usage.execution.application.dto;

import java.util.List;

/**
 * 하위 작업의 작업 과정 줄과, 상한을 넘어 뒤쪽 줄을 내지 않았는지다.
 *
 * @param truncated 줄이 상한보다 많아 앞쪽 줄만 냈으면 참이다
 */
public record SubtaskStepsView(List<SubtaskStepView> steps, boolean truncated) {
}
