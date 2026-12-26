package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import org.jspecify.annotations.Nullable;

/** 비서가 사람에게 넘기려는 화면이다. */
public sealed interface BrowserHandoff {

    /** 결제 화면이다. */
    record Payment(String tab, PaymentHandoffs.Stage stage) implements BrowserHandoff {
    }

    /**
     * 비서가 진행할 수 없는 화면이다.
     *
     * @param type {@link HandoffType#PAYMENT} 가 아닌 값
     * @param message 사람이 그 화면에서 할 일 한 문장
     * @param reason 진행할 수 없는 화면의 실제 까닭
     */
    record Screen(HandoffType type, String tab, @Nullable String message, @Nullable String reason) implements BrowserHandoff {
    }
}
