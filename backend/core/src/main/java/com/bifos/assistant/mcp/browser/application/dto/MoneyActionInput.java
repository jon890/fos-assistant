package com.bifos.assistant.mcp.browser.application.dto;

/**
 * 구매 단추 판단 모델에게 보낼 입력이다. {@link #toString()} 은 화면 글을 내지 않는다.
 *
 * @param omitted 화면 글의 일부가 빠졌는가
 */
public record MoneyActionInput(String text, boolean omitted) {

    @Override
    public String toString() {
        return "MoneyActionInput[omitted=" + omitted + "]";
    }
}
