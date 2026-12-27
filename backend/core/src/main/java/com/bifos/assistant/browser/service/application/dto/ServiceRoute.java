package com.bifos.assistant.browser.service.application.dto;

import java.net.URI;

/**
 * 브라우저 서비스를 부를 길이다. 열쇠를 품으므로 저장하거나 로그에 남기지 않는다.
 *
 * @param http 요청 하나씩 보내는 동작의 기준 주소
 * @param stream 원격 화면과 로그인 감시를 잇는 기준 주소
 * @param key 그 브라우저의 열쇠
 */
public record ServiceRoute(URI http, URI stream, byte[] key) {

    @Override
    public String toString() {
        return "ServiceRoute[***]";
    }
}
