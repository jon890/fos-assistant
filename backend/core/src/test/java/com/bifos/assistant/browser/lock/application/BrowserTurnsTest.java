package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.browser.lock.application.dto.BrowserHeldBy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class BrowserTurnsTest {

    private static final Long USER = 7L;
    private static final BrowserSeat SEAT = new BrowserSeat(USER, 1);
    private final TestClock clock = new TestClock();
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    /** 지금 사람 차지다. 비어 있으면 읽지 못한 것이다. */
    private final AtomicReference<Optional<HumanCharge>> human = new AtomicReference<>(Optional.of(HumanCharge.NOBODY));
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final List<BrowserTurnGranted> granted = new CopyOnWriteArrayList<>();
    private final BrowserScreenLifecycle screens = mock(BrowserScreenLifecycle.class);
    /** 차례를 준 사건을 받은 쪽이 하는 일이다. 잠금 밖에서 돈다. */
    private final AtomicReference<Consumer<BrowserTurnGranted>> onGranted = new AtomicReference<>(event -> {
    });
    private final BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
    private BrowserTurns turns;
    private BrowserTurnSeats seats;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-05T00:00:00Z"));
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> states.getOrDefault(call.getArgument(1), HolderState.ACTIVE));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        Mockito.doAnswer(call -> {
            granted.add(call.getArgument(0));
            onGranted.get().accept(call.getArgument(0));
            return null;
        }).when(events).publishEvent(any(Object.class));
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        when(charge.known(anyLong())).thenAnswer(call -> human.get());
        when(charge.read(anyLong())).thenAnswer(call -> human.get().orElseThrow());
        turns = new BrowserTurns(charge, holders, events, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, screens, mock(BrowserSeats.class));
        seats = new BrowserTurnSeats(turns);
    }


    @Test
    @DisplayName("앞 입력을 기다리는 동안 차례 줄을 놓고 기다린 뒤 차례가 사라졌으면 조작하지 않는다")
    void rechecksGrantOutsideLine() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Mockito.doAnswer(call -> {
            checking.countDown();
            assertThat(release.await(2, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(screens).awaitInputs(SEAT);
        var requested = CompletableFuture.supplyAsync(() -> turns.request(USER, "turn:1", null, false));
        try {
            assertThat(checking.await(2, TimeUnit.SECONDS)).isTrue();
            seats.release(USER, "turn:1");
        } finally {
            release.countDown();
        }
        assertThatThrownBy(requested::join).hasCauseInstanceOf(ApiException.class);
        Mockito.verify(screens, Mockito.never()).pass(SEAT, clock.instant());
    }


    @Test
    @DisplayName("앞 입력의 확인이 없으면 비서와 승인 실행 모두 인계를 시작하지 않는다")
    void refusesTurnAndApprovalOnFailedDrain() {
        Mockito.doThrow(new ApiException(ErrorCode.BROWSER_START_FAILED, "unavailable")).when(screens).awaitInputs(SEAT);
        assertThatThrownBy(() -> turns.request(USER, "turn:1", null, false)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> turns.approvalGranted(USER, "turn:1")).isInstanceOf(ApiException.class);
        Mockito.verify(screens, Mockito.never()).pass(SEAT, clock.instant());
    }


    @Test
    @DisplayName("새 차례에만 인계 시각을 기록하고 같은 대화가 맡긴 자리를 돌려받으면 보존한다")
    void recordsOnlyNewGrant() {
        turns.request(USER, "turn:1", 10L, false);
        Mockito.verify(screens).pass(SEAT, clock.instant());
        seats.release(USER, "turn:1");
        clock.advance(Duration.ofMinutes(1));
        assertThat(turns.request(USER, "turn:2", 10L, false).granted()).isTrue();
        Mockito.verify(screens, Mockito.never()).pass(SEAT, clock.instant());
    }


    @Test
    @DisplayName("사람 차지를 읽지 못한 동안 확인 자리를 지키고 실제로 끝나면 창을 닫은 뒤 다음 차례를 준다")
    void keepsUnknownSeatAndClosesBeforeGrant() {
        turns.request(USER, "turn:1", 10L, false);
        seats.release(USER, "turn:1");
        turns.request(USER, "turn:2", 20L, false);
        states.put("turn:1", HolderState.GONE);
        human.set(Optional.empty());
        turns.refresh(USER);
        assertThat(turns.known(USER, "turn:1")).isTrue();
        Mockito.verify(screens, Mockito.never()).trim(SEAT, true);
        human.set(Optional.of(HumanCharge.NOBODY));
        Mockito.doAnswer(call -> {
            assertThat(granted).isEmpty();
            assertThat(turns.holder(USER)).isEmpty();
            return null;
        }).when(screens).trim(SEAT, true);
        turns.refresh(USER);
        Mockito.verify(screens).trim(SEAT, true);
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:2"));
    }


    @Test
    @DisplayName("사람이 카드로 쥔 동안 끝난 일의 창은 다음 작업에 남긴다")
    void keepsWindowsForNextWorkAfterHandoff() {
        turns.request(USER, "turn:1", 10L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);
        Mockito.verify(screens, Mockito.never()).trim(SEAT, true);
        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        Mockito.verify(screens, Mockito.never()).trim(SEAT, true);
    }


    @Test
    @DisplayName("창을 닫는 중 새 정리가 예약되면 다음 훑기까지 기다리지 않고 정리한 뒤 차례를 준다")
    void drainsPendingCleanupBeforeGrant() {
        turns.request(USER, "turn:1", 10L, false);
        turns.request(USER, "turn:2", 20L, false);
        states.put("turn:1", HolderState.GONE);
        Mockito.doAnswer(call -> {
            turns.change(USER, "turn:1", line -> line.cleanupPending = true);
            assertThat(granted).isEmpty();
            return null;
        }).doAnswer(call -> {
            assertThat(granted).isEmpty();
            return null;
        }).when(screens).trim(SEAT, true);
        turns.refresh(USER);
        Mockito.verify(screens, Mockito.times(2)).trim(SEAT, true);
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:2"));
    }


    @Test
    @DisplayName("끝난 일의 창을 정리하지 못해도 다음 일에 차례를 준 사건을 낸다")
    void announcesGrantWhenCleanupFails() {
        turns.request(USER, "turn:1", 10L, false);
        turns.request(USER, "turn:2", 20L, false);
        states.put("turn:1", HolderState.GONE);
        Mockito.doThrow(new IllegalStateException("container lookup failed")).when(screens).trim(SEAT, true);

        assertThatCode(() -> turns.refresh(USER)).doesNotThrowAnyException();

        assertThat(turns.holder(USER)).contains("turn:2");
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "turn:2"));
    }


    @Test
    @DisplayName("원격 입력 뒤 30분이 지나기 전에는 확인 자리를 넘기지 않는다")
    void countsFromLastInput() {
        turns.request(USER, "turn:1", 10L, false);
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        clock.advance(Duration.ofMinutes(27));
        turns.humanInput(new BrowserSeat(USER, 1));
        clock.advance(Duration.ofMinutes(29));
        turns.request(USER, "turn:2", 20L, false);
        turns.refresh(USER);
        Mockito.verify(screens, Mockito.never()).trim(SEAT, true);
        clock.advance(Duration.ofMinutes(1));
        when(screens.passHeld(SEAT, clock.instant())).thenReturn(true);
        turns.refresh(USER);
        Mockito.verify(screens).trim(SEAT, true);
        assertThat(turns.usable(USER, "turn:2")).isTrue();
    }


    @Test
    @DisplayName("카드와 질문을 함께 띄운 뒤 카드의 사람 차지만 끝나면, 3분이 지나도 답할 때까지 자리를 지키고 답하면 그 대화가 이어받는다")
    void keepsSeatForQuestionAfterCardChargeEnds() {
        turns.request(USER, "turn:1", 10L, false);
        human.set(Optional.of(card("turn:1", 10L)));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.HOLDING);
        turns.refresh(USER);

        clock.advance(Duration.ofMinutes(4));
        turns.refresh(USER);

        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.HELD);
        assertThat(turns.request(USER, "turn:3", 10L, false).granted()).isTrue();
    }


    @Test
    @DisplayName("카드의 사람 차지가 끝난 뒤 지키던 자리는 질문이 닫히면 기다리던 다른 일에 넘긴다")
    void passesSeatWhenQuestionClosesAfterCardCharge() {
        turns.request(USER, "turn:1", 10L, false);
        human.set(Optional.of(card("turn:1", 10L)));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.HOLDING);
        turns.refresh(USER);
        turns.refresh(USER);
        turns.request(USER, "turn:2", 20L, false);
        assertThat(turns.usable(USER, "turn:2")).isFalse();

        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:2")).isTrue();
    }


    @Test
    @DisplayName("카드와 질문을 함께 띄운 뒤 질문만 먼저 닫히면 카드가 끝날 때까지만 자리를 지키고, 카드의 사람 차지가 끝나면 다른 일에 바로 넘긴다")
    void releasesSeatWhenQuestionClosedBeforeCardCharge() {
        turns.request(USER, "turn:1", 10L, false);
        human.set(Optional.of(card("turn:1", 10L)));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        turns.request(USER, "turn:2", 20L, false);
        clock.advance(Duration.ofMinutes(4));
        turns.refresh(USER);
        assertThat(turns.usable(USER, "turn:2")).as("카드를 사람이 쓰는 동안").isFalse();

        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.PARKED);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:2")).as("닫힌 질문 때문에 쥐지 않는다").isTrue();
    }


    @Test
    @DisplayName("카드의 사람 차지가 끝난 뒤 질문에 답하지 않아도 자리를 끝없이 쥐지 않고, 카드를 띄운 지 30분이 지나면 기다리던 일에 넘긴다")
    void passesUnansweredSeatAfterCardChargeAtLimit() {
        turns.request(USER, "turn:1", 10L, false);
        human.set(Optional.of(card("turn:1", 10L)));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.HOLDING);
        turns.refresh(USER);
        turns.refresh(USER);
        clock.advance(Duration.ofMinutes(28));
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.HELD);

        clock.advance(Duration.ofMinutes(2));
        when(screens.passHeld(SEAT, clock.instant())).thenReturn(true);
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:2")).isTrue();
    }


    @Test
    @DisplayName("카드를 마치고 40분 이어 간 일이 새로 물으면 앞 카드가 아니라 물은 때부터 30분을 세어 자리를 지킨다")
    void countsNewQuestionFromWhenAskedAfterLongWork() {
        turns.request(USER, "turn:1", 10L, false);
        human.set(Optional.of(card("turn:1", 10L)));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.ACTIVE);
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:1", 10L, false).granted()).as("카드를 마치고 이어 간다").isTrue();
        clock.advance(Duration.ofMinutes(40));

        states.put("turn:1", HolderState.HOLDING);
        turns.refresh(USER);
        turns.request(USER, "turn:2", 20L, false);
        turns.refresh(USER);
        Mockito.verify(screens, Mockito.never()).passHeld(any(), any());
        assertThat(turns.usable(USER, "turn:2")).as("묻자마자").isFalse();

        // 앞에서 기다리던 일은 5분 뒤 포기한다. 상한 직전에 새로 청한 일로 본다
        clock.advance(Duration.ofMinutes(28));
        assertThat(turns.request(USER, "turn:3", 30L, false).reason()).as("물은 지 28분 뒤").isEqualTo(BrowserTurnReason.HELD);
        clock.advance(Duration.ofMinutes(2));
        when(screens.passHeld(SEAT, clock.instant())).thenReturn(true);
        turns.refresh(USER);
        assertThat(turns.usable(USER, "turn:3")).as("물은 지 30분 뒤").isTrue();
    }


    @Test
    @DisplayName("승인 대기 중인 대화 번호를 돌려주고 5분을 기다린 다른 일은 차례를 포기한다")
    void givesUpAfterFiveMinutesHeld() {
        turns.request(USER, "turn:1", 10L, false);
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        var held = turns.request(USER, "turn:2", 20L, false);
        assertThat(held.reason()).isEqualTo(BrowserTurnReason.HELD);
        assertThat(held.conversationId()).isEqualTo(10L);
        clock.advance(Duration.ofMinutes(5));
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.GAVE_UP);
        assertThat(turns.holder(USER)).isEmpty();
    }


    @Test
    @DisplayName("붙잡힌 자리 때문에 기다리는 열쇠만 붙잡은 대화 번호를 읽고, 읽어도 줄의 순서와 5분 시계가 바뀌지 않는다")
    void readsHeldByWithoutChangingLine() {
        turns.request(USER, "turn:1", 10L, false);
        assertThat(seats.heldBy(USER, "subtask:2")).isEmpty();
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        turns.request(USER, "subtask:2", 20L, true);

        assertThat(seats.heldBy(USER, "subtask:2")).contains(new BrowserHeldBy(10L));
        // 붙잡은 일 자신과 같은 대화의 새 turn 은 기다리지 않는다
        assertThat(seats.heldBy(USER, "turn:1")).isEmpty();
        assertThat(seats.heldBy(USER, "turn:9")).contains(new BrowserHeldBy(10L));
        assertThat(turns.ahead(USER, "turn:9")).isEmpty();

        clock.advance(Duration.ofMinutes(5));
        // 읽기만으로는 5분을 세지 않는다. 다시 청하지 않은 열쇠는 포기하지 않는다
        assertThat(seats.heldBy(USER, "subtask:2")).contains(new BrowserHeldBy(10L));
        assertThat(seats.gaveUp(USER, "subtask:2")).isFalse();
    }


    @Test
    @DisplayName("다른 일이 차례를 쥐고 쓰는 중이면 기다리는 열쇠에 붙잡은 대화가 없다")
    void noHeldByWhileOtherWorks() {
        turns.request(USER, "turn:1", 10L, false);
        turns.request(USER, "subtask:2", 20L, true);

        assertThat(seats.heldBy(USER, "subtask:2")).isEmpty();
    }


    @Test
    @DisplayName("28분에 청한 일은 원격 화면이 열려 있으면 기다리고 닫힌 뒤 30분 지난 자리를 받는다")
    void passesExpiredSeatAfterRemoteScreenCloses() {
        turns.request(USER, "turn:1", 10L, false);
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        clock.advance(Duration.ofMinutes(28));
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.HELD);
        clock.advance(Duration.ofMinutes(2));
        when(screens.remoteOpen(SEAT)).thenReturn(true);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).isEmpty();
        when(screens.remoteOpen(SEAT)).thenReturn(false);
        when(screens.passHeld(SEAT, clock.instant())).thenReturn(true);
        turns.refresh(USER);
        assertThat(turns.usable(USER, "turn:2")).isTrue();
        Mockito.verify(screens).passHeld(SEAT, clock.instant());
    }


    @Test
    @DisplayName("먼저 청한 쪽이 브라우저를 쓰고 나중에 청한 쪽은 앞에 선 수와 함께 기다린다")
    void firstComeFirstServed() {
        assertThat(turns.request(USER, "subtask:1", null, true)).isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(turns.request(USER, "subtask:2", null, true)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
        assertThat(turns.request(USER, "turn:9", null, false)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 2));
        assertThat(turns.blocked(USER, "subtask:2")).isTrue();
        assertThat(turns.blocked(USER, "turn:9")).isFalse();
        assertThat(turns.request(USER, "subtask:1", null, true).granted()).isTrue();
    }


    @Test
    @DisplayName("일회성 주문 조회 뒤 차례를 맡겨 두지 않아 다른 대화가 바로 브라우저를 쓴다")
    void releasesOneOffLookupWithoutReservingItsTurn() {
        human.set(Optional.of(new HumanCharge(true, false, clock.instant(), null, Set.of(new HumanCard("turn:9", 99L)))));
        assertThat(turns.request(USER, "retirement:1", 10L, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(turns.known(USER, "retirement:1")).isTrue();

        seats.releaseLookup(USER, "retirement:1");
        assertThat(turns.known(USER, "retirement:1")).isFalse();
        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);

        assertThat(granted).noneMatch(event -> event.holderKey().equals("retirement:1"));
        assertThat(turns.request(USER, "retirement:2", 20L, false).granted()).isTrue();
    }


    @Test
    @DisplayName("끝난 일회성 조회는 다음 대화를 먼저 맡기지 않는다")
    void releasesUsedLookupBeforeGrantingNextTurn() {
        assertThat(turns.request(USER, "retirement:1", 10L, false).granted()).isTrue();

        seats.releaseLookup(USER, "retirement:1");

        assertThat(turns.request(USER, "retirement:2", 20L, false).granted()).isTrue();
    }


    @Test
    @DisplayName("쥔 쪽이 끝나면 줄 맨 앞에 차례가 넘어가고 사건이 나며 막힘 기록은 그 열쇠가 쓸 때 지워진다")
    void releaseGrantsNext() {
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "subtask:2", null, true);
        states.put("subtask:1", HolderState.GONE);

        turns.refresh(USER);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.blocked(USER, "subtask:2")).isTrue();
        assertThat(turns.request(USER, "subtask:2", null, true).granted()).isTrue();
        assertThat(turns.blocked(USER, "subtask:2")).isFalse();
    }


    @Test
    @DisplayName("카드를 닫고 이어 가는 turn 이 생기기 전에 줄을 다시 봐도 붙잡은 자리는 기다리던 일에 넘기지 않고 이어 가는 turn 이 물려받는다")
    void heldTurnSurvivesRefreshUntilHandOver() {
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "subtask:2", null, true);
        turns.hold(USER, "turn:1");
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
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "subtask:2", null, true);
        BrowserTurnHold hold = turns.hold(USER, "turn:1").orElseThrow();
        assertThat(turns.hold(USER, "turn:7")).as("줄에 없는 열쇠는 표를 주지 않는다").isEmpty();
        states.put("turn:1", HolderState.GONE);

        turns.release(USER, hold);
        turns.refresh(USER);

        assertThat(turns.known(USER, "turn:1")).isFalse();
        assertThat(turns.known(USER, "turn:7")).as("줄에 없는 열쇠는 붙잡지 않는다").isFalse();
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
    }


    @Test
    @DisplayName("기다리는 줄에 선 turn 의 자리는 이어 가는 turn 이 그대로 이어받는다")
    void continuationKeepsWaitingPlace() {
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "subtask:3", null, true);

        turns.handOver(USER, "turn:1", "turn:5");

        assertThat(turns.ahead(USER, "turn:5")).contains(1);
        assertThat(turns.ahead(USER, "subtask:3")).contains(2);
        assertThat(turns.known(USER, "turn:1")).isFalse();
    }


    @Test
    @DisplayName("이어 가는 답이 앞 답과 같은 열쇠를 쓰면 쥔 자리를 그대로 받고, 그 답이 끝나면 기다리던 일이 3분을 기다리지 않고 바로 받는다")
    void sameKeyContinuationKeepsAndReleasesSeat() {
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "subtask:2", null, true);
        turns.hold(USER, "turn:1").orElseThrow();
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);
        states.put("turn:1", HolderState.ACTIVE);

        turns.handOver(USER, "turn:1", "turn:1");

        turns.refresh(USER);
        assertThat(turns.usable(USER, "turn:1")).isTrue();
        assertThat(granted).isEmpty();
        assertThat(turns.request(USER, "turn:1", null, false).granted()).isTrue();
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
    }


    @Test
    @DisplayName("앞 답과 같은 열쇠로 이어 가도 줄에서 서 있던 자리가 바뀌지 않고, 기다린 시간은 새로 센다")
    void sameKeyContinuationKeepsPlaceInLine() {
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "subtask:3", null, true);
        clock.advance(Duration.ofMinutes(4));

        turns.handOver(USER, "turn:1", "turn:1");

        assertThat(turns.ahead(USER, "turn:1")).contains(1);
        assertThat(turns.ahead(USER, "subtask:3")).contains(2);
        turns.request(USER, "turn:1", null, false);
        assertThat(seats.waitingSince(USER, "turn:1")).contains(clock.instant());
    }


    @Test
    @DisplayName("앞 답이 오래 기다려 포기했어도, 같은 열쇠로 이어 가는 답은 다시 브라우저를 받는다")
    void sameKeyContinuationForgetsGiveUp() {
        turns.request(USER, "turn:1", null, false);
        seats.giveUp(USER, "turn:1");
        assertThat(turns.request(USER, "turn:1", null, false).reason()).isEqualTo(BrowserTurnReason.GAVE_UP);

        turns.handOver(USER, "turn:1", "turn:1");

        assertThat(turns.request(USER, "turn:1", null, false).granted()).isTrue();
    }


    @Test
    @DisplayName("카드를 띄운 turn 이 브라우저 줄에 없으면 이어 가는 turn 에 넘길 자리가 없다")
    void continuationWithoutPlaceDoesNothing() {
        turns.request(USER, "subtask:1", null, true);

        turns.handOver(USER, "turn:1", "turn:5");

        assertThat(turns.known(USER, "turn:5")).isFalse();
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("쓰고 있는 쪽은 시간이 지나도 차례를 지킨다")
    void activeHolderKeepsTurn() {
        turns.request(USER, "turn:9", null, false);
        turns.request(USER, "subtask:2", null, true);

        clock.advance(Duration.ofHours(1));
        turns.refresh(USER);

        assertThat(turns.usable(USER, "turn:9")).isTrue();
        assertThat(granted).isEmpty();
    }


    @Test
    @DisplayName("질문이나 승인을 기다리는 쪽은 차례를 놓는다")
    void questionWaitReleases() {
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "subtask:2", null, true);
        states.put("subtask:1", HolderState.IDLE);

        turns.refresh(USER);

        assertThat(turns.usable(USER, "subtask:2")).isTrue();
        assertThat(turns.known(USER, "subtask:1")).isFalse();
    }


    @Test
    @DisplayName("차례를 받고 5분 안에 시작하지 못한 하위 작업은 놓고 줄 맨 앞에 다시 선다")
    void unstartedSubtaskRequeuesFront() {
        turns.request(USER, "turn:9", null, false);
        turns.request(USER, "subtask:2", null, true);
        turns.request(USER, "subtask:3", null, true);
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
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "turn:9", null, false);
        turns.request(USER, "subtask:3", null, true);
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
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "turn:9", null, false);
        turns.request(USER, "subtask:3", null, true);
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
        turns.request(USER, "subtask:1", null, true);
        assertThat(turns.await(USER, "turn:9", null, Duration.ofMillis(50))).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));

        CompletableFuture<BrowserTurnAnswer> waiting = new CompletableFuture<>();
        Thread waiter = new Thread(() -> waiting.complete(turns.await(USER, "turn:9", null, Duration.ofSeconds(5))));
        waiter.start();
        awaitParked(waiter);
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(waiting.get()).isEqualTo(BrowserTurnAnswer.GRANTED);
    }


    @Test
    @DisplayName("차례를 확인한 뒤 기다리기 전에 차례가 넘어오면 상한까지 기다리지 않고 바로 받는다")
    void awaitKeepsSignalBetweenPeekAndWait() throws Exception {
        waitBehindHuman("subtask:1");
        // 기다리는 쪽의 확인이 앞 일에 차례를 주고, 그 사건 안에서 앞 일이 끝나 차례가 넘어온다. 확인은 끝났고 기다리기는 시작하지 않은 때다
        onGranted.set(event -> {
            if ("subtask:1".equals(event.holderKey())) {
                states.put("subtask:1", HolderState.GONE);
                turns.refresh(USER);
            }
        });

        assertThat(awaitWithoutParking("turn:9")).isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(granted).extracting(BrowserTurnGranted::holderKey).containsExactly("subtask:1", "turn:9");
    }


    @Test
    @DisplayName("사람 차지를 읽은 뒤 줄을 잠그기 전에 사람의 카드가 끝나면 옛 답으로 기다리지 않고 다시 확인해 차례를 받는다")
    void awaitKeepsSignalBetweenChargeReadAndPeek() throws Exception {
        human.set(Optional.of(card("turn:9")));
        when(charge.known(USER)).thenAnswer(call -> {
            Optional<HumanCharge> read = human.get();
            if (read.orElseThrow().human()) {
                human.set(Optional.of(HumanCharge.NOBODY));
                turns.refresh(USER);
            }
            return read;
        });

        assertThat(awaitWithoutParking("turn:9")).isEqualTo(BrowserTurnAnswer.GRANTED);
    }


    @Test
    @DisplayName("기다리기 전에 온 신호가 자기 차례가 아니면 다시 확인한 뒤 상한까지만 기다린다")
    void awaitStillEndsAtLimitAfterUnrelatedSignal() {
        waitBehindHuman("subtask:1");
        onGranted.set(event -> turns.refresh(USER));

        assertThat(turns.await(USER, "turn:9", null, Duration.ofMillis(50))).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
    }


    @Test
    @DisplayName("다른 일이 차례를 청하거나 기다리다 줄 앞에서 기다리던 일에 차례를 주면 그 일이 다음 신호를 기다리지 않고 바로 받는다")
    void grantToOtherWaiterWakesIt() throws Exception {
        List<Function<String, BrowserTurnAnswer>> askers = List.of(key -> turns.request(USER, key, null, false),
            key -> turns.await(USER, key, null, Duration.ZERO));
        for (Function<String, BrowserTurnAnswer> asker : askers) {
            setUp();
            human.set(Optional.of(card("turn:9")));
            CompletableFuture<BrowserTurnAnswer> waiting = new CompletableFuture<>();
            Thread waiter = Thread.ofVirtual().start(() -> waiting.complete(turns.await(USER, "turn:1", null, Duration.ofMinutes(5))));
            try {
                awaitParked(waiter);
                human.set(Optional.of(HumanCharge.NOBODY));

                assertThat(asker.apply("turn:9")).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));

                assertThat(waiting.get(5, TimeUnit.SECONDS)).isEqualTo(BrowserTurnAnswer.GRANTED);
            } finally {
                waiter.interrupt();
            }
        }
    }


    @Test
    @DisplayName("청한 일이 스스로 차례를 받거나 차례가 넘어가지 않으면 기다리는 일을 깨우지 않는다")
    void requestWithoutHandingTurnDoesNotWakeWaiters() {
        turns.request(USER, "turn:1", null, false);
        turns.request(USER, "turn:2", null, false);
        turns.request(USER, "turn:1", null, false);
        turns.await(USER, "turn:3", null, Duration.ZERO);

        assertThat(turns.<Long>lines(USER, -1L, lines -> lines.signals)).isZero();

        List<Function<String, BrowserTurnAnswer>> askers = List.of(key -> turns.request(USER, key, null, true),
            key -> turns.await(USER, key, null, Duration.ZERO));
        for (Function<String, BrowserTurnAnswer> asker : askers) {
            setUp();
            granted.clear();
            waitBehindHuman("subtask:1");

            assertThat(asker.apply("subtask:1")).isEqualTo(BrowserTurnAnswer.GRANTED);

            assertThat(granted).as("줄에 섰던 일이 스스로 다시 확인해 차례를 받았다").containsExactly(new BrowserTurnGranted(USER, "subtask:1"));
            assertThat(turns.<Long>lines(USER, -1L, lines -> lines.signals)).isZero();
        }
    }


    @Test
    @DisplayName("사람 차지를 읽은 뒤 줄을 잠그기 전에 사람의 카드가 끝나고 차례까지 넘어가면 옛 답으로 그 차례를 빼앗지 않는다")
    void staleHumanChargeKeepsJustGrantedTurn() {
        List<Function<String, BrowserTurnAnswer>> askers = List.of(key -> turns.request(USER, key, null, true),
            key -> turns.await(USER, key, null, Duration.ZERO));
        for (Function<String, BrowserTurnAnswer> asker : askers) {
            for (String key : List.of("subtask:1", "turn:9")) {
                setUp();
                granted.clear();
                human.set(Optional.of(card("turn:9")));
                turns.request(USER, "subtask:1", null, true);
                finishCardAfterChargeRead();

                BrowserTurnAnswer answer = asker.apply(key);

                assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:1"));
                assertThat(turns.usable(USER, "subtask:1")).as("%s 가 청해도 받은 차례를 지킨다", key).isTrue();
                assertThat(answer).isEqualTo("subtask:1".equals(key) ? BrowserTurnAnswer.GRANTED : BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
            }
        }
    }


    @Test
    @DisplayName("사람 차지를 읽은 뒤 그 카드가 끝나면 그 사이 놓은 차례를 다음 훑기까지 미루지 않고 기다리던 일에 준다")
    void staleHumanChargeDoesNotDelayNextTurn() {
        human.set(Optional.of(card("turn:9")));
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "subtask:2", null, true);
        finishCardAfterChargeRead();

        seats.giveUp(USER, "subtask:1");

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:1"), new BrowserTurnGranted(USER, "subtask:2"));
    }


    @Test
    @DisplayName("앞 실행을 정리하는 훑기가 사람 차지를 읽고 멈춘 사이 카드가 닫혀 차례가 넘어가면, 늦게 끝난 훑기가 그 차례를 다시 거두지 않는다")
    void lateRefreshKeepsTurnGrantedAfterCardCloses() {
        human.set(Optional.of(card("turn:9")));
        when(charge.lastKnown(USER)).thenAnswer(call -> human.get());
        turns.request(USER, "subtask:1", null, true);
        AtomicBoolean paused = new AtomicBoolean();
        when(screens.remoteOpen(SEAT)).thenAnswer(call -> {
            // 앞 실행의 훑기가 줄을 잠그기 직전이다. 그사이 카드가 닫히고 그 사건의 훑기가 먼저 끝난다
            if (paused.compareAndSet(false, true)) {
                human.set(Optional.of(HumanCharge.NOBODY));
                turns.refresh(USER);
            }
            return false;
        });

        turns.refresh(USER);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:1"));
        assertThat(turns.usable(USER, "subtask:1")).as("이어 가는 스레드가 볼 때까지 받은 차례를 쥔다").isTrue();
    }


    @Test
    @DisplayName("끝난 일의 창을 정리한 뒤 사람 차지를 읽고 멈춘 사이 카드가 닫히면, 다음 훑기를 기다리지 않고 기다리던 하위 작업에 차례를 준다")
    void cleanupGrantsWhenCardClosesAfterChargeRead() {
        turns.request(USER, "turn:9", null, false);
        turns.request(USER, "subtask:1", null, true);
        states.put("turn:9", HolderState.GONE);
        when(charge.lastKnown(USER)).thenAnswer(call -> human.get());
        AtomicBoolean cleaned = new AtomicBoolean();
        Mockito.doAnswer(call -> {
            human.set(Optional.of(card("turn:9")));
            cleaned.set(true);
            return null;
        }).when(screens).trim(SEAT, true);
        when(charge.read(USER)).thenAnswer(call -> {
            HumanCharge read = human.get().orElseThrow();
            if (cleaned.compareAndSet(true, false)) {
                human.set(Optional.of(HumanCharge.NOBODY));
                turns.refresh(USER);
            }
            return read;
        });

        turns.refresh(USER);

        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:1"));
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("사람 차지가 아니라고 읽은 뒤 줄을 잠그기 전에 사람의 카드가 열리면 차례를 주지 않는다")
    void cardOpenedAfterChargeReadHoldsLine() {
        when(charge.known(USER)).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.lastKnown(USER)).thenReturn(Optional.of(card("turn:9")));

        assertThat(turns.request(USER, "turn:1", null, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(turns.await(USER, "turn:2", null, Duration.ZERO).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        turns.enqueueBlocked(USER, "subtask:3");

        assertThat(turns.holder(USER)).isEmpty();
        assertThat(granted).isEmpty();
    }


    @Test
    @DisplayName("브라우저 대기 하위 작업을 다시 세울 때 사람 차지를 줄의 잠금 밖에서 읽는다")
    void enqueueBlockedReadsChargeOutsideLine() {
        Object line = turns.change(USER, "", held -> held.seats);
        List<Boolean> readInsideLock = new CopyOnWriteArrayList<>();
        when(charge.known(USER)).thenAnswer(call -> {
            readInsideLock.add(Thread.holdsLock(line));
            return human.get();
        });

        turns.enqueueBlocked(USER, "subtask:1");

        assertThat(readInsideLock).isNotEmpty().containsOnly(false);
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:1"));
    }


    @Test
    @DisplayName("기다리는 중에 끼어들거나 끼어든 채로 기다리면 지금 답을 바로 주고 끼어들기 표시를 남긴다")
    void awaitReturnsCurrentAnswerOnInterrupt() throws Exception {
        turns.request(USER, "subtask:1", null, true);
        for (boolean before : List.of(false, true)) {
            CompletableFuture<BrowserTurnAnswer> waiting = new CompletableFuture<>();
            CompletableFuture<Boolean> interrupted = new CompletableFuture<>();
            Thread waiter = Thread.ofVirtual().unstarted(() -> {
                if (before) {
                    Thread.currentThread().interrupt();
                }
                waiting.complete(turns.await(USER, "turn:9", null, Duration.ofMinutes(5)));
                interrupted.complete(Thread.currentThread().isInterrupted());
            });
            waiter.start();
            if (!before) {
                awaitParked(waiter);
                waiter.interrupt();
            }

            assertThat(waiting.get(5, TimeUnit.SECONDS)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
            assertThat(interrupted.get(5, TimeUnit.SECONDS)).isTrue();
        }
    }


    @Test
    @DisplayName("가상 스레드가 코어 수보다 많이 기다려도 줄의 잠금을 놓아 다른 가상 스레드가 차례를 넘기고, 사람 차지는 잠금 밖에서 읽는다")
    void virtualWaitersDoNotHoldLine() throws Exception {
        turns.request(USER, "subtask:1", null, true);
        Object line = turns.change(USER, "", held -> held.seats);
        List<Boolean> readInsideLock = new CopyOnWriteArrayList<>();
        when(charge.known(USER)).thenAnswer(call -> {
            readInsideLock.add(Thread.holdsLock(line));
            return human.get();
        });
        CompletableFuture<BrowserTurnAnswer> first = new CompletableFuture<>();
        Thread firstWaiter = Thread.ofVirtual().start(() -> first.complete(turns.await(USER, "turn:0", null, Duration.ofMinutes(5))));
        awaitParked(firstWaiter);
        List<Thread> others = IntStream.rangeClosed(1, Runtime.getRuntime().availableProcessors() * 2)
            .mapToObj(index -> Thread.ofVirtual().start(() -> turns.await(USER, "turn:" + index, null, Duration.ofMinutes(5))))
            .toList();
        try {
            others.forEach(BrowserTurnsTest::awaitParked);
            states.put("subtask:1", HolderState.GONE);
            Thread refresher = Thread.ofVirtual().start(() -> turns.refresh(USER));

            assertThat(refresher.join(Duration.ofSeconds(5))).isTrue();
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(BrowserTurnAnswer.GRANTED);
            assertThat(readInsideLock).isNotEmpty().containsOnly(false);
        } finally {
            others.forEach(Thread::interrupt);
        }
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
        Thread firstThread = new Thread(() -> first.complete(turns.request(USER, "turn:1", null, false)), "first");
        firstThread.start();
        awaitLatch(looked);

        turns.refresh(USER);
        BrowserTurnAnswer second = turns.request(USER, "turn:2", null, false);
        proceed.countDown();

        assertThat(second).isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
    }


    @Test
    @DisplayName("훑기가 끝났다는 답을 받은 사이 같은 열쇠가 이어 가 다시 청하면 그 옛 답으로 차례를 놓지 않는다")
    void staleGoneDoesNotReleaseResumedHolder() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> {
            if ("subtask:1".equals(call.getArgument(1))) {
                asked.countDown();
                awaitLatch(proceed);
                return HolderState.GONE;
            }
            return HolderState.ACTIVE;
        });
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        BrowserTurns paused = new BrowserTurns(charge, holders, mock(ApplicationEventPublisher.class),
            LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, screens, mock(BrowserSeats.class));
        paused.request(USER, "subtask:1", null, true);
        paused.request(USER, "subtask:2", null, true);
        Thread refresher = new Thread(() -> paused.refresh(USER));
        refresher.start();
        awaitLatch(asked);

        assertThat(paused.request(USER, "subtask:1", null, true)).isEqualTo(BrowserTurnAnswer.GRANTED);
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
        turns.request(USER, "subtask:1", null, true);
        turns.request(USER, "subtask:2", null, true);
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.takeBlocked(USER, "subtask:2")).isTrue();
        assertThat(turns.takeBlocked(USER, "subtask:2")).isFalse();
        assertThat(turns.blocked(USER, "subtask:2")).isFalse();
        assertThat(turns.usable(USER, "subtask:2")).isTrue();
    }


    @Test
    @DisplayName("사람이 쥔 동안은 차례를 주지 않고, 청한 일은 앞에 선 수 없이 HUMAN 으로 기다린다")
    void humanChargeHoldsLine() {
        human.set(Optional.of(card("turn:9")));

        assertThat(turns.request(USER, "subtask:2", 3L, true)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));
        assertThat(turns.holder(USER)).isEmpty();
        assertThat(turns.blocked(USER, "subtask:2")).as("하위 작업은 브라우저 대기로 멈춘다").isTrue();

        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
    }


    @Test
    @DisplayName("사람 차지를 읽지 못하면 사람 차지로 보고 차례를 주지 않는다")
    void unreadableChargeHoldsLine() {
        human.set(Optional.empty());

        assertThat(turns.request(USER, "turn:1", 3L, false).granted()).isFalse();
        assertThat(turns.holder(USER)).isEmpty();
    }


    @Test
    @DisplayName("넘기기 카드가 열리면 쥔 일은 맡아 둔 자리로 가고, 그 일의 다음 청하기는 HANDED 다")
    void handedReasonKeepsSeat() {
        turns.request(USER, "turn:1", 3L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);

        assertThat(turns.request(USER, "turn:1", 3L, false)).isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0));
        assertThat(turns.known(USER, "turn:1")).isTrue();
        assertThat(turns.ahead(USER, "turn:1")).contains(0);
    }


    @Test
    @DisplayName("사람 차지가 끝나면 맡아 둔 자리(맡은 순서), 기다리는 일 순서로 차례를 주고, 대화의 답 자리는 같은 대화의 새 turn 이 받는다")
    void reservedSeatsComeFirstAndPassByConversation() {
        turns.request(USER, "turn:1", 3L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        turns.request(USER, "subtask:2", 8L, true);
        assertThat(turns.request(USER, "turn:6", 9L, false).reason()).isEqualTo(BrowserTurnReason.HELD);

        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.IDLE);
        turns.hold(USER, "turn:1");
        turns.refresh(USER);

        assertThat(turns.holder(USER)).as("받을 열쇠가 아직 없는 자리가 쥔 쪽이다").contains("turn:1");
        assertThat(turns.request(USER, "turn:6", 9L, false).reason()).isEqualTo(BrowserTurnReason.OTHER);
        assertThat(turns.request(USER, "turn:7", 3L, false)).as("카드를 마친 글로 열린 같은 대화의 새 turn 이 받는다").isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(turns.holder(USER)).contains("turn:7");
    }


    @Test
    @DisplayName("하위 작업의 맡아 둔 자리는 같은 대화의 새 답이나 다른 하위 작업이 받지 못하고, 그 하위 작업이 다시 청하면 받는다")
    void subtaskSeatIsNotTakenBySameConversation() {
        assertThat(turns.request(USER, "subtask:1", 3L, true).granted()).isTrue();
        human.set(Optional.of(card("subtask:1")));
        states.put("subtask:1", HolderState.HANDED);
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:6", 3L, false).reason()).isEqualTo(BrowserTurnReason.HELD);

        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("subtask:1", HolderState.IDLE);
        turns.hold(USER, "subtask:1");
        turns.refresh(USER);

        assertThat(turns.holder(USER)).contains("subtask:1");
        assertThat(turns.request(USER, "turn:6", 3L, false).reason()).as("같은 대화의 새 답").isEqualTo(BrowserTurnReason.OTHER);
        assertThat(turns.await(USER, "turn:6", 3L, Duration.ofMillis(50)).granted()).as("기다리는 답도 받지 못한다").isFalse();
        assertThat(turns.request(USER, "subtask:2", 3L, true).reason()).as("같은 대화의 다른 하위 작업").isEqualTo(BrowserTurnReason.OTHER);
        assertThat(turns.request(USER, "subtask:1", 3L, true)).as("멈췄던 하위 작업이 다시 청한다").isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(granted).extracting(BrowserTurnGranted::holderKey).doesNotContain("turn:6", "subtask:2");
    }


    @Test
    @DisplayName("받을 열쇠가 resume-hold 안에 오지 않으면 맡아 둔 자리를 놓고 다음 일에 준다")
    void seatLapsesAfterResumeHold() {
        turns.request(USER, "turn:1", 3L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        turns.request(USER, "subtask:2", 8L, true);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.IDLE);
        turns.hold(USER, "turn:1");
        turns.refresh(USER);
        assertThat(turns.holder(USER)).contains("turn:1");

        clock.advance(Duration.ofMinutes(3));
        turns.refresh(USER);

        assertThat(turns.holder(USER)).contains("subtask:2");
    }


    @Test
    @DisplayName("이어 가는 중 표시가 있으면 카드가 닫혀 끝난 것으로 보여도 훑기가 맡아 둔 자리에서 빼지 않는다")
    void resumingMarkSurvivesSweep() {
        turns.request(USER, "subtask:1", 3L, true);
        human.set(Optional.of(card("subtask:1")));
        states.put("subtask:1", HolderState.HANDED);
        turns.refresh(USER);
        turns.request(USER, "subtask:2", 3L, true);

        turns.hold(USER, "subtask:1");
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.known(USER, "subtask:1")).isTrue();

        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        assertThat(turns.holder(USER)).contains("subtask:1");
        assertThat(turns.request(USER, "subtask:1", 3L, true)).as("다시 실행한 하위 작업이 같은 열쇠로 받는다").isEqualTo(BrowserTurnAnswer.GRANTED);
    }


    @Test
    @DisplayName("이어 가지 않은 자리는 표시를 풀면 끝난 것으로 빠지고, 사람 차지를 만들지 않는 카드의 일도 빠진다")
    void unmarkedAndParkedSeatsLeave() {
        turns.request(USER, "turn:1", 3L, false);
        turns.request(USER, "turn:2", 4L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        BrowserTurnHold held = turns.hold(USER, "turn:1").orElseThrow();
        turns.release(USER, held);
        states.put("turn:1", HolderState.GONE);
        states.put("turn:2", HolderState.PARKED);

        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);

        assertThat(turns.known(USER, "turn:1")).isFalse();
        assertThat(turns.known(USER, "turn:2")).isFalse();
    }


    @Test
    @DisplayName("카드가 만료나 그만두기로 닫혀 표시 없이 받을 답을 기다리며 쥔 자리는, 줄을 다시 볼 때 끝난 일이면 창을 정리하고 바로 다음 일에 준다")
    void unmarkedSeatOfEndedWorkLeavesAtOnce() {
        for (HolderState state : List.of(HolderState.GONE, HolderState.IDLE, HolderState.PARKED)) {
            Long user = USER + state.ordinal() + 200;
            turns.request(user, "turn:1", 3L, false);
            human.set(Optional.of(card("turn:1")));
            states.put("turn:1", HolderState.HANDED);
            turns.refresh(user);
            states.put("turn:1", state);
            human.set(Optional.of(HumanCharge.NOBODY));
            assertThat(turns.request(user, "turn:2", 4L, false).granted()).as("훑기보다 먼저 청하면 맡아 둔 자리가 쥔 쪽이 된다").isFalse();
            assertThat(turns.holder(user)).contains("turn:1");

            turns.refresh(user);

            assertThat(turns.holder(user)).as("상태 %s", state).contains("turn:2");
        }
    }


    @Test
    @DisplayName("다른 길이 이어 갈 실행을 보내며 붙잡은 자리는 한쪽이 놓아도 그대로 쥐고, 붙잡은 쪽이 모두 놓아야 풀린다")
    void sentSeatSurvivesOthersRelease() {
        turns.request(USER, "turn:1", 3L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        BrowserTurnHold first = turns.hold(USER, "turn:1").orElseThrow();
        BrowserTurnHold second = turns.hold(USER, "turn:1").orElseThrow();
        states.put("turn:1", HolderState.GONE);
        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        turns.request(USER, "turn:2", 4L, false);

        turns.release(USER, first);
        turns.release(USER, first);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("한쪽은 이어 가기를 보냈다").contains("turn:1");

        turns.release(USER, second);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).contains("turn:2");
    }


    @Test
    @DisplayName("붙잡힌 일이 브라우저를 다시 쓰거나 3분 넘게 돈 뒤 먼저 붙잡은 쪽이 놓아도, 그사이 다른 쪽이 새로 붙잡은 자리는 풀리지 않는다")
    void lateReleaseKeepsNewHold() {
        for (boolean usedAgain : List.of(true, false)) {
            Long user = USER + (usedAgain ? 300 : 301);
            states.put("turn:1", HolderState.ACTIVE);
            turns.request(user, "turn:1", 3L, false);
            turns.request(user, "turn:2", 4L, false);
            BrowserTurnHold old = turns.hold(user, "turn:1").orElseThrow();
            if (usedAgain) {
                turns.request(user, "turn:1", 3L, false);
            } else {
                clock.advance(Duration.ofMinutes(3));
                turns.refresh(user);
            }
            BrowserTurnHold fresh = turns.hold(user, "turn:1").orElseThrow();
            states.put("turn:1", HolderState.GONE);

            turns.release(user, old);
            turns.refresh(user);
            assertThat(turns.holder(user)).as("다시 씀 %s", usedAgain).contains("turn:1");

            turns.release(user, fresh);
            turns.refresh(user);
            assertThat(turns.holder(user)).contains("turn:2");
        }
    }


    @Test
    @DisplayName("답이 도는 중에 붙잡은 자리는 그 답이 브라우저를 다시 청하거나 기다려 받아도 남아, 답이 끝난 뒤 줄에 있던 다른 대화의 일이 먼저 받지 않는다")
    void holdSurvivesSameTurnUsingBrowserAgain() {
        for (boolean awaits : List.of(false, true)) {
            Long user = USER + (awaits ? 400 : 401);
            states.put("turn:1", HolderState.ACTIVE);
            turns.request(user, "turn:1", 3L, false);
            turns.hold(user, "turn:1");
            BrowserTurnAnswer again = awaits ? turns.await(user, "turn:1", 3L, Duration.ofMillis(10)) : turns.request(user, "turn:1", 3L, false);
            assertThat(again.granted()).isTrue();
            turns.request(user, "turn:2", 4L, false);

            states.put("turn:1", HolderState.GONE);
            turns.refresh(user);
            assertThat(turns.holder(user)).as("기다려서 받음 %s", awaits).contains("turn:1");

            turns.handOver(user, "turn:1", "turn:5");
            turns.refresh(user);
            assertThat(turns.holder(user)).as("이어 가는 답이 먼저 받는다").contains("turn:5");
        }
    }


    @Test
    @DisplayName("카드를 마친 하위 작업이 멈췄다가 다시 돌면서 브라우저를 쓰지 않으면, 카드를 마친 때부터 3분 뒤에 기다리던 일이 받는다")
    void subtaskHoldCountsFromCardClose() {
        turns.request(USER, "subtask:1", 3L, true);
        human.set(Optional.of(card("subtask:1")));
        turns.refresh(USER);
        turns.request(USER, "turn:2", 4L, false);
        turns.holdUntilUsed(USER, "subtask:1");
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("subtask:1", HolderState.IDLE);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("멈춘 채 다시 실행을 기다린다").contains("subtask:1");

        states.put("subtask:1", HolderState.ACTIVE);
        for (int minute = 0; minute < 2; minute++) {
            clock.advance(Duration.ofMinutes(1));
            turns.refresh(USER);
        }
        assertThat(turns.holder(USER)).as("3분이 지나지 않았다").contains("subtask:1");
        clock.advance(Duration.ofMinutes(1));
        turns.refresh(USER);

        assertThat(turns.holder(USER)).as("브라우저를 쓰지 않은 채 3분이 지났다").contains("turn:2");
    }


    @Test
    @DisplayName("하위 작업의 카드를 두 창에서 함께 마쳐도, 진 쪽의 뒤처리가 이긴 쪽이 붙잡은 자리를 풀지 않아 하위 작업이 이어 받는다")
    void losingCloseKeepsWinnersHold() {
        turns.request(USER, "subtask:1", 3L, true);
        human.set(Optional.of(card("subtask:1")));
        turns.refresh(USER);
        turns.request(USER, "turn:2", 4L, false);
        BrowserTurnHold losing = turns.holdUntilUsed(USER, "subtask:1").orElseThrow();
        turns.holdUntilUsed(USER, "subtask:1");
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("subtask:1", HolderState.IDLE);

        turns.release(USER, losing);
        turns.refresh(USER);

        assertThat(turns.holder(USER)).as("이긴 쪽이 다시 실행할 하위 작업을 기다린다").contains("subtask:1");
        assertThat(turns.request(USER, "subtask:1", 3L, true).granted()).isTrue();
    }


    @ParameterizedTest(name = "사람 차지를 거침 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("붙잡힌 답이 브라우저를 쓰지 않고 3분 넘게 돌아도 자리를 지키고, 끝난 뒤 3분 안에 이어 가지 않으면 기다리던 일에 넘긴다")
    void holdCountsFromEndOfRunningTurn(boolean afterHuman) {
        turns.request(USER, "turn:1", 3L, false);
        if (afterHuman) {
            human.set(Optional.of(card("turn:1")));
            turns.refresh(USER);
        }
        turns.hold(USER, "turn:1");
        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        turns.request(USER, "turn:2", 4L, false);
        for (int minute = 0; minute < 5; minute++) {
            clock.advance(Duration.ofMinutes(1));
            turns.refresh(USER);
        }
        states.put("turn:1", HolderState.GONE);
        clock.advance(Duration.ofMinutes(2));
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("끝난 뒤 3분이 지나지 않았다").contains("turn:1");

        clock.advance(Duration.ofMinutes(1));
        turns.refresh(USER);
        assertThat(turns.holder(USER)).contains("turn:2");
    }


    @Test
    @DisplayName("카드를 닫고 이어 가는 turn 이 생기기 전에 사람 차지가 끝나도 이어 가는 turn 이 handOver 로 자리를 받는다")
    void handOverTakesReservedSeat() {
        turns.request(USER, "turn:1", 3L, false);
        human.set(Optional.of(card("turn:1")));
        states.put("turn:1", HolderState.HANDED);
        turns.refresh(USER);
        turns.request(USER, "subtask:2", 8L, true);

        turns.hold(USER, "turn:1");
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.GONE);
        turns.refresh(USER);
        turns.handOver(USER, "turn:1", "turn:5");

        assertThat(turns.usable(USER, "turn:5")).isTrue();
        assertThat(turns.ahead(USER, "subtask:2")).contains(1);
    }


    @Test
    @DisplayName("승인 카드를 띄운 동안 주인은 비고 다른 일은 확인을 기다리며 같은 대화는 자리를 돌려받는다")
    void releaseOnApprovalCard() {
        turns.request(USER, "turn:1", 3L, false);
        turns.request(USER, "subtask:2", 8L, true);

        seats.release(USER, "turn:1");

        assertThat(turns.holder(USER)).isEmpty();
        assertThat(turns.request(USER, "subtask:2", 8L, true).reason()).isEqualTo(BrowserTurnReason.HELD);
        assertThat(turns.request(USER, "turn:9", 3L, false).granted()).isTrue();

    }


    @Test
    @DisplayName("평가 문항의 대화를 비우면 그 대화의 확인 대기 자리가 빠지고 창을 정리한 뒤 기다리던 다른 대화의 일이 차례를 받는다")
    void droppingConversationFreesHeldSeat() {
        turns.request(USER, "turn:1", 10L, false);
        turns.request(USER, "subtask:3", 10L, true);
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.HELD);

        seats.dropConversation(USER, 10L);

        assertThat(turns.known(USER, "turn:1")).isFalse();
        assertThat(turns.known(USER, "subtask:3")).isFalse();
        Mockito.verify(screens).trim(SEAT, true);
        assertThat(granted).contains(new BrowserTurnGranted(USER, "turn:2"));
        assertThat(turns.request(USER, "turn:2", 20L, false).granted()).isTrue();
        turns.refresh(USER);
        assertThat(turns.known(USER, "turn:1")).isFalse();
    }


    @Test
    @DisplayName("대화를 비워도 다른 대화의 맡아 둔 자리와 다른 사용자의 줄은 그대로 남는다")
    void droppingConversationKeepsOthers() {
        Long other = 8L;
        turns.request(USER, "turn:1", 10L, false);
        seats.release(USER, "turn:1");
        states.put("turn:1", HolderState.HOLDING);
        turns.request(other, "turn:5", 10L, false);
        seats.release(other, "turn:5");
        states.put("turn:5", HolderState.HOLDING);

        seats.dropConversation(USER, 30L);
        seats.dropConversation(9L, 10L);

        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.HELD);
        assertThat(turns.request(other, "turn:6", 20L, false).reason()).isEqualTo(BrowserTurnReason.HELD);
        Mockito.verify(screens, Mockito.never()).trim(SEAT, true);
    }


    @Test
    @DisplayName("다른 일의 카드로 사람이 화면을 쓰면 쓰던 대화의 답은 HUMAN 으로 기다렸다가, 카드를 띄운 일이 이어 가 끝나면 차례를 돌려받는다")
    void turnDisplacedByOtherCardWaitsAndResumes() {
        turns.request(USER, "turn:2", 20L, false);
        openCardOf("turn:1", 10L);

        assertThat(turns.request(USER, "turn:2", 20L, false)).as("카드를 띄운 적이 없는 일이다").isEqualTo(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));
        assertThat(turns.await(USER, "turn:2", 20L, Duration.ofMillis(30)).reason()).as("기다리는 도구도 끝내라고 하지 않는다").isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(turns.request(USER, "turn:1", 10L, false).reason()).as("카드를 띄운 일은 짧게 끝낸다").isEqualTo(BrowserTurnReason.HANDED);

        finishCardOf("turn:1");
        assertThat(turns.holder(USER)).as("사람이 만진 화면은 카드를 띄운 일이 먼저 잇는다").contains("turn:1");
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.OTHER);
        turns.handOver(USER, "turn:1", "turn:5");
        assertThat(turns.request(USER, "turn:5", 10L, false).granted()).isTrue();
        states.put("turn:5", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.await(USER, "turn:2", 20L, Duration.ofMillis(30)).granted()).isTrue();
        states.put("turn:2", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("끝난 일이 줄에 두 번 남지 않는다").isEmpty();
    }


    @Test
    @DisplayName("다른 일의 카드로 사람이 화면을 쓰면 쓰던 하위 작업은 막힌 것으로 남아 브라우저 대기로 가고, 카드가 끝나면 차례를 받는다")
    void subtaskDisplacedByOtherCardParks() {
        turns.request(USER, "subtask:2", 20L, true);
        openCardOf("subtask:1", 10L);

        assertThat(turns.request(USER, "subtask:2", 20L, true).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(turns.blocked(USER, "subtask:2")).as("성공으로 끝내지 않고 브라우저 대기로 옮긴다").isTrue();

        granted.clear();
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("subtask:1", HolderState.GONE);
        turns.refresh(USER);
        assertThat(granted).containsExactly(new BrowserTurnGranted(USER, "subtask:2"));
        assertThat(turns.request(USER, "subtask:2", 20L, true).granted()).isTrue();
    }


    @Test
    @DisplayName("사람이 남의 카드를 닫지 않고 떠나면 그 카드가 사람 차지를 잃는 때 밀린 일이 차례를 돌려받고, 그 전에 10분을 기다린 일은 까닭을 알고 끝난다")
    void displacedWorkEndsWhenPersonLeaves() {
        turns.request(USER, "turn:2", 20L, false);
        openCardOf("turn:1", 10L);
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(seats.waitingSince(USER, "turn:2")).as("기다린 시간을 센다").contains(clock.instant());

        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.PARKED);
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:2", 20L, false).granted()).as("열린 채 남은 카드가 차례를 막지 않는다").isTrue();

        openCardOf("turn:1", 10L);
        turns.request(USER, "turn:2", 20L, false);
        seats.giveUp(USER, "turn:2");
        assertThat(turns.request(USER, "turn:2", 20L, false).reason()).isEqualTo(BrowserTurnReason.GAVE_UP);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.PARKED);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("포기한 일에 차례를 주지 않는다").isEmpty();
    }


    @Test
    @DisplayName("카드를 띄운 일이 쓰던 화면이면 그 일은 HANDED 이고, 그 카드가 끝난 뒤 남의 카드만 남으면 HUMAN 으로 기다린다")
    void causeFollowsCardOwner() {
        turns.request(USER, "turn:1", 10L, false);
        openCardOf("turn:1", 10L);
        assertThat(turns.request(USER, "turn:1", 10L, false).reason()).isEqualTo(BrowserTurnReason.HANDED);

        states.put("turn:1", HolderState.ACTIVE);
        openCardOf("turn:3", 30L);
        assertThat(turns.request(USER, "turn:1", 10L, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
    }


    @Test
    @DisplayName("같은 대화의 옛 카드로 사람이 화면을 쓰면 새 답은 기다리지 않고 짧게 끝나, 사람이 카드를 마치면 그 대화가 이어 간다")
    void answerEndsForOldCardOfSameConversation() {
        turns.request(USER, "turn:2", 10L, false);
        openCardOf("turn:1", 10L);

        assertThat(turns.request(USER, "turn:2", 10L, false).reason()).as("기다리면 카드를 마쳐도 대화가 바빠 이어 가지 못한다").isEqualTo(BrowserTurnReason.EARLIER_CARD);
        assertThat(turns.await(USER, "turn:2", 10L, Duration.ofMillis(30)).reason()).isEqualTo(BrowserTurnReason.EARLIER_CARD);

        states.put("turn:2", HolderState.GONE);
        turns.refresh(USER);
        finishCardOf("turn:1");
        turns.handOver(USER, "turn:1", "turn:5");
        assertThat(turns.request(USER, "turn:5", 10L, false).granted()).isTrue();
    }


    @Test
    @DisplayName("같은 대화라도 하위 작업이 끼면 기다린다. 하위 작업의 카드에 밀린 답도, 답의 카드에 밀린 하위 작업도 HUMAN 이다")
    void subtaskOfSameConversationStillWaits() {
        turns.request(USER, "subtask:2", 10L, true);
        openCardOf("turn:1", 10L);
        assertThat(turns.request(USER, "subtask:2", 10L, true).reason()).isEqualTo(BrowserTurnReason.HUMAN);

        human.set(Optional.of(HumanCharge.NOBODY));
        states.put("turn:1", HolderState.GONE);
        states.put("subtask:2", HolderState.GONE);
        when(holders.handoffSeat(anyLong(), any())).thenReturn(Optional.empty());
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:3", 10L, false).granted()).isTrue();
        openCardOf("subtask:4", 10L);
        assertThat(turns.request(USER, "turn:3", 10L, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
    }


    @Test
    @DisplayName("같은 대화의 답이 카드 주인의 자리를 받으면 제가 맡아 둔 자리도 함께 빠져, 이어 가는 답에 넘긴 뒤 줄에 남지 않는다")
    void takingSeatDropsOwnReservedSeat() {
        for (boolean promoted : new boolean[] {true, false}) {
            BrowserTurnLine line = new BrowserSeatLines(() -> 1).open(BrowserSeatLines.FIRST_SEAT);
            line.remember("turn:1", 10L);
            line.remember("turn:2", 10L);
            line.reserved.put("turn:1", BrowserTurnLine.BrowserSeatCause.HANDED);
            line.reserved.put("turn:2", BrowserTurnLine.BrowserSeatCause.DISPLACED);
            if (promoted) {
                line.promote(clock.instant());
            }

            assertThat(line.peek("turn:2", 10L, clock.instant()).granted()).as("먼저 자리를 준 뒤인가: " + promoted).isTrue();
            line.replace("turn:2", "turn:5", clock.instant());

            assertThat(line.inLine("turn:2")).as("먼저 자리를 준 뒤인가: " + promoted).isFalse();
        }
    }


    @ParameterizedTest(name = "새 답이 {0}")
    @ValueSource(strings = {"그대로 끝남", "사람이 가져갔다 돌려준 뒤 끝남", "사람이 가져간 동안 끝남", "승인 카드를 띄웠다 이어서 하고 끝남", "사람을 기다리다 포기하고 끝남"})
    @DisplayName("카드의 이어 가기가 기다리는 자리를 같은 대화의 새 답이 받으면, 새 답이 어떻게 끝나든 기다리던 다른 대화보다 카드를 이어 가는 답이 먼저 받는다")
    void deferredSeatReturnsAfterAnswerOfSameConversation(String how) {
        deferredCardOf("turn:1", 3L);
        assertThat(turns.request(USER, "turn:2", 3L, false).granted()).isTrue();
        assertThat(turns.request(USER, "turn:9", 4L, false).granted()).isFalse();

        if (how.startsWith("사람")) {
            human.set(Optional.of(card("turn:8", 5L)));
            turns.refresh(USER);
            if (how.contains("포기")) {
                seats.giveUp(USER, "turn:2");
            } else if (how.contains("돌려준")) {
                human.set(Optional.of(HumanCharge.NOBODY));
                turns.refresh(USER);
                assertThat(turns.request(USER, "turn:2", 3L, false).granted()).as("돌려받은 새 답").isTrue();
            }
        } else if (how.startsWith("승인")) {
            seats.release(USER, "turn:2");
            assertThat(turns.request(USER, "turn:2", 3L, false).granted()).as("승인 뒤의 새 답").isTrue();
        }
        states.put("turn:2", HolderState.GONE);
        turns.refresh(USER);
        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);

        assertThat(turns.request(USER, "turn:9", 4L, false).granted()).as("다른 대화의 일").isFalse();
        turns.handOver(USER, "turn:1", "turn:5");
        assertThat(turns.request(USER, "turn:5", 3L, false).granted()).as("카드를 이어 가는 답").isTrue();
        states.put("turn:5", HolderState.GONE);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("이어 가는 답이 끝났다").contains("turn:9");
    }


    @Test
    @DisplayName("이어 가는 실행이 새 답의 끝을 확인하기 전에 시작해도, 새 답이 끝나면 기다리던 다른 대화보다 먼저 받는다")
    void startedContinuationTakesSeatWhenAnswerEnds() {
        deferredCardOf("turn:1", 3L);
        turns.request(USER, "turn:2", 3L, false);
        turns.request(USER, "turn:9", 4L, false);

        turns.handOver(USER, "turn:1", "turn:5");
        assertThat(turns.request(USER, "turn:5", 3L, false).granted()).as("새 답이 아직 쥐고 있다").isFalse();
        states.put("turn:2", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.holder(USER)).contains("turn:5");
        assertThat(turns.usable(USER, "turn:5")).isTrue();
    }


    @ParameterizedTest(name = "앞 카드를 이어 간 답의 끝난 뒤 상태 {0}")
    @EnumSource(value = HolderState.class, mode = EnumSource.Mode.EXCLUDE, names = "ACTIVE")
    @DisplayName("새 답이 카드를 또 띄운 동안 앞 카드를 이어 가는 답이 이미 끝났으면, 그 답이 어떤 카드나 질문을 남겼든 뒤 카드의 일이 끝날 때 기다리던 다른 대화가 바로 받는다")
    void endedContinuationDoesNotTakeSeatAgain(HolderState ended) {
        deferredCardOf("turn:1", 3L);
        turns.request(USER, "turn:2", 3L, false);
        turns.request(USER, "turn:9", 4L, false);
        turns.handOver(USER, "turn:1", "turn:5");
        human.set(Optional.of(card("turn:2", 3L)));
        states.put("turn:2", HolderState.HANDED);
        turns.refresh(USER);
        states.put("turn:5", ended);
        turns.refresh(USER);

        turns.handOver(USER, "turn:2", "turn:6");
        human.set(Optional.of(HumanCharge.NOBODY));
        turns.refresh(USER);
        assertThat(turns.request(USER, "turn:6", 3L, false).granted()).as("뒤 카드를 이어 가는 답").isTrue();
        states.put("turn:6", HolderState.GONE);
        turns.refresh(USER);

        assertThat(turns.holder(USER)).as("앞 카드를 이어 간 답은 이미 끝났다").contains("turn:9");
    }


    @Test
    @DisplayName("미룬 이어 가기의 표는 시간이 지나거나 같은 열쇠가 자리를 다시 받아도 풀리지 않고, 붙잡은 쪽이 놓을 때만 풀린다")
    void deferredHoldEndsOnlyByRelease() {
        BrowserTurnHold hold = deferredCardOf("turn:1", 3L);
        turns.request(USER, "turn:9", 4L, false);
        for (int minute = 0; minute < 60; minute++) {
            clock.advance(Duration.ofMinutes(1));
            turns.refresh(USER);
        }
        assertThat(turns.holder(USER)).as("한 시간이 지났다").contains("turn:1");

        assertThat(turns.request(USER, "turn:1", 3L, false).granted()).as("같은 열쇠가 다시 받는다").isTrue();
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("같은 열쇠가 받은 뒤").contains("turn:1");

        turns.release(USER, hold);
        turns.refresh(USER);
        assertThat(turns.holder(USER)).as("놓은 뒤").contains("turn:9");
    }


    /** 그 일의 카드를 사람이 마쳤지만 같은 대화의 답이 돌아 이어 가기를 미뤘다. 카드를 띄운 일은 이미 끝났다. */
    private BrowserTurnHold deferredCardOf(String key, Long conversationId) {
        turns.request(USER, key, conversationId, false);
        human.set(Optional.of(card(key, conversationId)));
        states.put(key, HolderState.HANDED);
        turns.refresh(USER);
        BrowserTurnHold hold = turns.holdDeferred(USER, key).orElseThrow();
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put(key, HolderState.GONE);
        turns.refresh(USER);
        return hold;
    }


    /** 그 일이 전에 띄운 카드에서 사람이 화면을 열어 사람 차지가 시작된다. */
    private void openCardOf(String key, Long conversationId) {
        human.set(Optional.of(card(key, conversationId)));
        states.put(key, HolderState.HANDED);
        when(holders.handoffSeat(anyLong(), any())).thenReturn(Optional.of(new BrowserTurnHolders.HandoffSeat(key, conversationId, clock.instant())));
        turns.refresh(USER);
    }


    /** 사람이 카드를 마쳤다. 이어 가는 실행이 생기기 전이다. */
    private void finishCardOf(String key) {
        turns.hold(USER, key);
        human.set(Optional.of(HumanCharge.NOBODY));
        states.put(key, HolderState.GONE);
        turns.refresh(USER);
    }


    /** 그 일이 띄운 넘기기 카드가 만든 사람 차지다. */
    private HumanCharge card(String key) {
        return card(key, 99L);
    }


    private HumanCharge card(String key, Long conversationId) {
        return new HumanCharge(true, false, clock.instant().minusSeconds(600), null, Set.of(new HumanCard(key, key.startsWith("subtask:") ? null : conversationId)));
    }


    /** 사람이 쥔 동안 그 열쇠를 줄에 세우고, 줄을 다시 보지 않은 채 사람 차지를 끝낸다. 다음 확인이 그 열쇠에 차례를 준다. */
    private void waitBehindHuman(String key) {
        human.set(Optional.of(card("turn:9")));
        turns.request(USER, key, null, true);
        human.set(Optional.of(HumanCharge.NOBODY));
    }


    /** 다음에 사람 차지를 읽는 쪽이 사람 차지로 읽은 직후, 줄을 잠그기 전에 그 카드가 끝나고 훑기가 차례를 준다. 마지막 판정도 함께 바뀐다. */
    private void finishCardAfterChargeRead() {
        when(charge.lastKnown(USER)).thenAnswer(call -> human.get());
        when(charge.known(USER)).thenAnswer(call -> {
            Optional<HumanCharge> read = human.get();
            if (read.orElseThrow().human()) {
                human.set(Optional.of(HumanCharge.NOBODY));
                turns.refresh(USER);
            }
            return read;
        });
    }


    /** 긴 상한으로 기다리게 하고 답을 받는다. 신호를 놓쳐 깨우기를 기다리는 상태가 되면 시간을 재지 않고 바로 실패한다. */
    private BrowserTurnAnswer awaitWithoutParking(String key) throws Exception {
        CompletableFuture<BrowserTurnAnswer> waiting = new CompletableFuture<>();
        Thread waiter = new Thread(() -> waiting.complete(turns.await(USER, key, null, Duration.ofMinutes(5))));
        waiter.start();
        while (waiter.isAlive() && waiter.getState() != Thread.State.TIMED_WAITING) {
            Thread.onSpinWait();
        }
        boolean parked = waiter.isAlive();
        waiter.interrupt();
        assertThat(parked).as("차례가 온 신호를 놓치고 기다린다").isFalse();
        return waiting.get(5, TimeUnit.SECONDS);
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
