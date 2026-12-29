package com.bifos.assistant.browser.login.application.dto;

import java.time.Instant;

/**
 * 간편인증 카드가 휴대폰 승인을 기다리기 시작했거나 기다림을 끝냈다. 같은 브라우저의 로그인 카드가 자기가 낸 값으로 끝난 로그인인지 가리는 데 쓴다.
 *
 * @param site 간편인증을 하는 사이트
 * @param waiting 승인을 기다리는가. 승인을 받았거나 받지 못한 채 끝났으면 거짓이다
 * @param until 창을 돌려받은 비서가 남은 단추를 눌러 로그인이 끝날 수 있는 마지막 때다. 기다림과 함께 끝났으면 null 이다
 */
public record SimpleAuthMoved(Long userId, String site, boolean waiting, Instant until) {

    public SimpleAuthMoved(Long userId, String site, boolean waiting) {
        this(userId, site, waiting, null);
    }
}
