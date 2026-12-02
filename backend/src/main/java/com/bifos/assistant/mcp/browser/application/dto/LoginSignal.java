package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;

/**
 * 에이전트 브라우저 도구가 만난 로그인 화면의 도구 결과 칸이다. 화면 글 대신 모델에 준다.
 *
 * @param body 결과의 {@code status} 와 {@code message}
 * @param requested 대화에 로그인 카드를 띄웠는가. 거짓이면 실패 결과로 사람에게 직접 로그인해 달라고 알리게 한다
 */
public record LoginSignal(Map<String, String> body, boolean requested) {

    public LoginSignal {
        body = Map.copyOf(body);
    }
}
