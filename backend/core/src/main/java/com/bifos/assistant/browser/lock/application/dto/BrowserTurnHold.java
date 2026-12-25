package com.bifos.assistant.browser.lock.application.dto;

/**
 * 이어 갈 실행을 보내는 쪽이 붙잡은 브라우저 차례 자리의 표다. 붙잡을 때마다 새로 받고, 놓을 때는 자기 표만 지운다.
 *
 * @param key 붙잡은 일의 차례 열쇠
 * @param id 그 사용자의 줄에서 겹치지 않는 번호
 * @param untilUsed 그 열쇠가 브라우저를 다시 받으면 저절로 풀리는가. 이어 가는 일이 같은 열쇠로 돌아 놓아 줄 쪽이 따로 없을 때 쓴다
 */
public record BrowserTurnHold(String key, long id, boolean untilUsed) {
}
