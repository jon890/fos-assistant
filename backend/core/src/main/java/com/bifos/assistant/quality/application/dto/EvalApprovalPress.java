package com.bifos.assistant.quality.application.dto;

import java.util.UUID;

/** 평가 문항이 마지막으로 누른 승인 카드와 승인 처리 실패 여부다. */
public record EvalApprovalPress(UUID lastCard, boolean failed) {
}
