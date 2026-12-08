package com.bifos.assistant.orchestration.plan.application.dto;

import java.time.Instant;

/** 계획의 시작 요청과 로그인 확인 turn 을 연결하는 값이다. */
public record LoginStart(Long workId, Long originExecutionId, Instant requestedAt) {
}
