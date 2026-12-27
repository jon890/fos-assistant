package com.bifos.assistant.browser.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.BrowserStopped;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserScreenLifecycle;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** 켤 자리가 없다는 답을 받은 일이 줄에서 기다리고 자리가 나면 이어 가는지 본다. 규칙은 {@code docs/features/browser/browser-per-subtask/design.md} 의 「배정과 대기」 다. */
class BrowserRoomWaitsTest {

    private static final Long DAD = 7L;
    private static final Long MOM = 8L;
    private static final Instant START = Instant.parse("2026-12-05T00:00:00Z");
    private static final BrowserKey DADS = new BrowserKey(DAD, "turn:1");
    private static final BrowserKey MOMS = new BrowserKey(MOM, "turn:2");

    private final TestClock clock = new TestClock();
    private final UserBrowserRevival revival = mock(UserBrowserRevival.class);
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    /** 켤 자리가 없다고 거절할 일이다 */
    private final Set<BrowserKey> refused = ConcurrentHashMap.newKeySet();
    private final BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
    private BrowserTurns turns;
    private BrowserTurnSeats seats;
    private BrowserRoomWaits rooms;


    @BeforeEach
    void setUp() {
        clock.set(START);
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.known(anyLong())).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> states.getOrDefault(call.getArgument(1), HolderState.ACTIVE));
        turns = new BrowserTurns(charge, holders, mock(ApplicationEventPublisher.class),
            LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
                Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5))),
            clock, mock(BrowserScreenLifecycle.class), mock(BrowserSeats.class));
        seats = new BrowserTurnSeats(turns);
        when(revival.ensureReachable(any())).thenAnswer(call -> {
            if (refused.contains(call.<BrowserKey>getArgument(0))) {
                throw new ApiException(ErrorCode.BROWSER_CAPACITY, "full");
            }
            return null;
        });
        rooms = new BrowserRoomWaits(turns, holders, revival, new SameThread(), clock);
    }


    @Test
    @DisplayName("켤 자리가 없으면 자기 줄의 맨 앞에서 기다리고, 뒤에 온 일도 먼저 받지 못한다")
    void waitsInFrontOfItsLine() {
        refused.add(DADS);
        ask(DADS);

        assertThat(rooms.join(DADS)).hasValueSatisfying(answer -> assertThat(answer.reason()).isEqualTo(BrowserTurnReason.FULL));

        assertThat(turns.request(DAD, "turn:3", null, false).reason()).isEqualTo(BrowserTurnReason.FULL);
        assertThat(turns.usable(DAD, "turn:3")).isFalse();
        refused.clear();
        rooms.onStopped(new BrowserStopped());
        assertThat(turns.usable(DAD, DADS.work())).isTrue();
        assertThat(turns.usable(DAD, "turn:3")).isFalse();
    }


    @Test
    @DisplayName("꺼진 브라우저가 없으면 30초마다 한 번만 켜 보고, 그사이에는 켜 보지 않는다")
    void retriesOncePerInterval() {
        refused.add(DADS);
        ask(DADS);
        rooms.join(DADS);

        clock.advance(Duration.ofSeconds(29));
        rooms.retryDue();
        verify(revival, never()).ensureReachable(DADS);
        clock.advance(Duration.ofSeconds(1));
        rooms.retryDue();
        rooms.retryDue();
        verify(revival, times(1)).ensureReachable(DADS);

        clock.advance(Duration.ofSeconds(30));
        refused.clear();
        rooms.retryDue();
        assertThat(turns.usable(DAD, DADS.work())).isTrue();
    }


    @Test
    @DisplayName("다른 브라우저가 꺼지면 바로 켜 보고, 여러 사람이 기다리면 가장 오래 기다린 일부터 켠다")
    void oldestStartsFirstWhenAnotherStops() {
        ask(MOMS);
        rooms.join(MOMS);
        clock.advance(Duration.ofSeconds(5));
        ask(DADS);
        rooms.join(DADS);
        refused.add(DADS);

        rooms.onStopped(new BrowserStopped());

        assertThat(turns.usable(MOM, MOMS.work())).isTrue();
        assertThat(turns.usable(DAD, DADS.work())).isFalse();
        assertThat(turns.oldestRoomWait()).hasValueSatisfying(wait -> assertThat(wait.browserKey()).isEqualTo(DADS));
    }


    @Test
    @DisplayName("줄로 돌아와도 기다린 시간은 처음 줄에 선 때부터 이어 센다")
    void keepsTheFirstWaitingTime() {
        turns.request(DAD, "turn:0", null, false);
        ask(DADS);
        clock.advance(Duration.ofMinutes(2));
        finish("turn:0");
        assertThat(turns.usable(DAD, DADS.work())).isTrue();
        ask(DADS);

        rooms.join(DADS);

        assertThat(seats.waitingSince(DAD, DADS.work())).contains(START);
    }


    @Test
    @DisplayName("하위 작업이 켤 자리를 기다리며 다시 대기가 되어도 처음 줄에 선 때부터 5분이 지나면 포기한다")
    void subtaskGivesUpFromTheFirstWait() {
        turns.request(DAD, "turn:0", null, false);
        BrowserKey subtask = new BrowserKey(DAD, "subtask:5");
        turns.request(DAD, subtask.work(), null, true);
        clock.advance(Duration.ofMinutes(3));
        finish("turn:0");
        turns.request(DAD, subtask.work(), null, true);
        rooms.join(subtask);
        assertThat(turns.blocked(DAD, subtask.work())).isTrue();
        Instant waitingAgain = clock.instant();

        clock.advance(Duration.ofMinutes(1));
        turns.keepBlocked(DAD, subtask.work(), waitingAgain);
        assertThat(seats.gaveUp(DAD, subtask.work())).isFalse();
        clock.advance(Duration.ofMinutes(1));
        turns.keepBlocked(DAD, subtask.work(), waitingAgain);
        assertThat(seats.gaveUp(DAD, subtask.work())).isTrue();
    }


    @Test
    @DisplayName("맨 앞의 일이 자리가 아닌 까닭으로 켜지 못하면 차례를 주어 그 까닭을 알게 하고, 그 일이 끝나면 뒤의 일이 이어서 받는다")
    void otherFailuresDoNotKeepWaiting() {
        ask(DADS);
        rooms.join(DADS);
        turns.request(DAD, "turn:3", null, false);
        when(revival.ensureReachable(DADS)).thenThrow(new ApiException(ErrorCode.BROWSER_START_FAILED, "broken"));

        rooms.onStopped(new BrowserStopped());

        assertThat(turns.usable(DAD, DADS.work())).isTrue();
        assertThat(turns.oldestRoomWait()).isEmpty();
        finish(DADS.work());
        assertThat(turns.usable(DAD, "turn:3")).as("뒤의 일").isTrue();
    }


    @Test
    @DisplayName("기다리던 일을 멈추면 줄의 점검이 돌기 전이라도 그 일의 브라우저를 켜지 않고, 줄의 다음 일이 받는다")
    void finishedWorkIsNotStarted() {
        ask(DADS);
        rooms.join(DADS);
        turns.request(DAD, "turn:3", null, false);
        states.put(DADS.work(), HolderState.GONE);

        rooms.onStopped(new BrowserStopped());

        verify(revival, never()).ensureReachable(any());
        assertThat(turns.usable(DAD, "turn:3")).isTrue();
    }


    @Test
    @DisplayName("대화를 지운 하위 작업은 브라우저를 켜지 않고 차례만 받아 끝나며, 줄의 다음 일이 이어서 받는다")
    void deletedConversationGetsTheTurnWithoutBrowser() {
        BrowserKey deleted = new BrowserKey(DAD, "subtask:5");
        ask(deleted);
        rooms.join(deleted);
        turns.request(DAD, "turn:3", null, false);
        when(holders.endsWithoutBrowser(DAD, deleted.work())).thenReturn(true);

        rooms.onStopped(new BrowserStopped());

        verify(revival, never()).ensureReachable(any());
        assertThat(turns.usable(DAD, deleted.work())).as("차례를 받아 스스로 끝난다").isTrue();
        finish(deleted.work());
        assertThat(turns.usable(DAD, "turn:3")).as("뒤의 일").isTrue();
    }


    @Test
    @DisplayName("차례를 쥐지 않은 실행이 켜지 못한 것은 줄에 세우지 않는다")
    void onlyTheHolderWaits() {
        ask(DADS);

        assertThat(rooms.join(new BrowserKey(DAD, "turn:9"))).isEmpty();
        assertThat(turns.usable(DAD, DADS.work())).isTrue();
    }


    private void ask(BrowserKey browserKey) {
        turns.request(browserKey.userId(), browserKey.work(), null, false);
    }


    private void finish(String key) {
        states.put(key, HolderState.GONE);
        turns.refresh(DAD);
    }


    /** 부른 자리에서 바로 돈다. */
    private static final class SameThread implements BackgroundTasks {

        @Override
        public Thread start(String name, Runnable task) {
            task.run();
            return Thread.currentThread();
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            throw new UnsupportedOperationException();
        }
    }
}
