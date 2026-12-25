package com.bifos.assistant.browser.lock.application.dto;

import java.time.Instant;

/**
 * 사람이 카드로 그 브라우저를 넘겨받았는지의 판정이다.
 *
 * @param human 그 일이 띄운 열린 카드로 사람이 넘겨받았다
 * @param startedAt 브라우저가 이번에 켜진 시각. 꺼져 있으면 {@code null}
 * @param activeAt 사람 차지 동안 원격 화면에 마지막으로 입력한 시각. 없으면 {@code null}
 */
public record HumanCharge(boolean human, Instant startedAt, Instant activeAt) {

    public static final HumanCharge NOBODY = new HumanCharge(false, null, null);
}
