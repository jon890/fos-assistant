package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.approval.application.port.PurchaseSubmissionTurn;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 같은 사용자의 다른 구매가 제출 중이라 멈춘 일을 차례가 났을 때 처음부터 다시 부른다. 기다리는 동안 스레드와 DB 잠금을 쥐지 않는다.
 *
 * <p>다시 부른 일은 화면과 금액, 승인이 그대로인지 처음부터 다시 본다. 예약은 이 서버의 메모리에만 있다. 서버가 다시 뜨면 결제 묶음은 기동 정리가 닫고, 승인 전 카드는
 * 다시 누를 수 있는 카드로 돌아간다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PurchaseSubmissionRetries {
    /** 차례가 났는지 다시 보는 간격이다. */
    private static final Duration POLL = Duration.ofSeconds(1);
    private final PurchaseSubmissionTurn turn;
    private final TaskScheduler scheduler;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final AtomicInteger waiting = new AtomicInteger();


    /** 지금 제출할 차례인가. 제출 권한은 주지 않는다. 권한은 사용자 줄을 잠근 트랜잭션에서 {@link PurchaseSubmissionTurn#free} 로 다시 보고 얻는다. */
    public boolean free(Long userId, Long ownActionId) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> turn.free(userId, ownActionId)));
    }


    /**
     * 차례가 나면 {@code again} 을, {@code until} 까지 나지 않으면 {@code gaveUp} 을 한 번 부른다. 둘 다 예약 스레드에서 부르므로 오래 걸리는 일은 부르는 쪽이 자기
     * 실행기로 넘긴다.
     */
    public void later(Long userId, Long ownActionId, Instant until, Runnable again, Runnable gaveUp) {
        waiting.incrementAndGet();
        next(userId, ownActionId, until, again, gaveUp);
    }


    /** 차례를 기다리는 일의 수다. */
    public int waiting() {
        return waiting.get();
    }


    private void next(Long userId, Long ownActionId, Instant until, Runnable again, Runnable gaveUp) {
        scheduler.schedule(() -> look(userId, ownActionId, until, again, gaveUp), clock.instant().plus(POLL));
    }


    private void look(Long userId, Long ownActionId, Instant until, Runnable again, Runnable gaveUp) {
        boolean late = !clock.instant().isBefore(until);
        boolean free = false;
        try {
            free = !late && free(userId, ownActionId);
        } catch (RuntimeException ex) {
            log.warn("구매 제출 차례를 보지 못해 다시 본다 kind={}", ex.getClass().getSimpleName());
        }
        if (!late && !free) {
            next(userId, ownActionId, until, again, gaveUp);
            return;
        }
        waiting.decrementAndGet();
        (late ? gaveUp : again).run();
    }
}
