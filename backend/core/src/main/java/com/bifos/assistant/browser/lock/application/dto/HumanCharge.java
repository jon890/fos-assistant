package com.bifos.assistant.browser.lock.application.dto;

import java.time.Instant;
import java.util.Set;

/**
 * 사람 차지와 승인한 실행의 판정이다(docs/features/browser/browser-lock/design.md 의 「주인 판정」). 차례 줄의 열쇠 상태를 정할 때도 이 시각들을 쓴다.
 *
 * @param human 사람이 넘기기 카드로 넘겨받았다
 * @param approved 승인한 실행이 돈다. 사람 차지면 거짓이다
 * @param startedAt 브라우저가 이번에 켜진 시각. 꺼져 있으면 {@code null}
 * @param activeAt 사람 차지 동안 원격 화면에 마지막으로 입력한 시각. 없으면 {@code null}
 * @param cards 사람 차지를 만드는 카드를 띄운 일의 차례 열쇠. 사람 차지가 아니면 비어 있다
 */
public record HumanCharge(boolean human, boolean approved, Instant startedAt, Instant activeAt, Set<String> cards) {

    public static final HumanCharge NOBODY = new HumanCharge(false, false, null, null, Set.of());
}
