package com.bifos.assistant.quality.browserguide.infra.projection;

import java.time.Instant;

/** 대화에서 공통 요령 본문을 처음 읽은 루트 turn 의 시작 시각이다. */
public record FirstTurnReadRow(Long conversationId, Instant startedAt) {
}
