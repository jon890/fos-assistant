package com.bifos.assistant.browser.domain;

/**
 * 한 사람의 브라우저 자리 하나다. 브라우저 줄 하나와 짝이다.
 *
 * @param userId 브라우저의 주인
 * @param no 사용자 안의 자리 번호. 1부터 센다
 */
public record BrowserSeat(Long userId, int no) {
}
