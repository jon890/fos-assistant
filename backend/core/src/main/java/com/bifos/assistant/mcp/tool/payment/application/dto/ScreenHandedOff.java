package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 화면을 사람에게 넘긴 결과다.
 *
 * @param code 넘긴 화면에 사이트가 앱에 넣으라고 띄운 코드. 없으면 null 이고 결과에 넣지 않는다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScreenHandedOff(PaymentToolStatus status, HandoffType type, String code, String message) {
}
