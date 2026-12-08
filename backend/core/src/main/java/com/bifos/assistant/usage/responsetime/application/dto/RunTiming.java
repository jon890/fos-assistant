package com.bifos.assistant.usage.responsetime.application.dto;

/**
 * 측정한 실행 하나의 세 지표다(밀리초). 시각이 없는 지표는 null 이다. 완료는 성공했고 맡긴 결과가 모두 전해졌을 때만 있다.
 */
public record RunTiming(Long firstDisplayMs, Long firstAnswerMs, Long completedMs) {
}
