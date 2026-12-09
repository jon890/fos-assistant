package com.bifos.assistant.browser.lock.application.dto;

/**
 * 화면 사건 {@code owner} 와 {@code GET /api/v1/browser} 의 {@code owner} 다(docs/features/browser/browser-lock/design.md 의 「PR2 화면과
 * API」).
 *
 * @param owner 지금 주인
 * @param human 사람 차지의 종류. {@code TAKEN} 은 가져온 차례, {@code HANDED} 는 부탁받은 차례, 사람 차지가 아니면 {@code null}
 * @param work 띠에 보이는 일. 찾지 못했거나 보일 일이 없으면 {@code null}
 * @param more 부탁받은 차례에서 띠의 카드 말고 남은 부탁 카드 수. 그 밖에는 0
 */
public record BrowserOwnerView(BrowserOwner owner, String human, BrowserWork work, int more) {

    public static final String TAKEN = "TAKEN";
    public static final String HANDED = "HANDED";

    public static final BrowserOwnerView NOBODY = new BrowserOwnerView(BrowserOwner.NONE, null, null, 0);
}
