package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.approval.application.PurchaseSubmissionRetries;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 다른 구매의 제출이 끝나기를 기다리는 승인이다. 이 동안 카드는 {@code WAITING} 이고 그만두기만 받는다. 승인은 아직 저장하지 않았으므로 서버가 다시 뜨면 카드는 다시
 * 누를 수 있는 승인 대기로 돌아간다.
 *
 * <p>표시가 있으면 다음 확인이 반드시 있다. 표시를 두는 곳은 {@link #start} 뿐이고 그 자리에서 첫 확인을 예약한다. 시도가 예외로 끝나거나 아무 일도 하지 못해도
 * 표시가 남아 있으면 다시 예약한다. 기한이 지나면 표시를 지우고, 지우기 전이라도 {@link #find} 는 없는 것으로 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PurchaseApprovalWaits {

    /** 기다리는 승인 하나다. 같은 카드에서 다시 누른 승인과 구별하려고 객체로 비교한다. */
    static final class Waiting {
        private final Long userId;
        private final UUID offerId;
        private final PurchaseApprovalDecision decision;
        private final Instant until;
        private final Consumer<Waiting> attempt;
        private final Runnable ended;


        private Waiting(Long userId, UUID offerId, PurchaseApprovalDecision decision, Instant until, Consumer<Waiting> attempt, Runnable ended) {
            this.userId = userId;
            this.offerId = offerId;
            this.decision = decision;
            this.until = until;
            this.attempt = attempt;
            this.ended = ended;
        }


        PurchaseApprovalDecision decision() {
            return decision;
        }
    }


    private final PurchaseSubmissionRetries retries;
    private final BackgroundTasks background;
    private final Clock clock;
    private final Map<UUID, Waiting> waits = new ConcurrentHashMap<>();


    /** 기한 안에서 기다리는 승인이다. */
    Optional<Waiting> find(UUID offerId) {
        return Optional.ofNullable(waits.get(offerId)).filter(waiting -> clock.instant().isBefore(waiting.until));
    }


    /**
     * 기다리기 시작한다. 차례가 날 때마다 {@code attempt} 를 새 스레드에서 부른다. 시도는 결제했거나 더 기다릴 까닭이 없으면 {@link #end} 를 부른다. 부르지 않고
     * 끝나면 다시 기다린다. 표시가 끝나면 {@code ended} 를 한 번 부른다.
     */
    void start(Long userId, UUID offerId, PurchaseApprovalDecision decision, Instant until, Consumer<Waiting> attempt, Runnable ended) {
        Waiting waiting = new Waiting(userId, offerId, decision, until, attempt, ended);
        waits.put(offerId, waiting);
        next(waiting);
    }


    /** 기다림을 끝낸다. 이미 끝났으면 아무것도 하지 않는다. */
    void end(Waiting waiting) {
        if (waits.remove(waiting.offerId, waiting)) {
            waiting.ended.run();
        }
    }


    private void next(Waiting waiting) {
        try {
            retries.later(waiting.userId, null, waiting.until, () -> again(waiting), () -> {
                log.info("다른 구매의 제출이 끝나지 않아 승인을 적지 않음 offerId={}", waiting.offerId);
                end(waiting);
            });
        } catch (RuntimeException ex) {
            // 예약하지 못하면 다음 확인이 없다. 표시만 남기지 않는다
            end(waiting);
            throw ex;
        }
    }


    private void again(Waiting waiting) {
        try {
            background.start("purchase-wait-" + waiting.offerId, () -> tryOnce(waiting));
        } catch (RuntimeException ex) {
            log.warn("기다린 승인을 시작하지 못해 다시 기다린다 offerId={} kind={}", waiting.offerId, ex.getClass().getSimpleName());
            next(waiting);
        }
    }


    private void tryOnce(Waiting waiting) {
        try {
            if (holds(waiting)) {
                waiting.attempt.accept(waiting);
            }
        } catch (RuntimeException ex) {
            log.warn("기다린 승인을 진행하지 못해 다시 기다린다 offerId={} kind={}", waiting.offerId, ex.getClass().getSimpleName());
        } finally {
            if (holds(waiting)) {
                next(waiting);
            }
        }
    }


    private boolean holds(Waiting waiting) {
        return waits.get(waiting.offerId) == waiting;
    }
}
