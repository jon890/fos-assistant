package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.testsupport.TestBrowserTurns;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;

/** 승인한 실행이 브라우저 차례 줄에 서는 것을 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「승인한 실행의 줄 서기」 다. */
class BrowserQueuedApprovalsTest {

    private static final BrowserKey WORK = new BrowserKey(7L, "turn:1");
    private static final String ACTION = "action:11111111-1111-1111-1111-111111111111";
    private final TestClock clock = new TestClock();
    private final AtomicReference<HumanCharge> human = new AtomicReference<>(HumanCharge.NOBODY);
    private final AtomicReference<HolderState> state = new AtomicReference<>(HolderState.ACTIVE);
    private final List<BrowserTurnGranted> granted = new CopyOnWriteArrayList<>();
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final LiveProperties<BrowserTurnProperties> properties = LiveProperties.fixed(BrowserTurnProperties.class,
        new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1), Duration.ofMinutes(3),
            Duration.ofMinutes(5), Duration.ofSeconds(15)));
    private BrowserTurns turns;
    private BrowserQueuedApprovals approvals;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-08T00:00:00Z"));
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.cached(any())).thenAnswer(call -> human.get());
        when(charge.human(any())).thenAnswer(call -> human.get().human());
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(any(), any())).thenAnswer(call -> approvals.active(WORK, ACTION) ? HolderState.ACTIVE : state.get());
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        Mockito.doAnswer(call -> granted.add(call.getArgument(0))).when(events).publishEvent(any(Object.class));
        turns = TestBrowserTurns.turns(charge, holders, events, properties, clock);
        approvals = new BrowserQueuedApprovals(turns, tasks, properties, clock);
    }


    @Test
    @DisplayName("아무도 쓰지 않으면 승인한 실행은 바로 돌고, 끝나면 차례를 놓는다")
    void runsNowWhenFree() {
        Optional<String> result = approvals.enter(WORK, ACTION, () -> turns.actor(WORK).orElseThrow(), () -> {
        });

        assertThat(result).contains(ACTION);
        assertThat(turns.actor(WORK)).isEmpty();
        assertThat(approvals.state(WORK, ACTION)).isEmpty();
    }


    @Test
    @DisplayName("승인 실행 안에서 넘긴 일은 차례를 쥔 채 돌고, 그 일 안에서 다시 넘긴 일은 그 뒤에 같은 차례로 돌며, 모두 끝나야 놓고 실행 밖에서는 넘기지 않는다")
    void continuesInTurnOnlyFromRunningApproval() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        List<String> order = new CopyOnWriteArrayList<>();

        approvals.enter(WORK, ACTION, () -> approvals.handOffIfRunning(WORK, ACTION, "test-continue", () -> {
            boolean queued = approvals.handOffIfRunning(WORK, ACTION, "test-nested", () -> order.add("다시 넘긴 일 " + turns.actor(WORK).orElse("")));
            order.add("넘긴 일 " + queued);
            await(release);
        }), () -> {
        });

        assertThat(turns.actor(WORK)).as("넘긴 일이 도는 동안 승인 열쇠가 차례를 쥔다").contains(ACTION);
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(order).containsExactly("넘긴 일 true", "다시 넘긴 일 " + ACTION);
        assertThat(turns.actor(WORK)).isEmpty();
        assertThat(approvals.handOffIfRunning(WORK, ACTION, "test-outside", () -> {
        })).isFalse();
    }


    @Test
    @DisplayName("넘긴 일이 15분을 넘겨 돌면 훑기가 차례만 놓아 다른 일이 차례를 받고, 그 일은 끝까지 돈다")
    void sweepReleasesLongHandOff() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        approvals.enter(WORK, ACTION, () -> approvals.handOffIfRunning(WORK, ACTION, "test-long", () -> await(release)), () -> {
        });
        assertThat(turns.actor(WORK)).contains(ACTION);

        Instant start = clock.instant();
        clock.set(start.plus(BrowserQueuedApprovals.HAND_OFF_MAX).minusSeconds(1));
        approvals.sweep();
        assertThat(turns.actor(WORK)).as("상한 전에는 쥔다").contains(ACTION);
        clock.set(start.plus(BrowserQueuedApprovals.HAND_OFF_MAX).plusSeconds(1));
        approvals.sweep();

        assertThat(turns.actor(WORK)).isEmpty();
        assertThat(turns.request(WORK, false).granted()).isTrue();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(turns.actor(WORK)).as("뒤늦게 끝난 넘긴 일은 다른 일의 차례를 놓지 않는다").contains("turn:1");
    }


    @Test
    @DisplayName("비서가 조작하는 중에 승인하면 줄에 서고, 비서가 놓으면 한 번만 돈다")
    void queuedRunsOnceAfterWorkReleases() throws InterruptedException {
        turns.request(WORK, false);
        AtomicInteger runs = new AtomicInteger();
        AtomicReference<Optional<String>> actorWhileRunning = new AtomicReference<>();

        Optional<Integer> now = approvals.enter(WORK, ACTION, () -> {
            actorWhileRunning.set(turns.actor(WORK));
            return runs.incrementAndGet();
        }, () -> {
        });

        assertThat(now).isEmpty();
        assertThat(approvals.state(WORK, ACTION)).contains(BrowserQueueView.queued(0));
        turns.release(WORK);
        granted.forEach(approvals::onGranted);
        tasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(runs).hasValue(1);
        assertThat(actorWhileRunning.get()).contains(ACTION);
        approvals.onGranted(new BrowserTurnGranted(WORK, ACTION));
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(runs).hasValue(1);
    }


    @Test
    @DisplayName("한 일의 승인은 다른 일이 자기 브라우저를 쓰는 중이어도 기다리지 않고 바로 돈다")
    void otherWorkDoesNotDelayApproval() {
        turns.request(new BrowserKey(7L, "turn:2"), false);

        assertThat(approvals.enter(WORK, ACTION, () -> true, () -> {
        })).contains(true);
    }


    @Test
    @DisplayName("줄에서 차례를 받은 승인이 넘긴 일이 먼저 끝나도, 같은 승인이 바로 다시 돌고 나면 차례를 놓아 다른 일이 받는다")
    void releasesTurnWhenSameApprovalReentersAfterHandOffEndsFirst() throws InterruptedException {
        runQueuedWithHandOffEndingFirst();

        Optional<String> again = approvals.enter(WORK, ACTION, () -> turns.actor(WORK).orElseThrow(), () -> {
        });

        assertThat(again).contains(ACTION);
        assertThat(turns.actor(WORK)).as("두 번째 실행이 끝나면 차례를 놓는다").isEmpty();
        assertThat(turns.request(WORK, false).granted()).isTrue();
    }


    @Test
    @DisplayName("줄에서 차례를 받은 승인이 넘긴 일이 먼저 끝나도, 같은 승인이 다시 줄에 서서 돌고 나면 차례를 놓아 다른 일이 받는다")
    void releasesTurnWhenSameApprovalQueuesAgainAfterHandOffEndsFirst() throws InterruptedException {
        runQueuedWithHandOffEndingFirst();
        AtomicInteger runs = new AtomicInteger();

        runQueued(runs::incrementAndGet);

        assertThat(runs).hasValue(1);
        assertThat(turns.actor(WORK)).as("두 번째 실행이 끝나면 차례를 놓는다").isEmpty();
        assertThat(turns.request(WORK, false).granted()).isTrue();
    }


    /** 줄에 섰다가 차례를 받은 승인이 일을 넘기고, 그 일이 차례를 놓고 끝난 뒤에야 승인의 길이 끝나는 순서를 만든다. */
    private void runQueuedWithHandOffEndingFirst() throws InterruptedException {
        // 넘긴 일의 스레드가 끝나야 handOff 가 돌아온다. 시간이 아니라 스레드의 끝을 기다려 순서를 정한다
        BackgroundTasks handOffEndsFirst = mock(BackgroundTasks.class);
        when(handOffEndsFirst.start(anyString(), any())).thenAnswer(call -> {
            Thread thread = tasks.start(call.getArgument(0), call.getArgument(1));
            if ("test-fast".equals(call.getArgument(0))) {
                thread.join();
            }
            return thread;
        });
        approvals = new BrowserQueuedApprovals(turns, handOffEndsFirst, properties, clock);
        AtomicReference<Boolean> runningAfterHandOff = new AtomicReference<>();

        runQueued(() -> {
            approvals.handOff(WORK, ACTION, "test-fast", () -> {
            });
            runningAfterHandOff.set(approvals.running(WORK, ACTION));
            return true;
        });

        assertThat(runningAfterHandOff).as("승인의 길이 끝나기 전에 넘긴 일이 먼저 끝났다").hasValue(false);
        assertThat(turns.actor(WORK)).isEmpty();
    }


    /** 비서가 조작하는 동안 승인을 줄에 세우고, 비서가 놓아 차례를 받은 승인의 실행이 끝날 때까지 기다린다. */
    private void runQueued(Supplier<?> run) throws InterruptedException {
        turns.request(WORK, false);
        assertThat(approvals.enter(WORK, ACTION, run, () -> {
        })).isEmpty();
        granted.clear();
        turns.release(WORK);
        granted.forEach(approvals::onGranted);
        tasks.awaitIdle(Duration.ofSeconds(5));
    }


    @Test
    @DisplayName("차례를 받아 실행하는 동안 줄을 다시 보아도 받은 차례를 놓지 않는다")
    void sweepKeepsGrantedApproval() throws InterruptedException {
        turns.request(WORK, false);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        approvals.enter(WORK, ACTION, () -> {
            running.countDown();
            return await(release);
        }, () -> {
        });
        turns.release(WORK);
        state.set(HolderState.GONE);
        granted.forEach(approvals::onGranted);
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();

        clock.advance(Duration.ofMinutes(2));
        turns.refresh(WORK);

        assertThat(turns.actor(WORK)).contains(ACTION);
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(turns.actor(WORK)).isEmpty();
    }


    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    @Test
    @DisplayName("같은 승인을 동시에 두 번 누르면 앞 요청이 실행을 마친 뒤에 뒤 요청이 들어와 둘이 겹쳐 돌지 않는다")
    void sameApprovalEntersOneAtATime() throws Exception {
        CountDownLatch firstRunning = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        List<String> order = new CopyOnWriteArrayList<>();
        Thread first = new Thread(() -> approvals.enter(WORK, ACTION, () -> {
            order.add("first-start");
            firstRunning.countDown();
            await(releaseFirst);
            order.add("first-end");
            return true;
        }, () -> {
        }));
        first.start();
        assertThat(firstRunning.await(5, TimeUnit.SECONDS)).isTrue();
        Thread second = new Thread(() -> approvals.enter(WORK, ACTION, () -> order.add("second"), () -> {
        }));
        second.start();
        second.join(200);
        assertThat(order).as("앞 요청이 도는 동안 뒤 요청은 기다린다").containsExactly("first-start");

        releaseFirst.countDown();
        first.join(5000);
        second.join(5000);

        assertThat(order).containsExactly("first-start", "first-end", "second");
        assertThat(turns.actor(WORK)).isEmpty();
    }


    @Test
    @DisplayName("청한 때부터 상한이 지나면 실행하지 않고 포기를 알리며 응답은 GAVE_UP 이다")
    void givesUpAfterLimit() {
        turns.request(WORK, false);
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger gaveUp = new AtomicInteger();
        approvals.enter(WORK, ACTION, runs::incrementAndGet, gaveUp::incrementAndGet);

        clock.advance(Duration.ofMinutes(4));
        approvals.sweep();
        assertThat(gaveUp).hasValue(0);
        clock.advance(Duration.ofMinutes(1));
        approvals.sweep();

        assertThat(gaveUp).hasValue(1);
        assertThat(approvals.state(WORK, ACTION)).contains(BrowserQueueView.gaveUp());
        turns.release(WORK);
        assertThat(turns.actor(WORK)).as("포기한 승인은 차례를 받지 않는다").isEmpty();
        approvals.onGranted(new BrowserTurnGranted(WORK, ACTION));
        assertThat(runs).hasValue(0);
    }


    @Test
    @DisplayName("사람이 카드로 넘겨받은 동안 승인은 줄에 남아 훑기가 돌아도 차례를 받지 않고, 카드를 마치면 차례가 온다")
    void staysQueuedWhileHuman() {
        human.set(new HumanCharge(true, clock.instant(), null));
        approvals.enter(WORK, ACTION, () -> true, () -> {
        });
        turns.refresh(WORK);
        assertThat(approvals.state(WORK, ACTION)).isPresent();
        assertThat(granted).isEmpty();

        human.set(HumanCharge.NOBODY);
        turns.refresh(WORK);

        assertThat(turns.actor(WORK)).contains(ACTION);
        assertThat(granted).extracting(BrowserTurnGranted::holderKey).contains(ACTION);
    }
}
