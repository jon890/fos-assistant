package com.bifos.assistant.browser.login.application.dto;

import java.util.Map;

/**
 * 브라우저 서비스가 읽은 요소 하나를 다시 가리키는 값이다. {@code frameId} 는 요소가 든 문서, {@code n} 은 그 문서 안의 요소 번호, {@code signature} 와
 * {@code identity} 는 서비스가 읽을 때 정한 요소 서명과 고정 번호다. 서비스는 넣기와 누르기 직전에 같은 문서의 같은 세 값을 다시 확인한다.
 */
public record LoginElementPick(String frameId, int n, String signature, String identity) {

    /** 요청의 요소 칸({@code n}, {@code signature}, {@code identity})이다. */
    public Map<String, Object> request() {
        return Map.of("n", n, "signature", signature, "identity", identity);
    }
}
