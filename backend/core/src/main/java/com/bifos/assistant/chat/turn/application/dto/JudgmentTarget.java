package com.bifos.assistant.chat.turn.application.dto;

/** 글이 도착한 시점의 루트 실행 번호와 아직 Hermes 실행 번호를 받지 못했는지 여부다. */
public record JudgmentTarget(Long executionId, boolean beforeRun) {
}
