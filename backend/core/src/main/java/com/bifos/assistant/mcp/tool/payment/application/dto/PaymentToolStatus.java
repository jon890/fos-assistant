package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 결제 도구가 비서에게 알리는 결과의 상태다. */
public enum PaymentToolStatus {
    /** 화면을 사람에게 넘겼다. */
    HANDED_OFF,
    /** 하지 않았다. 까닭은 함께 준 글이 갖는다. */
    REFUSED,
    /** 옛 이름으로 불렀다. */
    RENAMED;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
