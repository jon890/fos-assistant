package com.bifos.assistant.browser.runcard.application.dto;

/**
 * 브라우저 카드의 탭이다.
 *
 * @param tabId CDP target id. 웹이 카드를 눌러 원격 화면을 열 때 쓴다
 * @param site 다룬 사이트의 호스트 이름. 플러그인 탭이면 null
 * @param live 그 브라우저가 켜져 있는가
 */
public record RunCard(String tabId, String site, boolean live) {
}
