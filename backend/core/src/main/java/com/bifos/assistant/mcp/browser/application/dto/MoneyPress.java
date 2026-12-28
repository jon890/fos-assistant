package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 화면을 읽은 비서가 {@code browser_page_act} 와 함께 낸, 누르기의 결과다(docs/features/connectors/money-screen-judgment/spec.md 의 REQ5).
 *
 * @param purchaseButton 구매, 주문, 예매를 시작하거나 확정하는 단추인가
 * @param effect 누르면 생길 일 한 문장. 비서의 주장이라 판단의 근거로 쓰지 않는다. 로그와 실행 기록에 남기지 않는다
 */
public record MoneyPress(Kind kind, @ToolField(name = "purchase_button") boolean purchaseButton,
    @ToolField(minLength = 1, maxLength = MAX_EFFECT) String effect) {


    public static final int MAX_EFFECT = 200;

    /** 누르면 돈이 어떻게 되는지다. */
    public enum Kind {
        @JsonProperty("none")
        NONE,
        @JsonProperty("payment")
        PAYMENT,
        @JsonProperty("transfer")
        TRANSFER
    }


    @Override
    public String toString() {
        return "MoneyPress[kind=" + kind + ", purchaseButton=" + purchaseButton + "]";
    }
}
