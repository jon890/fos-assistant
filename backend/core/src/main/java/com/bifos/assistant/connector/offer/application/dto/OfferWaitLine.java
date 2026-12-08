package com.bifos.assistant.connector.offer.application.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 일 카드 응답의 한 하위 작업 줄이 띄운 카드다.
 *
 * @param offerIds 그 하위 작업의 실행이 띄운 카드의 공개 번호. 만든 차례다
 * @param human 사람이 고르거나 승인할 카드가 있다
 * @param timedOut 수명이 지난 카드가 있다
 */
public record OfferWaitLine(List<UUID> offerIds, boolean human, boolean timedOut) {

    public OfferWaitLine {
        offerIds = List.copyOf(offerIds);
    }


    /** 같은 줄의 카드 둘을 합친다. */
    public OfferWaitLine plus(OfferWaitLine other) {
        List<UUID> ids = new ArrayList<>(offerIds);
        ids.addAll(other.offerIds);
        return new OfferWaitLine(ids, human || other.human, timedOut || other.timedOut);
    }
}
