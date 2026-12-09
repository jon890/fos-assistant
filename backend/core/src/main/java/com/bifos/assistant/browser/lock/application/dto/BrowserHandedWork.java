package com.bifos.assistant.browser.lock.application.dto;

/**
 * 비서가 부탁해 맡긴 차례에서 띠에 보이는 부탁 카드와 그 밖의 부탁 카드 수다(docs/features/browser/browser-lock/design.md 의 「띠의 일 이름」).
 *
 * @param work 가장 최근에 열린 부탁 카드
 * @param more 그 카드 말고 사람 차지를 만드는 열린 부탁 카드의 수
 */
public record BrowserHandedWork(BrowserWork work, int more) {
}
