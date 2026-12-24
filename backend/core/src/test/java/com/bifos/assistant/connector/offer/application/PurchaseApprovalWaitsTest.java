package com.bifos.assistant.connector.offer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.connector.approval.application.PurchaseSubmissionRetries;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.testsupport.CapturingTaskScheduler;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** 기다리는 표시가 있는 동안에는 시도가 어떻게 끝나도 다음 확인이 남는지 본다. */
class PurchaseApprovalWaitsTest {
    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");
    private static final PurchaseApprovalDecision APPROVE = new PurchaseApprovalDecision(1, PurchaseApprovalDecision.Decision.APPROVE, null, null);

    private final CapturingTaskScheduler scheduler = new CapturingTaskScheduler();
    private final TestClock clock = new TestClock();
    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final PurchaseApprovalWaits waits = new PurchaseApprovalWaits(new PurchaseSubmissionRetries((userId, own) -> true, scheduler,
        mock(PlatformTransactionManager.class), clock), background, clock);
    private final UUID offerId = UUID.randomUUID();
    private final AtomicInteger tried = new AtomicInteger();
    private final AtomicInteger ended = new AtomicInteger();


    @BeforeEach
    void setUp() {
        scheduler.capture();
        clock.set(NOW);
        runInline();
    }


    @Test
    @DisplayName("브라우저 차례를 얻다가 예외가 나도 기다림을 잃지 않고 다음 확인에서 다시 시도해 끝낸다")
    void triesAgainAfterException() {
        waits.start(7L, offerId, APPROVE, NOW.plusSeconds(300), waiting -> {
            if (tried.incrementAndGet() == 1) {
                throw new IllegalStateException("차례를 얻지 못함");
            }
            waits.end(waiting);
        }, ended::incrementAndGet);

        look();
        assertThat(waits.find(offerId)).isPresent();
        look();
        assertThat(tried).hasValue(2);
        assertThat(waits.find(offerId)).isEmpty();
        assertThat(ended).hasValue(1);
        assertThat(scheduler.drain()).isEmpty();
    }


    @Test
    @DisplayName("시도할 스레드를 얻지 못해도 다음 확인이 남는다")
    void triesAgainWhenThreadIsRefused() {
        doThrow(new IllegalStateException("거절")).when(background).start(anyString(), any());
        waits.start(7L, offerId, APPROVE, NOW.plusSeconds(300), waiting -> {
            tried.incrementAndGet();
            waits.end(waiting);
        }, ended::incrementAndGet);

        look();
        assertThat(tried).hasValue(0);
        runInline();
        look();
        assertThat(tried).hasValue(1);
        assertThat(ended).hasValue(1);
    }


    @Test
    @DisplayName("시도가 매번 아무 일도 하지 못하면 확인을 하나씩만 이어 가다가 기한에 표시를 지워 카드를 풀어 준다")
    void endsAtDeadline() {
        waits.start(7L, offerId, APPROVE, NOW.plusSeconds(300), waiting -> tried.incrementAndGet(), ended::incrementAndGet);

        for (int i = 0; i < 3; i++) {
            var looks = scheduler.drain();
            assertThat(looks).as("다음 확인은 언제나 하나다").hasSize(1);
            looks.forEach(Runnable::run);
        }
        assertThat(tried).hasValue(3);
        assertThat(ended).hasValue(0);

        clock.set(NOW.plusSeconds(300));
        assertThat(waits.find(offerId)).as("지우기 전이라도 기한이 지나면 없는 것으로 본다").isEmpty();
        look();
        assertThat(ended).hasValue(1);
        assertThat(scheduler.drain()).isEmpty();
    }


    private void runInline() {
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(background).start(anyString(), any());
    }


    private void look() {
        scheduler.drain().forEach(Runnable::run);
    }
}
