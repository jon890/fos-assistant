package com.bifos.assistant.browser.lock.application.dto;

/**
 * 지금 브라우저를 쓰는 다른 일이다. 막힌 비서에게 무엇을 끝내면 풀리는지 알릴 때 쓴다(docs/features/browser/browser-lock/design.md 의 「쥔 일을 답에 담기(REQ12, REQ13)」).
 *
 * @param key 그 일의 차례 열쇠. 사람이 카드로 쓰는 중이면 {@code null}
 * @param work 그 일의 이름과 대화, 카드. 그 사용자의 일에서 찾지 못하면 {@code null}
 * @param awaitingUser 그 일이 사용자를 기다리는가. 거짓이면 비서나 승인한 실행이 하는 중이다
 * @param more 사람이 쓰는 카드 말고 함께 끝내야 할 부탁 카드의 수
 */
public record BrowserBusyWork(String key, BrowserWork work, boolean awaitingUser, int more) {
}
