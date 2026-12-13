package com.bifos.assistant.browser.application.dto;

import java.net.URI;

/**
 * 켜져 있는 브라우저와 그 CDP 주소다.
 *
 * @param browserId 사용자 브라우저 번호
 * @param containerId 화면을 열기 전에 다시 확인할 컨테이너 번호
 * @param cdp 컨테이너 IP 로 된 CDP 주소
 */
public record BrowserEndpoint(Long browserId, URI cdp, String containerId) {
}
