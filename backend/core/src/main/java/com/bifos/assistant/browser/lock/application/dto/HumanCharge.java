package com.bifos.assistant.browser.lock.application.dto;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 사람 차지와 승인한 실행의 판정이다(docs/features/browser/browser-lock/design.md 의 「주인 판정」). 차례 줄의 열쇠 상태를 정할 때도 이 시각들을 쓴다.
 *
 * @param human 사람이 넘기기 카드로 넘겨받았다
 * @param approved 승인한 실행이 돈다. 사람 차지면 거짓이다
 * @param startedAt 브라우저가 이번에 켜진 시각. 꺼져 있으면 {@code null}
 * @param activeAt 사람 차지 동안 원격 화면에 마지막으로 입력한 시각. 없으면 {@code null}
 * @param cards 사람 차지를 만드는 카드. 사람 차지가 아니면 비어 있다
 * @param seats 자리가 여럿일 때 자리 번호마다의 판정. 자리가 하나면 비어 있고 이 값이 그 자리의 판정이다. 다른 칸은 모든 자리를 합친 값이다
 */
public record HumanCharge(boolean human, boolean approved, Instant startedAt, Instant activeAt, Set<HumanCard> cards, Map<Integer, HumanCharge> seats) {


    public static final HumanCharge NOBODY = new HumanCharge(false, false, null, null, Set.of());

    /** 자리 하나의 판정이다. */
    public HumanCharge(boolean human, boolean approved, Instant startedAt, Instant activeAt, Set<HumanCard> cards) {
        this(human, approved, startedAt, activeAt, cards, Map.of());
    }


    /** 그 자리의 판정이다. 한 자리를 사람이 쥐어도 다른 자리의 일은 막지 않게, 자리를 쓰는 쪽은 이 값만 본다. */
    public HumanCharge seat(int seatNo) {
        return seats.isEmpty() && seatNo == 1 ? this : seats.getOrDefault(seatNo, NOBODY);
    }
}
