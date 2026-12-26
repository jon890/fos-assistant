package com.bifos.assistant.mcp.tool.payment.application.dto;

/** 화면을 사람에게 넘긴 결과다. */
public record ScreenHandedOff(PaymentToolStatus status, HandoffType type, String message) {
}
