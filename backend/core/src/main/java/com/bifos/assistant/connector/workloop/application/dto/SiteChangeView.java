package com.bifos.assistant.connector.workloop.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 로그인 대상과 중단되는 일만 표시한다. 탭과 내부 실행 계보는 저장한 요청에만 둔다. */
public record SiteChangeView(UUID cardId, String site, List<String> tasks, String state, String choice,
    Instant expiresAt, Long originExecutionId, UUID replacementId, String message) {
}
