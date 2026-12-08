package com.bifos.assistant.browser.domain;

import java.util.Locale;

/**
 * 브라우저가 응답하지 않지만 자원 부족 신호가 쌓여 되살리지 않았다({@link BrowserStrain}). 도구는 잠시 쓸 수 없다고 알린다.
 *
 * <p>HTTP 응답으로 나가지 않고 에이전트 도구 결과로만 바뀌므로 오류 코드를 따로 두지 않는다.
 */
public class BrowserStrainedException extends RuntimeException {

    private static final long serialVersionUID = 1L;


    public BrowserStrainedException(BrowserStrain.Refusal refusal) {
        super("user browser revival paused: " + refusal.name().toLowerCase(Locale.ROOT));
    }
}
