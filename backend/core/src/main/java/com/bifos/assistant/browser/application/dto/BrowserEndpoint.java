package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserRef;

/**
 * 켜져 있고 부를 길을 찾아 둔 브라우저다.
 *
 * @param browserId 사용자 브라우저 줄의 번호
 * @param browser 지금 켜진 브라우저. 화면을 열기 전에 그대로인지 다시 확인한다
 */
public record BrowserEndpoint(Long browserId, BrowserRef browser) {
}
