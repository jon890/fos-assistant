package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import java.util.List;

/** 결제 창의 본인 정보 도구 인자다. 칸이 없으면 제출 전 준비이고, {@code handoff} 면 결제 창을 사람에게 넘긴다. */
public record PaymentIdentityCall(List<SimpleAuthRequest.Field> fields, String submit, boolean handoff) {

    public PaymentIdentityCall {
        fields = List.copyOf(fields);
    }
}
