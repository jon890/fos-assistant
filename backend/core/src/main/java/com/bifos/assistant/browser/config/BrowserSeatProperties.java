package com.bifos.assistant.browser.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 한 사람이 함께 쓰는 브라우저의 상한이다(docs/features/browser/browser-per-subtask/spec.md 의 REQ3). 서버 전체의 상한은
 * {@link BrowserProperties#maxRunning} 이 갖는다.
 *
 * @param maxPerUser 한 사용자의 일이 동시에 받을 수 있는 자리 수
 */
@Validated
@ConfigurationProperties(prefix = "assistant.browser-seats")
public record BrowserSeatProperties(int maxPerUser) {

    /** 1 보다 작으면 기동을 멈춘다. 0 이면 아무 일도 브라우저를 받지 못한다. */
    public BrowserSeatProperties {
        if (maxPerUser < 1) {
            throw new IllegalStateException("assistant.browser-seats.max-per-user must be at least 1: " + maxPerUser);
        }
    }
}
