package com.bifos.assistant.followup.application.dto;

import org.jspecify.annotations.Nullable;

/** 결제 할 일에서 읽은 상태다. 결제 할 일은 맞지만 상태를 가리지 못했으면 state 는 null 이다. */
public record PaymentFollowUpReadiness(@Nullable PaymentTodoReadiness state) {
}
