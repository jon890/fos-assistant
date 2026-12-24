package com.bifos.assistant.connector.offer.domain;

import com.bifos.assistant.connector.offer.domain.type.ConsentState;
import java.util.UUID;

/**
 * 비서가 고른 판매처의 소식 받기에 동의한 기록 한 줄이다. 무엇에 동의했는지는 비서가 판단하고 서버는 상태의 순서만 지킨다.
 *
 * @param store 동의를 시도할 때 고른 후보에서 서버가 채운 판매처
 * @param lookupId 이 줄을 만든 조회. 그 조회에서만 누르지 않은 것({@code ALREADY})으로 바꿀 수 있다
 */
public record ChoiceConsent(UUID id, String store, String coupon, ConsentState state, UUID lookupId) {
    public ChoiceConsent {
        LastChoice.text(store, "store");
        LastChoice.text(coupon, "coupon");
        if (id == null || state == null || lookupId == null) {
            throw new IllegalArgumentException("invalid purchase consent");
        }
    }


    /** 허용한 순서의 변경만 반영한다. 그 밖의 변경은 버리고 지금 줄을 돌려준다. */
    public ChoiceConsent moved(ConsentState next, UUID lookup) {
        boolean allowed = switch (state) {
            case TRYING -> next == ConsentState.RECEIVED || next == ConsentState.NOT_RECEIVED
                || next == ConsentState.ALREADY && lookupId.equals(lookup);
            case NOT_RECEIVED -> next == ConsentState.RECEIVED;
            case RECEIVED, ALREADY -> false;
        };
        return allowed ? new ChoiceConsent(id, store, coupon, next, lookupId) : this;
    }
}
