package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class BrowserTurnsTest {

    private static final Long USER = 7L;
    private final TestClock clock = new TestClock();
    private final BrowserLoginHold loginHold = new BrowserLoginHold();
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final List<BrowserTurnGranted> granted = new CopyOnWriteArrayList<>();
    private BrowserTurns turns;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-05T00:00:00Z"));
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(anyLong(), anyString())).thenAnswer(call -> states.getOrDefault(call.getArgument(1), HolderState.ACTIVE));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        Mockito.doAnswer(call -> granted.add(call.getArgument(0))).when(events).publishEvent(any(Object.class));
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofSeconds(15));
        turns = new BrowserTurns(loginHold, holders, events, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock);
        turns.listenToLoginRelease();
    }


    @Test
    @DisplayName("먼저 청한 쪽이 브라우저를 쓰고 나중에 청한 쪽은 앞에 선 수와 함께 기다린다")
    void firstComeFirstServed() {
        assertThat(turns.request(USER, "subtask:1", true)).isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(turns.request(USER, "subtask:2", true)).isEqualTo(new BrowserTurnAnswer(false, 1));
        assertThat(turns.request(USER, "turn:9", false)).isEqualTo(new BrowserTurnAnswer(false, 2));
        assertThat(turns.blocked(USER, "subtask:2")).isTrue();
        assertThat(turns.blocked(USER, "turn:9")).isFalse();
        assertThat(turns.request(USER, "subtask:1", true).granted()).isTrue();
    }


    @Test
    @DisplayName("쥔 쪽이 끝나면 줄 맨 앞에 차례가 넘어가고 사건이 나며 막힘 기록은 그 열쇠가 쓸 때 지워진다")
    void releaseGrantsNext() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "subtask:2", true);
        states.put("subtask:1", HolderState.GONE);

        turns.refresh(USER);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.blocked(USER, "subtask:2")).isTrue();
        assertThat(turns.request(USER, "subtask:2", true).granted()).isTrue();
        assertThat(turns.blocked(USER, "subtask:2")).isFalse();
    }


    @Test
    @DisplayName("로그인을 기다리는 쪽은 5분 동안 차례를 쥐고 카드에서 손대면 다시 세며 지나면 넘긴다")
    void loginHoldLapses() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "subtask:2", true);
        states.put("subtask:1", HolderState.LOGIN);

        turns.refresh(USER);
        clock.advance(Duration.ofMinutes(4));
        turns.loginActivity(USER, "subtask:1");
        clock.advance(Duration.ofMinutes(4));
        turns.refresh(USER);
        assertThat(turns.usable(USER, "subtask:1")).isTrue();

        clock.advance(Duration.ofMinutes(1));
        turns.refresh(USER);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
        assertThat(turns.known(USER, "subtask:1")).isFalse();
    }


    @Test
    @DisplayName("로그인 시간이 지나 차례를 놓은 쪽이 카드에서 다시 손대면 쥔 쪽을 밀어내지 않고 줄 맨 앞에 선다")
    void lapsedLoginJoinsFront() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "subtask:2", true);
        turns.request(USER, "subtask:3", true);
        states.put("subtask:1", HolderState.LOGIN);
        turns.refresh(USER);
        clock.advance(Duration.ofMinutes(5));
        turns.refresh(USER);

        turns.loginActivity(USER, "subtask:1");

        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.ahead(USER, "subtask:1")).contains(1);
        assertThat(turns.ahead(USER, "subtask:3")).contains(2);
    }


    @Test
    @DisplayName("로그인을 마치고 이어 가는 turn 은 카드를 띄운 turn 이 쥔 차례를 물려받아 기다리던 일에 넘기지 않는다")
    void continuationTakesOverHeldTurn() {
        turns.request(USER, "turn:1", false);
        turns.request(USER, "subtask:2", true);
        states.put("turn:1", HolderState.LOGIN);
        turns.refresh(USER);

        turns.handOver(USER, "turn:1", "turn:5");
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:5")).isTrue();
        assertThat(turns.known(USER, "turn:1")).isFalse();
        assertThat(turns.ahead(USER, "subtask:2")).contains(1);
        assertThat(granted).isEmpty();
    }


    @Test
    @DisplayName("카드를 닫고 이어 가는 turn 이 생기기 전에 줄을 다시 봐도 붙잡은 자리는 기다리던 일에 넘기지 않고 이어 가는 turn 이 물려받는다")
    void heldTurnSurvivesRefreshUntilHandOver() {
        turns.request(USER, "turn:1", false);
        turns.request(USER, "subtask:2", true);
        turns.holdForHandOver(USER, "turn:1", true);
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:1")).as("붙잡은 동안은 끝난 것으로 보지 않는다").isTrue();
        assertThat(granted).isEmpty();

        turns.handOver(USER, "turn:1", "turn:5");
        turns.refresh(USER);
        assertThat(turns.usable(USER, "turn:5")).isTrue();
        assertThat(turns.ahead(USER, "subtask:2")).contains(1);
        assertThat(granted).isEmpty();
    }


    @Test
    @DisplayName("이어 가기가 자리를 넘기기 전에 끝나 붙잡은 자리를 놓으면 다시 볼 때 끝난 것으로 빼고 기다리던 일에 넘긴다")
    void releasedHoldIsSettledOnRefresh() {
        turns.request(USER, "turn:1", false);
        turns.request(USER, "subtask:2", true);
        turns.holdForHandOver(USER, "turn:1", true);
        turns.holdForHandOver(USER, "turn:7", true);
        states.put("turn:1", HolderState.GONE);

        turns.holdForHandOver(USER, "turn:1", false);
        turns.refresh(USER);

        assertThat(turns.known(USER, "turn:1")).isFalse();
        assertThat(turns.known(USER, "turn:7")).as("줄에 없는 열쇠는 붙잡지 않는다").isFalse();
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
    }


    @Test
    @DisplayName("기다리는 줄에 선 turn 의 자리는 이어 가는 turn 이 그대로 이어받는다")
    void continuationKeepsWaitingPlace() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "turn:1", false);
        turns.request(USER, "subtask:3", true);

        turns.handOver(USER, "turn:1", "turn:5");

        assertThat(turns.ahead(USER, "turn:5")).contains(1);
        assertThat(turns.ahead(USER, "subtask:3")).contains(2);
        assertThat(turns.known(USER, "turn:1")).isFalse();
    }


    @Test
    @DisplayName("로그인 시간이 지나 차례를 놓은 turn 을 이어 가면 쥔 쪽을 밀어내지 않고 줄 맨 앞에 선다")
    void continuationOfLapsedLoginJoinsFront() {
        turns.request(USER, "turn:1", false);
        turns.request(USER, "subtask:2", true);
        turns.request(USER, "subtask:3", true);
        states.put("turn:1", HolderState.LOGIN);
        turns.refresh(USER);
        clock.advance(Duration.ofMinutes(5));
        turns.refresh(USER);

        turns.handOver(USER, "turn:1", "turn:5");

        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.ahead(USER, "turn:5")).contains(1);
        assertThat(turns.ahead(USER, "subtask:3")).contains(2);
        assertThat(turns.known(USER, "turn:1")).isFalse();
    }


    @Test
    @DisplayName("카드를 띄운 turn 이 브라우저 줄에 없으면 이어 가는 turn 에 넘길 자리가 없다")
    void continuationWithoutPlaceDoesNothing() {
        turns.request(USER, "subtask:1", true);

        turns.handOver(USER, "turn:1", "turn:5");

        assertThat(turns.known(USER, "turn:5")).isFalse();
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("다른 쪽 로그인 탭이 남은 동안 넘겨받은 쪽은 건수 없이 기다리고 탭이 닫히면 다시 차례를 받는다")
    void waitsForOtherLoginTab() {
        BrowserUsageHandle tab = loginHold.hold(USER, 3L);
        assertThat(turns.request(USER, "subtask:2", true)).isEqualTo(new BrowserTurnAnswer(false, 0));
        assertThat(turns.usable(USER, "subtask:2")).isFalse();

        tab.close();

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
        assertThat(turns.request(USER, "subtask:2", true).granted()).isTrue();
    }


    @Test
    @DisplayName("쓰고 있는 쪽은 시간이 지나도 차례를 지킨다")
    void activeHolderKeepsTurn() {
        turns.request(USER, "turn:9", false);
        turns.request(USER, "subtask:2", true);

        clock.advance(Duration.ofHours(1));
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:9")).isTrue();
        assertThat(granted).isEmpty();
    }


    @Test
    @DisplayName("질문이나 승인을 기다리는 쪽은 차례를 놓는다")
    void questionWaitReleases() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "subtask:2", true);
        states.put("subtask:1", HolderState.GONE);

        turns.refresh(USER);

        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.known(USER, "subtask:1")).isFalse();
    }


    @Test
    @DisplayName("차례를 받고 5분 안에 시작하지 못한 하위 작업은 놓고 줄 맨 앞에 다시 선다")
    void unstartedSubtaskRequeuesFront() {
        turns.request(USER, "turn:9", false);
        turns.request(USER, "subtask:2", true);
        turns.request(USER, "subtask:3", true);
        states.put("turn:9", HolderState.GONE);
        turns.refresh(USER);
        states.remove("turn:9");

        clock.advance(Duration.ofMinutes(5));
        turns.refresh(USER);

        assertThat(turns.usable(USER, "subtask:3")).isTrue();
        assertThat(turns.ahead(USER, "subtask:2")).contains(1);
    }


    @Test
    @DisplayName("차례를 넘겨받고 1분 안에 브라우저를 쓰지 않은 대화 쪽 실행은 놓는다")
    void unusedTurnKeyReleases() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "turn:9", false);
        turns.request(USER, "subtask:3", true);
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);

        clock.advance(Duration.ofMinutes(1));
        turns.refresh(USER);

        assertThat(turns.usable(USER, "subtask:3")).isTrue();
        assertThat(turns.known(USER, "turn:9")).isFalse();
    }


    @Test
    @DisplayName("turn 이 닫히거나 하위 작업을 그만두면 기다리는 줄에서 빠진다")
    void goneWaitersLeave() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "turn:9", false);
        turns.request(USER, "subtask:3", true);
        states.put("turn:9", HolderState.GONE);
        states.put("subtask:3", HolderState.GONE);

        turns.refresh(USER);

        assertThat(turns.known(USER, "turn:9")).isFalse();
        assertThat(turns.known(USER, "subtask:3")).isFalse();
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("기다리는 도구는 앞이 끝나면 차례를 받고 상한까지 오지 않으면 앞에 선 수를 준다")
    void awaitReturnsOnGrantOrTimeout() throws Exception {
        clock.reset();
        turns.request(USER, "subtask:1", true);
        assertThat(turns.await(USER, "turn:9", Duration.ofMillis(50))).isEqualTo(new BrowserTurnAnswer(false, 1));

        CompletableFuture<BrowserTurnAnswer> waiting = new CompletableFuture<>();
        Thread waiter = new Thread(() -> waiting.complete(turns.await(USER, "turn:9", Duration.ofSeconds(5))));
        waiter.start();
        awaitParked(waiter);
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(waiting.get()).isEqualTo(BrowserTurnAnswer.GRANTED);
    }


    @Test
    @DisplayName("로그인 시간이 지나 차례를 놓은 쪽이 원격 화면에서 로그인을 마치면 다음 훑기에서 줄 맨 앞에 선다")
    void lapsedLoginFinishedOnScreenJoinsFront() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "subtask:2", true);
        turns.request(USER, "subtask:3", true);
        states.put("subtask:1", HolderState.LOGIN);
        turns.refresh(USER);
        clock.advance(Duration.ofMinutes(5));
        turns.refresh(USER);
        assertThat(turns.known(USER, "subtask:1")).isFalse();

        states.put("subtask:1", HolderState.ACTIVE);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.ahead(USER, "subtask:1")).contains(1);
        assertThat(turns.ahead(USER, "subtask:3")).contains(2);

        states.put("subtask:2", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("한 실행이 줄을 받고 잠그기 전에 빈 줄을 훑어도 다른 실행과 함께 차례를 쥐지 않는다")
    void refreshBeforeLockDoesNotSplitLine() throws Exception {
        CountDownLatch looked = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        ReflectionTestUtils.setField(turns, "lines", new ConcurrentHashMap<Long, Object>() {
            @Override
            public Object computeIfAbsent(Long key, Function<? super Long, ?> create) {
                Object line = super.computeIfAbsent(key, create);
                if ("first".equals(Thread.currentThread().getName())) {
                    looked.countDown();
                    awaitLatch(proceed);
                }
                return line;
            }
        });
        CompletableFuture<BrowserTurnAnswer> first = new CompletableFuture<>();
        Thread firstThread = new Thread(() -> first.complete(turns.request(USER, "turn:1", false)), "first");
        firstThread.start();
        awaitLatch(looked);

        turns.refresh(USER);
        BrowserTurnAnswer second = turns.request(USER, "turn:2", false);
        proceed.countDown();

        assertThat(second).isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(new BrowserTurnAnswer(false, 1));
    }


    @Test
    @DisplayName("훑기가 끝났다는 답을 받은 사이 같은 열쇠가 이어 가 다시 청하면 그 옛 답으로 차례를 놓지 않는다")
    void staleGoneDoesNotReleaseResumedHolder() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(anyLong(), anyString())).thenAnswer(call -> {
            if ("subtask:1".equals(call.getArgument(1))) {
                asked.countDown();
                awaitLatch(proceed);
                return HolderState.GONE;
            }
            return HolderState.ACTIVE;
        });
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofSeconds(15));
        BrowserTurns paused = new BrowserTurns(loginHold, holders, mock(ApplicationEventPublisher.class),
            LiveProperties.fixed(BrowserTurnProperties.class, properties), clock);
        paused.request(USER, "subtask:1", true);
        paused.request(USER, "subtask:2", true);
        Thread refresher = new Thread(() -> paused.refresh(USER));
        refresher.start();
        awaitLatch(asked);

        assertThat(paused.request(USER, "subtask:1", true)).isEqualTo(BrowserTurnAnswer.GRANTED);
        proceed.countDown();
        refresher.join(5000);

        assertThat(refresher.isAlive()).isFalse();
        assertThat(paused.usable(USER, "subtask:1")).isTrue();
        assertThat(paused.ahead(USER, "subtask:2")).contains(1);
    }


    @Test
    @DisplayName("서버가 다시 떠 줄에 없는 브라우저 대기 하위 작업은 멈춘 순서로 다시 선다")
    void enqueueBlockedRestoresOrder() {
        turns.enqueueBlocked(USER, "subtask:5");
        turns.enqueueBlocked(USER, "subtask:4");

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:5"));
        assertThat(turns.ahead(USER, "subtask:4")).contains(1);
        assertThat(turns.blocked(USER, "subtask:4")).isTrue();
    }


    @Test
    @DisplayName("이어 가는 실행이 막힘 표시를 가져가면 한 번만 참이고 차례는 그대로 쥔다")
    void takeBlockedClearsOnce() {
        turns.request(USER, "subtask:1", true);
        turns.request(USER, "subtask:2", true);
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.takeBlocked(USER, "subtask:2")).isTrue();
        assertThat(turns.takeBlocked(USER, "subtask:2")).isFalse();
        assertThat(turns.blocked(USER, "subtask:2")).isFalse();
        assertThat(turns.usable(USER, "subtask:2")).isTrue();
    }


    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    /** 기다리는 스레드가 줄에서 깨우기를 기다리는 상태가 될 때까지 기다린다. */
    private static void awaitParked(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.TIMED_WAITING) {
            assertThat(System.nanoTime()).as("기다리는 스레드가 깨우기를 기다린다").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }
}
