package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;
import java.util.Optional;

/**
 * 비서의 조작 전에 로그인 화면인지 본 결과다.
 *
 * @param refused 거절한 도구 결과. 조작해도 되면 null 이다
 * @param login 조작을 받은 로그인 화면인가
 */
public record LoginTouchDecision(Map<String, Object> refused, boolean login) {

    /** 로그인 화면이 아니라 조작해도 된다. */
    public static final LoginTouchDecision PASSED = new LoginTouchDecision(null, false);
    /** 로그인 화면이지만 받는 누르기다. */
    public static final LoginTouchDecision LOGIN_PRESS = new LoginTouchDecision(null, true);


    /** 거절한 도구 결과다. 조작해도 되면 빈 값이다. */
    public Optional<Map<String, Object>> refusal() {
        return Optional.ofNullable(refused);
    }
}
