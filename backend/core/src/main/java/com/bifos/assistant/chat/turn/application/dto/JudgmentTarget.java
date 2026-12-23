package com.bifos.assistant.chat.turn.application.dto;

import java.util.concurrent.CompletableFuture;

/** 실행 번호가 아직 없으면 그 차례가 번호를 알리고, 판단을 마치면 제출 대기를 푼다. */
public record JudgmentTarget(Long executionId, boolean beforeRun, CompletableFuture<Long> rootReady, CompletableFuture<Void> judged) {
}
