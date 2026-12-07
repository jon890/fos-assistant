package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.time.Instant;

/** 바뀌기 전의 원문과 그 원문을 교체한 관리자다. */
public record PlaybookRevision(int revision, String content, Instant changedAt, String changedBy) {
}
