package com.bifos.assistant.browser.lock.application;

import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.BrokenBarrierException;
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
import java.util.stream.IntStream;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;

/** 한 사람이 두 자리를 쓸 때 줄이 일을 어느 자리로 보내는지 본다. 자리가 하나일 때의 동작은 {@link BrowserTurnsTest} 가 지킨다. */
class BrowserSeatTurnsTest {

    private static final Long USER = 7L;
    private static final int SERVER_MAX = 5;
    private final TestClock clock = new TestClock();
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final List<BrowserTurnGranted> granted = new CopyOnWriteArrayList<>();
    private final BrowserScreenLifecycle screens = mock(BrowserScreenLifecycle.class);
    private final BrowserSeats allocator = mock(BrowserSeats.class);
    /** 첫 자리만 연 줄을 그 배정기로 만든다. */
    private Function<BrowserSeats, BrowserTurns> firstSeatOnly;
    private BrowserTurns turns;
    private BrowserTurnSeats seats;
    private BrowserQueuedApprovals approvals;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-05T00:00:00Z"));
        when(allocator.limit()).thenReturn(2);
        when(charge.known(anyLong())).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> states.getOrDefault(call.getArgument(1), HolderState.ACTIVE));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        Mockito.doAnswer(call -> granted.add(call.getArgument(0))).when(events).publishEvent(any(Object.class));
        LiveProperties<BrowserTurnProperties> properties = LiveProperties.fixed(BrowserTurnProperties.class,
            new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1), Duration.ofMinutes(3),
                Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5)));
        firstSeatOnly = seatsBy -> new BrowserTurns(charge, holders, events, properties, clock, screens, seatsBy);
        turns = firstSeatOnly.apply(allocator);
        seats = new BrowserTurnSeats(turns);
        approvals = new BrowserQueuedApprovals(turns, seats, null, properties, clock);
        turns.open(USER, 2);
    }


    @Test
    @DisplayName("첫 자리를 다른 일이 쓰고 있으면 새 일에 둘째 자리를 열어 주고, 상한까지 열었으면 기다리게 한다")
    void opensAnotherSeatWhenCrowded() {
        turns = firstSeatOnly.apply(counting(2, new AtomicInteger()));

        assertThat(ask("turn:1", 10L).granted()).isTrue();
        assertThat(turns.seatCount(USER)).as("빈 자리가 있으면 더 열지 않는다").isEqualTo(1);
        assertThat(ask("turn:2", 20L).granted()).isTrue();
        assertThat(ask("turn:3", 30L).granted()).isFalse();

        assertThat(seatOf("turn:1")).isEqualTo(1);
        assertThat(seatOf("turn:2")).isEqualTo(2);
        assertThat(turns.seatCount(USER)).isEqualTo(2);
    }


    @Test
    @DisplayName("상한이 하나이면 지금처럼 둘째 일이 첫 자리의 차례를 기다린다")
    void keepsOneSeatWhenTheLimitIsOne() {
        turns = firstSeatOnly.apply(counting(1, new AtomicInteger()));

        ask("turn:1", 10L);
        assertThat(ask("turn:2", 20L).granted()).isFalse();
        assertThat(turns.seatCount(USER)).isEqualTo(1);

        finish("turn:1");
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:2"));
    }


    @Test
    @DisplayName("서버 전체가 차서 기다리던 일은 자리가 나면 줄을 점검할 때 먼저 기다린 순서로 새 자리를 받는다")
    void opensForTheOldestWaiterWhenRoomAppears() {
        AtomicInteger running = new AtomicInteger(SERVER_MAX);
        turns = firstSeatOnly.apply(counting(2, running));
        ask("turn:1", 10L);
        turns.request(USER, "subtask:2", null, true);
        clock.advance(Duration.ofSeconds(1));
        turns.request(USER, "subtask:3", null, true);
        assertThat(turns.seatCount(USER)).isEqualTo(1);

        running.set(1);
        turns.refresh(USER);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
        assertThat(seatOf("subtask:2")).isEqualTo(2);
        assertThat(turns.usable(USER, "subtask:3")).isFalse();
    }


    @Test
    @DisplayName("차례를 쥔 일이 없어도 사람이 첫 브라우저의 화면을 쥐고 있으면 새 일은 둘째 자리를 받는다")
    void opensAnotherSeatWhenOnlyAPersonHoldsTheFirst() {
        turns = firstSeatOnly.apply(counting(2, new AtomicInteger()));
        HumanCharge first = new HumanCharge(true, false, clock.instant(), null, Set.of(new HumanCard("turn:9", 90L)));
        when(charge.known(USER)).thenReturn(Optional.of(first));
        when(charge.read(USER)).thenReturn(first);
        // 자리를 연 뒤 다시 읽으면 자리마다의 판정이 나온다
        Mockito.doAnswer(call -> {
            handTo("turn:9", 90L);
            return null;
        }).when(charge).refresh(USER);

        assertThat(ask("turn:2", 20L).granted()).isTrue();
        assertThat(seatOf("turn:2")).isEqualTo(2);
    }


    @Test
    @DisplayName("한 사람의 일 여덟이 같은 때 청해도 상한만큼만 자리를 열고 그만큼만 차례를 받는다")
    void concurrentRequestsNeverOpenPastTheLimit() throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        // 둘이 같은 때 세고 둘 다 남았다고 보는 순간을 만든다
        turns = firstSeatOnly.apply(counting(2, () -> {
            meet(together);
            return 1L;
        }));
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger received = new AtomicInteger();
        List<Thread> threads = IntStream.range(0, 8).mapToObj(index -> Thread.ofVirtual().start(() -> {
            await(start);
            if (ask("turn:" + index, 100L + index).granted()) {
                received.incrementAndGet();
            }
        })).toList();

        start.countDown();
        for (Thread thread : threads) {
            assertThat(thread.join(Duration.ofSeconds(20))).isTrue();
        }

        assertThat(turns.seatCount(USER)).isEqualTo(2);
        assertThat(IntStream.range(0, 8).filter(index -> turns.usable(USER, "turn:" + index)).count()).isEqualTo(2);
        assertThat(received.get()).isLessThanOrEqualTo(2);
    }


    @Test
    @DisplayName("어느 자리도 받지 않은 일의 카드는 첫 자리를 쓰는 것으로 본다")
    void unknownWorkUsesTheFirstSeat() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);

        assertThat(turns.usesSeat(USER, "turn:99", 1)).isTrue();
        assertThat(turns.usesSeat(USER, "turn:99", 2)).isFalse();
        assertThat(turns.seat(new BrowserKey(USER, "turn:99"))).isEqualTo(new BrowserSeat(USER, 1));
    }


    @Test
    @DisplayName("자리를 받은 일은 한 번만 적고, 승인한 실행은 그 승인을 낸 일로, 이어 가는 답은 새 이름으로 적는다")
    void recordsTheOwnerOnceUntilItChanges() {
        ask("turn:1", 10L);
        ask("turn:1", 10L);
        verify(allocator).received(new BrowserSeat(USER, 1), "turn:1", clock.instant());

        seats.release(USER, "turn:1");
        when(holders.approvalOrigin(USER, "action:a")).thenReturn(Optional.of("turn:1"));
        approvals.enter(USER, "action:a", () -> true, () -> {
        });
        verify(allocator, never()).received(any(), eq("action:a"), any());

        turns.handOver(USER, "turn:1", "turn:9");
        assertThat(ask("turn:9", 10L).granted()).isTrue();
        verify(allocator).received(eq(new BrowserSeat(USER, 1)), eq("turn:9"), any());
    }


    @Test
    @DisplayName("서버가 다시 떠도 둘째 브라우저를 쓰던 일은 둘째 브라우저로 돌아오고, 새 일은 빈 첫 자리를 받는다")
    void worksReturnToTheirSeatsAfterRestart() {
        when(allocator.lastReceived()).thenReturn(Map.of(new BrowserSeat(USER, 2), "turn:2"));
        turns = firstSeatOnly.apply(allocator);
        turns.afterSingletonsInstantiated();

        assertThat(turns.seat(new BrowserKey(USER, "turn:2"))).isEqualTo(new BrowserSeat(USER, 2));
        assertThat(ask("turn:3", 30L).granted()).isTrue();
        assertThat(seatOf("turn:3")).isEqualTo(1);
        assertThat(ask("turn:2", 20L).granted()).isTrue();
        assertThat(seatOf("turn:2")).isEqualTo(2);
    }


    @Test
    @DisplayName("상한을 하나로 되돌리면 둘째 브라우저는 쓰던 일만 이어 쓰고, 새 일은 비어 있어도 받지 못해 첫 자리를 기다린다")
    void loweredLimitKeepsOnlyTheFormerWork() {
        when(allocator.limit()).thenReturn(1);
        when(allocator.lastReceived()).thenReturn(Map.of(new BrowserSeat(USER, 2), "turn:2"));
        turns = firstSeatOnly.apply(allocator);
        turns.afterSingletonsInstantiated();

        assertThat(ask("turn:3", 30L).granted()).isTrue();
        assertThat(ask("turn:4", 40L).granted()).isFalse();
        turns.refresh(USER);
        assertThat(turns.usable(USER, "turn:4")).isFalse();
        assertThat(ask("turn:2", 20L).granted()).isTrue();
        assertThat(seatOf("turn:2")).isEqualTo(2);
    }


    @Test
    @DisplayName("자리가 하나면 어느 일도 자리를 잃지 않고, 둘이면 다른 일에 자리를 내준 일만 잃은 것으로 본다")
    void knowsWhichWorkLostItsSeat() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        finish("turn:1");
        ask("turn:3", 30L);

        assertThat(turns.lostSeat(new BrowserKey(USER, "turn:1"))).isTrue();
        assertThat(turns.lostSeat(new BrowserKey(USER, "turn:2"))).isFalse();

        turns = firstSeatOnly.apply(allocator);
        ask("turn:1", 10L);
        assertThat(turns.lostSeat(new BrowserKey(USER, "turn:9"))).isFalse();
    }


    private static BrowserSeats counting(int perUser, AtomicInteger running) {
        return counting(perUser, running::longValue);
    }


    /** 켜진 브라우저의 수를 정해 둔 실제 배정기다. */
    private static BrowserSeats counting(int perUser, Supplier<Long> running) {
        UserBrowserRepository browsers = mock(UserBrowserRepository.class);
        when(browsers.countRunningOfFamily(any(), any())).thenAnswer(call -> running.get());
        BrowserProperties server = mock(BrowserProperties.class);
        when(server.maxRunning()).thenReturn(SERVER_MAX);
        return new BrowserSeats(browsers, LiveProperties.fixed(BrowserSeatProperties.class, new BrowserSeatProperties(perUser)),
            LiveProperties.fixed(BrowserProperties.class, server), mock(TransactionTemplate.class));
    }


    /** 다른 하나가 올 때까지 잠깐 기다린다. 혼자이면 그냥 지나간다. */
    private static void meet(CyclicBarrier together) {
        try {
            together.await(200, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | TimeoutException ex) {
            together.reset();
        }
    }


    @Test
    @DisplayName("두 일이 함께 청하면 서로 다른 자리를 받고, 셋째 일은 기다린다")
    void givesEachWorkItsOwnSeat() {
        assertThat(ask("turn:1", 10L).granted()).isTrue();
        assertThat(ask("turn:2", 20L).granted()).isTrue();

        assertThat(ask("turn:3", 30L).granted()).isFalse();
        assertThat(turns.usable(USER, "turn:1")).isTrue();
        assertThat(turns.usable(USER, "turn:2")).isTrue();
    }


    @ParameterizedTest(name = "{0} 이 먼저 끝남")
    @ValueSource(strings = {"turn:1", "turn:2"})
    @DisplayName("두 자리 가운데 어느 쪽이 먼저 비든 가장 오래 기다린 일이 받는다")
    void oldestWaiterTakesWhicheverSeatFreesFirst(String first) {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        ask("turn:3", 30L);
        clock.advance(Duration.ofSeconds(10));
        ask("turn:4", 40L);

        finish(first);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:3"));
        assertThat(turns.usable(USER, "turn:4")).isFalse();
    }


    @Test
    @DisplayName("한 줄에서 기다리던 일보다 다른 줄에서 더 오래 기다린 일이 있으면 그 일이 먼저 받는다")
    void olderWaiterInAnotherLineGoesFirst() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        ask("turn:3", 30L);
        clock.advance(Duration.ofSeconds(10));
        // 첫 자리가 확인을 기다리면 그 뒤에 온 새 일은 둘째 자리의 줄에 선다
        seats.release(USER, "turn:1");
        ask("turn:4", 40L);

        finish("turn:2");

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:3"));
        assertThat(turns.usable(USER, "turn:4")).isFalse();
    }


    @Test
    @DisplayName("한 자리가 확인 카드를 기다려도 다른 자리는 막히지 않고, 카드를 낸 일은 자기 자리로 돌아온다")
    void heldSeatDoesNotBlockTheOther() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        seats.release(USER, "turn:1");
        ask("turn:3", 30L);

        finish("turn:2");

        assertThat(turns.usable(USER, "turn:3")).isTrue();
        assertThat(turns.usable(USER, "turn:1")).isFalse();
        assertThat(ask("turn:1", 10L).granted()).isTrue();
        assertThat(turns.usable(USER, "turn:3")).isTrue();
        assertThat(seatOf("turn:1")).isEqualTo(1);
        assertThat(seatOf("turn:3")).isEqualTo(2);
    }


    @Test
    @DisplayName("카드를 마친 일은 다른 자리가 비어 있어도 옮기지 않고 자기 자리에서 이어 간다")
    void continuedWorkStaysInItsSeat() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        finish("turn:1");
        assertThat(seatOf("turn:2")).isEqualTo(2);
        seats.release(USER, "turn:2");

        turns.handOver(USER, "turn:2", "turn:9");

        assertThat(ask("turn:9", 20L).granted()).isTrue();
        assertThat(seatOf("turn:9")).isEqualTo(2);
    }


    @Test
    @DisplayName("승인한 실행은 다른 자리가 비어 있어도 그 승인을 낸 일의 자리에서 돈다")
    void approvalRunsInTheSeatOfItsWork() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        finish("turn:1");
        seats.release(USER, "turn:2");
        when(holders.approvalOrigin(USER, "action:a")).thenReturn(Optional.of("turn:2"));

        Optional<Integer> seat = approvals.enter(USER, "action:a", () -> seatOf("action:a"), () -> {
        });

        assertThat(seat).contains(2);
    }


    @Test
    @DisplayName("같은 대화의 새 답은 앞 답이 카드로 맡아 둔 자리의 화면을 이어 쓴다")
    void sameConversationContinuesOnTheHeldSeat() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        finish("turn:1");
        seats.release(USER, "turn:2");

        assertThat(ask("turn:5", 20L).granted()).isTrue();
        assertThat(seatOf("turn:5")).isEqualTo(2);
    }


    @Test
    @DisplayName("기다리던 하위 작업을 다른 자리로 옮겨도 멈췄다 이어 간다는 표시가 남는다")
    void movedSubtaskKeepsItsMarks() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        turns.request(USER, "subtask:3", 30L, true);

        finish("turn:2");

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:3"));
        assertThat(turns.takeBlocked(USER, "subtask:3")).isTrue();
    }


    @Test
    @DisplayName("많은 일이 두 자리를 동시에 청하고 끝내도 한 일이 두 줄에 서거나 두 자리를 받지 않고, 기다린 일은 빠짐없이 한 번씩 받는다")
    void concurrentMovesNeverDuplicateAWork() throws Exception {
        int works = 40;
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        AtomicInteger duplicated = new AtomicInteger();
        Set<String> done = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = IntStream.range(0, works).mapToObj(index -> Thread.ofVirtual().start(() -> {
            String key = "turn:" + (100 + index);
            await(start);
            if (!turns.await(USER, key, 100L + index, Duration.ofSeconds(30)).granted() || !ask(key, 100L + index).granted()) {
                return;
            }
            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
            if (linesOf(key) != 1) {
                duplicated.incrementAndGet();
            }
            done.add(key);
            inside.decrementAndGet();
            finish(key);
        })).toList();

        start.countDown();
        for (Thread thread : threads) {
            assertThat(thread.join(Duration.ofSeconds(40))).isTrue();
        }

        assertThat(done).hasSize(works);
        assertThat(duplicated).hasValue(0);
        assertThat(most.get()).isLessThanOrEqualTo(2);
    }


    @Test
    @DisplayName("한 자리를 사람이 카드로 넘겨받아도 다른 자리의 일은 계속 쓰고, 기다리던 일은 다른 자리가 비면 받는다")
    void humanOnOneSeatDoesNotBlockTheOther() {
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        ask("turn:3", 30L);
        handTo("turn:1", 10L);
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:1")).isFalse();
        assertThat(ask("turn:2", 20L).granted()).as("둘째 자리의 일").isTrue();
        finish("turn:2");
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:3"));
        assertThat(seatOf("turn:3")).isEqualTo(2);

        when(charge.read(USER)).thenReturn(HumanCharge.NOBODY);
        when(charge.known(USER)).thenReturn(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        assertThat(ask("turn:1", 10L).granted()).as("카드를 마친 일").isTrue();
        assertThat(seatOf("turn:1")).isEqualTo(1);
    }


    @Test
    @DisplayName("사람이 쥔 자리 때문에 막힌 새 일은 비어 있는 다른 자리를 바로 받는다")
    void newWorkSkipsTheSeatHeldByHuman() {
        ask("turn:1", 10L);
        handTo("turn:1", 10L);
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);

        assertThat(ask("turn:2", 20L).granted()).isTrue();
        assertThat(seatOf("turn:2")).isEqualTo(2);
    }


    /** 첫 자리의 화면을 그 일의 카드로 사람이 넘겨받았다. */
    private void handTo(String key, Long conversationId) {
        Set<HumanCard> cards = Set.of(new HumanCard(key, conversationId));
        HumanCharge first = new HumanCharge(true, false, clock.instant(), null, cards);
        HumanCharge read = new HumanCharge(true, false, clock.instant(), null, cards, Map.of(1, first, 2, HumanCharge.NOBODY));
        when(charge.read(USER)).thenReturn(read);
        when(charge.known(USER)).thenReturn(Optional.of(read));
    }


    @Test
    @DisplayName("오래 답하지 않아 자리를 내준 일은 돌아올 때 자기 자리가 없는 일로 보고 화면이 바뀌었는지 모든 자리에서 확인한다")
    void workThatLostItsSeatChecksEveryScreen() {
        when(screens.passHeld(new BrowserSeat(USER, 1), clock.instant().plus(Duration.ofMinutes(31)))).thenReturn(true);
        Instant prepared = clock.instant();
        ask("turn:1", 10L);
        ask("turn:2", 20L);
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        ask("turn:3", 30L);

        clock.advance(Duration.ofMinutes(31));
        turns.refresh(USER);
        assertThat(seatOf("turn:3")).isEqualTo(1);
        turns.resumeNote(new BrowserKey(USER, "turn:1"), prepared);
        turns.resumeNote(new BrowserKey(USER, "turn:2"), prepared);

        verify(screens).resumeNote(USER, Optional.empty(), prepared);
        verify(screens).resumeNote(USER, Optional.of(new BrowserSeat(USER, 2)), prepared);
    }


    private BrowserTurnAnswer ask(String key, Long conversationId) {
        return turns.request(USER, key, conversationId, false);
    }


    private void finish(String key) {
        states.put(key, HolderState.GONE);
        turns.refresh(USER);
    }


    private int seatOf(String key) {
        return turns.lines(USER, 0, lines -> lines.all().indexOf(lines.of(key)) + 1);
    }


    private long linesOf(String key) {
        return turns.lines(USER, 0L, lines -> lines.all().stream().filter(line -> line.inLine(key)).count());
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }
}
