package com.bifos.assistant.browser.application.dto;

import java.net.URI;

/**
 * 중계가 요청을 넘길 브라우저다. 접근 표식을 확인하고 그 주인의 브라우저를 켠 결과다.
 *
 * @param userId 브라우저 주인의 사용자 번호
 * @param browserId 사용자 브라우저 번호
 * @param cdp 컨테이너 IP 로 된 CDP 주소
 * @param check Control Plane 의 연결 확인이 쓰는 호출 표식인가. 거짓이면 플러그인 설치에 넣은 바인딩 표식이고 비서의 플러그인 호출이 쓴다
 */
public record GatewayTarget(Long userId, Long browserId, URI cdp, boolean check) {

    /** 바인딩 표식의 대상이다. */
    public GatewayTarget(Long userId, Long browserId, URI cdp) {
        this(userId, browserId, cdp, false);
    }
}
