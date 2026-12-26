package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import java.util.List;

/**
 * 결제 창의 본인 정보 도구 인자다. 칸이 없으면 제출 전 준비이고, {@code handoff} 면 결제 창을 사람에게 넘긴다.
 *
 * @param agree 칸을 채우기 전에 켤 필수 약관의 체크 칸
 */
public record PaymentIdentityCall(List<SimpleAuthRequest.Field> fields, List<String> agree, String submit, boolean handoff) {

    public PaymentIdentityCall {
        fields = List.copyOf(fields);
        agree = List.copyOf(agree);
    }
}
