package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;

/**
 * 에이전트 브라우저 도구가 만난 로그인 화면의 도구 결과 칸이다. 정해 둔 글과 읽은 화면 글을 모델에 준다.
 *
 * @param body 결과의 {@code status}, {@code message} 와 읽은 화면 글({@code title}, {@code page_text})
 * @param requested 대화에 로그인 카드를 띄웠는가. 거짓이면 실패 결과로 사람에게 직접 로그인해 달라고 알리게 한다
 * @param relogged 저장한 로그인으로 다시 로그인했거나 로그인 칸이 없어 탭만 새로 고쳤는가. 참이면 결과 대신 같은 탭을 다시 읽는다
 */
public record LoginSignal(Map<String, String> body, boolean requested, boolean relogged) {


    /** 탭을 새로 고쳤으니 다시 읽으라는 신호다. */
    public static final LoginSignal RELOGGED = new LoginSignal(Map.of(), false, true);

    public LoginSignal {
        body = Map.copyOf(body);
    }


    public LoginSignal(Map<String, String> body, boolean requested) {
        this(body, requested, false);
    }
}
