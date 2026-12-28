package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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

    private static final Long USER = 7L;
    private static final BrowserSeat SEAT = new BrowserSeat(USER, 1);
    private static final String ACTION = "action:11111111-1111-1111-1111-111111111111";
    private final TestClock clock = new TestClock();
    private final AtomicReference<HumanCharge> human = new AtomicReference<>(HumanCharge.NOBODY);
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final List<BrowserTurnGranted> granted = new CopyOnWriteArrayList<>();
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final BrowserScreenLifecycle screens = mock(BrowserScreenLifecycle.class);
    private final LiveProperties<BrowserTurnProperties> properties = LiveProperties.fixed(BrowserTurnProperties.class,
        new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1), Duration.ofMinutes(3),
            Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5)));
    private BrowserTurns turns;
    private BrowserQueuedApprovals approvals;
    /** 승인 카드를 띄운 일의 열쇠다 */
    private String origin;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-08T00:00:00Z"));
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.known(anyLong())).thenAnswer(call -> Optional.of(human.get()));
        when(charge.read(anyLong())).thenAnswer(call -> human.get());
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> {
            String key = call.getArgument(1);
            if (key.startsWith("action:")) {
                return approvals.active(USER, key) ? HolderState.ACTIVE : HolderState.GONE;
            }
            return states.getOrDefault(key, HolderState.ACTIVE);
        });
        when(holders.approvalOrigin(USER, ACTION)).thenAnswer(call -> Optional.ofNullable(origin));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        Mockito.doAnswer(call -> granted.add(call.getArgument(0))).when(events).publishEvent(any(Object.class));
        turns = new BrowserTurns(charge, holders, events, properties, clock, screens, mock(BrowserSeats.class));
        approvals = new BrowserQueuedApprovals(turns, new BrowserTurnSeats(turns), tasks, properties, clock);
    }


    @Test
    @DisplayName("아무도 쓰지 않으면 승인한 실행은 바로 돌고, 끝나면 차례를 놓는다")
    void runsNowWhenFree() {
        Optional<String> result = approvals.enter(USER, ACTION, () -> turns.holder(USER).orElseThrow(), () -> {
        });

        assertThat(result).contains(ACTION);
        Mockito.verify(screens).trim(SEAT, true);
        assertThat(turns.holder(USER)).isEmpty();
        assertThat(approvals.state(USER, ACTION)).isEmpty();
    }


    @Test
    @DisplayName("승인을 기다리던 일이 승인 실행 뒤 브라우저를 다시 받아 일을 끝내면, 기다리던 다른 일이 바로 차례를 받는다")
    void originReleasesTurnAfterApproval() {
        origin = "subtask:1";
        turns.request(USER, origin, 3L, true);
        states.put(origin, HolderState.HOLDING);
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:2", 4L, false).granted()).as("승인을 기다리는 동안").isFalse();
        assertThat(approvals.enter(USER, ACTION, () -> "실행함", () -> {
        })).contains("실행함");

        states.put(origin, HolderState.ACTIVE);
        assertThat(turns.request(USER, "turn:2", 4L, false).granted()).as("이어 받기 전").isFalse();
        assertThat(turns.request(USER, origin, 3L, true).granted()).as("승인을 기다리던 일").isTrue();
        states.put(origin, HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.request(USER, "turn:2", 4L, false).granted()).as("그 일이 끝났다").isTrue();
    }


    @Test
    @DisplayName("승인 실행 안에서 넘긴 일은 차례를 쥔 채 돌고, 그 일 안에서 다시 넘긴 일은 그 뒤에 같은 차례로 돌며, 모두 끝나야 놓고 실행 밖에서는 넘기지 않는다")
    void continuesInTurnOnlyFromRunningApproval() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        List<String> order = new CopyOnWriteArrayList<>();

        approvals.enter(USER, ACTION, () -> approvals.handOffIfRunning(USER, ACTION, "test-continue", () -> {
            boolean queued = approvals.handOffIfRunning(USER, ACTION, "test-nested", () -> order.add("다시 넘긴 일 " + turns.holder(USER).orElse("")));
            order.add("넘긴 일 " + queued);
            await(release);
        }), () -> {
        });

        assertThat(turns.holder(USER)).as("넘긴 일이 도는 동안 승인 열쇠가 차례를 쥔다").contains(ACTION);
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(order).containsExactly("넘긴 일 true", "다시 넘긴 일 " + ACTION);
        assertThat(turns.holder(USER)).isEmpty();
        assertThat(approvals.handOffIfRunning(USER, ACTION, "test-outside", () -> {
        })).isFalse();
    }


    @Test
    @DisplayName("넘긴 일이 15분을 넘겨 돌면 훑기가 차례만 놓아 다른 일이 차례를 받고, 그 일은 끝까지 돈다")
    void sweepReleasesLongHandOff() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        approvals.enter(USER, ACTION, () -> approvals.handOffIfRunning(USER, ACTION, "test-long", () -> await(release)), () -> {
        });
        assertThat(turns.holder(USER)).contains(ACTION);

        Instant start = clock.instant();
        clock.set(start.plus(BrowserQueuedApprovals.HAND_OFF_MAX).minusSeconds(1));
        approvals.sweep();
        assertThat(turns.holder(USER)).as("상한 전에는 쥔다").contains(ACTION);
        clock.set(start.plus(BrowserQueuedApprovals.HAND_OFF_MAX).plusSeconds(1));
        approvals.sweep();

        assertThat(turns.holder(USER)).isEmpty();
        assertThat(turns.request(USER, "turn:after", null, false).granted()).isTrue();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(turns.holder(USER)).as("뒤늦게 끝난 넘긴 일은 다른 일의 차례를 놓지 않는다").contains("turn:after");
    }


    @Test
    @DisplayName("다른 일이 쓰는 중에 승인하면 줄에 서고, 앞 일이 놓으면 기다리던 비서 일보다 먼저 한 번만 돈다")
    void queuedRunsOnceBeforeWaitingAgents() throws InterruptedException {
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "turn:2", null, false);
        AtomicInteger runs = new AtomicInteger();
        AtomicReference<Optional<String>> holderWhileRunning = new AtomicReference<>();

        Optional<Integer> now = approvals.enter(USER, ACTION, () -> {
            holderWhileRunning.set(turns.holder(USER));
            return runs.incrementAndGet();
        }, () -> {
        });

        assertThat(now).isEmpty();
        assertThat(approvals.state(USER, ACTION)).contains(BrowserQueueView.queued(1));
        assertThat(turns.ahead(USER, "turn:2")).contains(2);
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);
        granted.forEach(approvals::onGranted);
        tasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(runs).hasValue(1);
        assertThat(holderWhileRunning.get()).contains(ACTION);
        assertThat(granted).extracting(BrowserTurnGranted::holderKey).startsWith(ACTION);
        assertThat(turns.holder(USER)).contains("turn:2");
        approvals.onGranted(new BrowserTurnGranted(USER, ACTION));
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(runs).hasValue(1);
    }


    @Test
    @DisplayName("줄에서 차례를 받은 승인이 넘긴 일이 먼저 끝나도, 같은 승인이 바로 다시 돌고 나면 차례를 놓아 다른 일이 받는다")
    void releasesTurnWhenSameApprovalReentersAfterHandOffEndsFirst() throws InterruptedException {
        runQueuedWithHandOffEndingFirst();

        Optional<String> again = approvals.enter(USER, ACTION, () -> turns.holder(USER).orElseThrow(), () -> {
        });

        assertThat(again).contains(ACTION);
        assertThat(turns.holder(USER)).as("두 번째 실행이 끝나면 차례를 놓는다").isEmpty();
        assertThat(turns.request(USER, "turn:after", null, false).granted()).isTrue();
    }


    @Test
    @DisplayName("줄에서 차례를 받은 승인이 넘긴 일이 먼저 끝나도, 같은 승인이 다시 줄에 서서 돌고 나면 차례를 놓아 다른 일이 받는다")
    void releasesTurnWhenSameApprovalQueuesAgainAfterHandOffEndsFirst() throws InterruptedException {
        runQueuedWithHandOffEndingFirst();
        AtomicInteger runs = new AtomicInteger();

        runQueued("turn:2", runs::incrementAndGet);

        assertThat(runs).hasValue(1);
        assertThat(turns.holder(USER)).as("두 번째 실행이 끝나면 차례를 놓는다").isEmpty();
        assertThat(turns.request(USER, "turn:after", null, false).granted()).isTrue();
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
        approvals = new BrowserQueuedApprovals(turns, new BrowserTurnSeats(turns), handOffEndsFirst, properties, clock);
        AtomicReference<Boolean> runningAfterHandOff = new AtomicReference<>();

        runQueued("turn:1", () -> {
            approvals.handOff(USER, ACTION, "test-fast", () -> {
            });
            runningAfterHandOff.set(approvals.running(USER, ACTION));
            return true;
        });

        assertThat(runningAfterHandOff).as("승인의 길이 끝나기 전에 넘긴 일이 먼저 끝났다").hasValue(false);
        assertThat(turns.holder(USER)).isEmpty();
    }


    /** {@code before} 가 차례를 쥔 동안 승인을 줄에 세우고, 그 일이 끝나 차례를 받은 승인의 실행이 끝날 때까지 기다린다. */
    private void runQueued(String before, Supplier<?> run) throws InterruptedException {
        turns.request(USER, before, null, false);
        assertThat(approvals.enter(USER, ACTION, run, () -> {
        })).isEmpty();
        granted.clear();
        states.put(before, HolderState.GONE);
        turns.refresh(USER);
        granted.forEach(approvals::onGranted);
        tasks.awaitIdle(Duration.ofSeconds(5));
    }


    @Test
    @DisplayName("차례를 받아 실행하는 동안 줄을 다시 보아도 받은 차례를 놓지 않는다")
    void sweepKeepsGrantedApproval() throws InterruptedException {
        turns.request(USER, "turn:1", null, false);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        approvals.enter(USER, ACTION, () -> {
            running.countDown();
            return await(release);
        }, () -> {
        });
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);
        granted.forEach(approvals::onGranted);
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();

        clock.advance(Duration.ofMinutes(2));
        turns.refresh(USER);

        assertThat(turns.holder(USER)).contains(ACTION);
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(turns.holder(USER)).isEmpty();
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
        Thread first = new Thread(() -> approvals.enter(USER, ACTION, () -> {
            order.add("first-start");
            firstRunning.countDown();
            await(releaseFirst);
            order.add("first-end");
            return true;
        }, () -> {
        }));
        first.start();
        assertThat(firstRunning.await(5, TimeUnit.SECONDS)).isTrue();
        Thread second = new Thread(() -> approvals.enter(USER, ACTION, () -> order.add("second"), () -> {
        }));
        second.start();
        second.join(200);
        assertThat(order).as("앞 요청이 도는 동안 뒤 요청은 기다린다").containsExactly("first-start");

        releaseFirst.countDown();
        first.join(5000);
        second.join(5000);

        assertThat(order).containsExactly("first-start", "first-end", "second");
        assertThat(turns.holder(USER)).isEmpty();
    }


    @Test
    @DisplayName("청한 때부터 상한이 지나면 실행하지 않고 포기를 알리며 응답은 GAVE_UP 이다")
    void givesUpAfterLimit() {
        turns.request(USER, "turn:1", null, false);
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger gaveUp = new AtomicInteger();
        approvals.enter(USER, ACTION, runs::incrementAndGet, gaveUp::incrementAndGet);

        clock.advance(Duration.ofMinutes(9));
        approvals.sweep();
        assertThat(gaveUp).hasValue(0);
        clock.advance(Duration.ofMinutes(1));
        approvals.sweep();

        assertThat(gaveUp).hasValue(1);
        assertThat(approvals.state(USER, ACTION)).contains(BrowserQueueView.gaveUp());
        assertThat(turns.ahead(USER, ACTION)).isEmpty();
        approvals.onGranted(new BrowserTurnGranted(USER, ACTION));
        assertThat(runs).hasValue(0);
    }


    @Test
    @DisplayName("사람이 브라우저를 쥔 동안에도 승인은 줄에 남고 시계는 가며, 카드를 마치면 차례가 온다")
    void staysQueuedWhileHuman() {
        human.set(new HumanCharge(true, false, clock.instant(), null, Set.of(new HumanCard("turn:1", 99L))));
        approvals.enter(USER, ACTION, () -> true, () -> {
        });
        assertThat(approvals.state(USER, ACTION)).isPresent();

        human.set(HumanCharge.NOBODY);
        turns.refresh(USER);

        assertThat(turns.holder(USER)).contains(ACTION);
        assertThat(granted).extracting(BrowserTurnGranted::holderKey).contains(ACTION);
    }
}
