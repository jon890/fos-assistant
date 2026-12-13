package com.bifos.assistant.connector.handoff.application.dto;

import java.time.Instant;
import java.util.UUID;

/** 사용자가 확인한 로그인과 그때 멈춘 작업 시도다. */
public record SiteChangeTarget(UUID handoffId, Long subtaskId, Long executionId, Instant updatedAt, String name) {
}
