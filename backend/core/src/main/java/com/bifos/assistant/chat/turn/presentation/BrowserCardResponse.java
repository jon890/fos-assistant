package com.bifos.assistant.chat.turn.presentation;

/**
 * 답 안 브라우저 카드가 보일 화면이다.
 *
 * @param site 다룬 사이트의 호스트 이름. 플러그인 탭이거나 항목이 없으면 null
 * @param live 항목이 있고 그 브라우저가 켜져 있는가
 * @param changed 그 답이 화면을 마지막으로 쓴 뒤 화면이 다른 일에 넘어갔는가. 참이면 웹이 화면을 열지 않는다
 */
public record BrowserCardResponse(String site, boolean live, boolean changed) {
}
