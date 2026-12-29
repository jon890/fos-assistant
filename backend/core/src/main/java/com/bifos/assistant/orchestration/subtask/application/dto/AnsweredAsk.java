package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import java.time.Instant;

/** 사용자가 답한 질문 카드와 답한 시각이다. */
public record AnsweredAsk(Instant answeredAt, AskContent card) {
}
