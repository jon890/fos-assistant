package com.bifos.assistant.browser.domain;

import org.jspecify.annotations.Nullable;

/**
 * 이 설치가 켠 브라우저 하나다. 끝난 것도 있다.
 *
 * @param browser 그 브라우저의 번호
 * @param profileKey 켤 때 준 프로필 식별자. 읽지 못하면 비어 있다
 * @param running 켜져 있는가
 */
public record HostedBrowser(BrowserRef browser, @Nullable String profileKey, boolean running) {
}
