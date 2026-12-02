package com.bifos.assistant.chat.turn.presentation;

/**
 * 답 안 브라우저 카드의 탭이다.
 *
 * @param tabId 크게 볼 때 여는 탭의 CDP target id. 항목이 없으면 null
 * @param site 다룬 사이트의 호스트 이름. 플러그인 탭이거나 항목이 없으면 null
 * @param live 항목이 있고 그 브라우저가 켜져 있는가
 */
public record BrowserCardResponse(String tabId, String site, boolean live) {
}
