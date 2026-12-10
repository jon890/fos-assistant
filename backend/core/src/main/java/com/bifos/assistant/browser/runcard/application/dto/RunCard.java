package com.bifos.assistant.browser.runcard.application.dto;

/**
 * 브라우저 카드가 보일 화면이다.
 *
 * @param site 다룬 사이트의 호스트 이름. 플러그인 탭이면 null
 * @param live 그 브라우저가 켜져 있는가
 * @param changed 그 실행이 화면을 마지막으로 적은 뒤 화면이 다른 일에 넘어갔거나 브라우저가 다시 켜졌는가
 */
public record RunCard(String site, boolean live, boolean changed) {
}
