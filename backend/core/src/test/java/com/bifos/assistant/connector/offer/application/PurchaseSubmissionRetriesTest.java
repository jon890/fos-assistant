package com.bifos.assistant.connector.offer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.testsupport.CapturingTaskScheduler;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** 차례를 기다리는 구매가 모든 사용자가 함께 쓰는 결제 판단 스레드를 쥐지 않는지 본다. */
class PurchaseSubmissionRetriesTest {
    private static final Long WAITING_USER = 7L;
    private static final Long OTHER_USER = 8L;

    private final CapturingTaskScheduler scheduler = new CapturingTaskScheduler();
    private final TestClock clock = new TestClock();
    private final PurchaseSubmissionRetries retries = new PurchaseSubmissionRetries((userId, own) -> !WAITING_USER.equals(userId), scheduler,
        mock(PlatformTransactionManager.class), clock);


    @Test
    @DisplayName("한 사용자의 구매 여러 개가 차례를 기다리는 동안에도 다른 사용자의 확정은 바로 돌고, 기다리는 일은 상한이 지나면 포기를 한 번 알린다")
    void waitingUserDoesNotDelayOthers() throws Exception {
        scheduler.capture();
        clock.set(Instant.parse("2026-12-24T03:00:00Z"));
        Instant until = clock.instant().plusSeconds(120);
        var executor = Executors.newFixedThreadPool(2);
        var again = new AtomicInteger();
        var gaveUp = new AtomicInteger();
        var pressed = new CountDownLatch(1);
        try {
            for (int i = 0; i < 5; i++) {
                executor.submit(() -> retries.later(WAITING_USER, null, until, again::incrementAndGet, gaveUp::incrementAndGet));
            }
            executor.submit(() -> {
                if (retries.free(OTHER_USER, null)) {
                    pressed.countDown();
                }
            });
            assertThat(pressed.await(2, TimeUnit.SECONDS)).as("다른 사용자의 확정이 기다리지 않는다").isTrue();
        } finally {
            executor.shutdown();
        }

        assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).as("기다리는 일을 모두 넣은 뒤에 센다").isTrue();
        assertThat(retries.waiting()).isEqualTo(5);
        scheduler.drain().forEach(Runnable::run);
        assertThat(retries.waiting()).as("아직 차례가 아니면 계속 기다린다").isEqualTo(5);
        clock.set(until);
        scheduler.drain().forEach(Runnable::run);
        assertThat(gaveUp).hasValue(5);
        assertThat(again).hasValue(0);
        assertThat(retries.waiting()).isZero();
    }
}
