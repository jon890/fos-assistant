package com.bifos.assistant.mcp.tool.payment.application.dto;

/** 결제 도구가 하지 않은 까닭이다. */
public record PaymentToolFailure(PaymentToolStatus status, String message) {
}
