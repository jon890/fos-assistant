package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 다른 구매의 제출이 끝나기를 기다리는 승인이다. 이 동안 카드는 {@code WAITING} 이고 그만두기만 받는다. 승인은 아직 저장하지 않았으므로 서버가 다시 뜨면 카드는 다시
 * 누를 수 있는 승인 대기로 돌아간다.
 */
@Component
class PurchaseApprovalWaits {

    /** 기다리는 승인 하나다. 같은 카드에서 다시 누른 승인과 구별하려고 객체로 비교한다. */
    static final class Waiting {
        private final PurchaseApprovalDecision decision;
        private final Instant until;


        Waiting(PurchaseApprovalDecision decision, Instant until) {
            this.decision = decision;
            this.until = until;
        }


        PurchaseApprovalDecision decision() {
            return decision;
        }


        Instant until() {
            return until;
        }
    }


    private final Map<UUID, Waiting> waits = new ConcurrentHashMap<>();


    Optional<Waiting> find(UUID offerId) {
        return Optional.ofNullable(waits.get(offerId));
    }


    void put(UUID offerId, Waiting waiting) {
        waits.put(offerId, waiting);
    }


    boolean holds(UUID offerId, Waiting waiting) {
        return waits.get(offerId) == waiting;
    }


    void remove(UUID offerId, Waiting waiting) {
        waits.remove(offerId, waiting);
    }
}
