package com.bifos.assistant.browser.lock.application.dto;

/**
 * 사람 차지와 승인한 실행의 판정이다(docs/features/browser/browser-lock/design.md 의 「주인 판정」).
 *
 * @param human 사람이 가져왔거나 넘기기 카드로 넘겨받았다
 * @param approved 가져오기를 막는 승인한 실행이 돈다. 사람 차지면 거짓이다
 */
public record HumanCharge(boolean human, boolean approved) {

    public static final HumanCharge NOBODY = new HumanCharge(false, false);
}
