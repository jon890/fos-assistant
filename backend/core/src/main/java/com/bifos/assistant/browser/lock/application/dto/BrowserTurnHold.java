package com.bifos.assistant.browser.lock.application.dto;

/**
 * 이어 갈 실행을 보내는 쪽이 붙잡은 브라우저 차례 자리의 표다. 붙잡을 때마다 새로 받고, 놓을 때는 자기 표만 지운다.
 *
 * @param key 붙잡은 일의 차례 열쇠
 * @param id 그 사용자의 줄에서 겹치지 않는 번호
 */
public record BrowserTurnHold(String key, long id) {
}
