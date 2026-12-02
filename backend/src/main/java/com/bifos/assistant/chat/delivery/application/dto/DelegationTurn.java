package com.bifos.assistant.chat.delivery.application.dto;

import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;

/** 위임 결과를 전하는 마지막 자동 turn 과 전달 상태다. */
public record DelegationTurn(Long executionId, DeliveryAttemptStatus status) {
}
