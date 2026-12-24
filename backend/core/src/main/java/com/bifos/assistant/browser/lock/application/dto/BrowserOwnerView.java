package com.bifos.assistant.browser.lock.application.dto;

/**
 * 화면 사건 {@code owner} 다(docs/features/browser/browser-lock/design.md 의 「원격 화면의 입력」).
 *
 * @param owner 지금 주인
 * @param work 띠에 보이는 일. 찾지 못했거나 보일 일이 없으면 {@code null}
 * @param more 띠의 카드 말고 남은 부탁 카드 수. 사람 차지가 아니면 0
 */
public record BrowserOwnerView(BrowserOwner owner, BrowserWork work, int more) {

    public static final BrowserOwnerView NOBODY = new BrowserOwnerView(BrowserOwner.NONE, null, 0);
}
