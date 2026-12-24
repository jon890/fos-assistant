package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserSeats;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.BrowserSeatVacated;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 일마다 자리를 나눠 주고 기다리게 하고 돌려받는 규칙을 본다(docs/features/browser/browser-per-subtask/spec.md REQ1~4, REQ7). 자리 수를 세는 DB 조회와
 * 컨테이너는 대역이다.
 */
@DisplayName("일마다 브라우저 자리 배정")
class BrowserTurnsTest {

    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private final TestClock clock = new TestClock();
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final BrowserSeats seats = mock(BrowserSeats.class);
    private final BrowserScreens screens = mock(BrowserScreens.class);
    private final UserBrowserService browsers = mock(UserBrowserService.class);
    private final BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
    /** 배정한 자리다. */
    private final Set<BrowserKey> assigned = Collections.synchronizedSet(new LinkedHashSet<>());
    /** 사람이 카드로 넘겨받은 브라우저다. */
    private final Set<BrowserKey> human = ConcurrentHashMap.newKeySet();
    private final Map<BrowserKey, HolderState> states = new ConcurrentHashMap<>();
    private final List<BrowserTurnGranted> granted = new CopyOnWriteArrayList<>();
    private int family = 10;
    private BrowserTurns turns;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-25T00:00:00Z"));
        when(holders.state(any(), any())).thenAnswer(call -> states.getOrDefault(call.<BrowserKey>getArgument(0), HolderState.ACTIVE));
        when(charge.cached(any())).thenAnswer(call -> chargeOf(call.getArgument(0)));
        when(charge.human(any())).thenAnswer(call -> human.contains(call.<BrowserKey>getArgument(0)));
        when(seats.assign(any())).thenAnswer(call -> assign(call.getArgument(0)));
        when(seats.holds(any())).thenAnswer(call -> assigned.contains(call.<BrowserKey>getArgument(0)));
        when(seats.assigned()).thenAnswer(call -> new ArrayList<>(assigned));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        doAnswer(call -> granted.add(call.getArgument(0))).when(events).publishEvent(any(Object.class));
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofSeconds(15));
        turns = new BrowserTurns(seats, charge, holders, events, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock,
            provider(screens), provider(browsers));
        doAnswer(call -> {
            assigned.remove(call.<BrowserKey>getArgument(0));
            turns.onVacated(new BrowserSeatVacated(call.getArgument(0)));
            return null;
        }).when(browsers).vacate(any(BrowserKey.class));
    }


    private boolean assign(BrowserKey key) {
        if (assigned.contains(key)) {
            return true;
        }
        long mine = assigned.stream().filter(seat -> seat.userId().equals(key.userId())).count();
        return mine < BrowserSeats.PER_USER && assigned.size() < family && assigned.add(key);
    }


    private HumanCharge chargeOf(BrowserKey key) {
        return human.contains(key) ? new HumanCharge(true, clock.instant(), null) : HumanCharge.NOBODY;
    }


    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }


    private static BrowserKey work(Long user, int number) {
        return new BrowserKey(user, "subtask:" + number);
    }


    private BrowserTurnAnswer request(Long user, int number) {
        return turns.request(work(user, number), true);
    }


    /** 한 사람의 네 자리를 채운다. */
    private void fillFour() {
        IntStream.rangeClosed(1, 4).forEach(number -> assertThat(request(USER, number).granted()).isTrue());
    }


    private void finish(Long user, int number) {
        states.put(work(user, number), HolderState.GONE);
        turns.refresh(work(user, number));
    }


    @Test
    @DisplayName("한 사람의 하위 작업 넷은 저마다 자리를 받고, 다섯째는 기다리다가 앞 일이 끝나면 그 자리를 받는다")
    void fourWorkTogetherAndFifthWaits() {
        fillFour();

        BrowserTurnAnswer fifth = request(USER, 5);

        assertThat(fifth.granted()).isFalse();
        assertThat(fifth.reason()).isEqualTo(BrowserTurnReason.OTHER);
        assertThat(turns.blocked(work(USER, 5))).isTrue();
        finish(USER, 2);
        verify(browsers).vacate(work(USER, 2));
        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 5), "subtask:5"));
        assertThat(request(USER, 5).granted()).isTrue();
        assertThat(turns.blocked(work(USER, 5))).isFalse();
    }


    @Test
    @DisplayName("같은 일이 겹쳐 청해도 자리는 하나만 쓴다")
    void sameWorkTakesOneSeat() {
        List<CompletableFuture<BrowserTurnAnswer>> asked = IntStream.range(0, 8)
            .mapToObj(ignored -> CompletableFuture.supplyAsync(() -> request(USER, 1))).toList();

        assertThat(asked).allSatisfy(each -> assertThat(each.join().granted()).isTrue());
        assertThat(assigned).containsExactly(work(USER, 1));
    }


    @Test
    @DisplayName("가족 전체 상한에 닿으면 기다리고, 다른 사용자가 자리를 돌려주면 받는다")
    void familyLimitWaitsForOtherUser() {
        family = 2;
        request(OTHER, 11);
        request(OTHER, 12);

        assertThat(request(USER, 1).granted()).isFalse();
        finish(OTHER, 11);

        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 1), "subtask:1"));
        assertThat(assigned).containsExactlyInAnyOrder(work(OTHER, 12), work(USER, 1));
    }


    @Test
    @DisplayName("자기 몫 네 자리가 찬 사용자의 일은 건너뛰고, 뒤에 온 다른 사용자의 일이 빈 자리를 받는다")
    void skipsUserWhoseShareIsFull() {
        fillFour();
        request(USER, 5);
        clock.advance(Duration.ofSeconds(10));

        assertThat(request(OTHER, 11).granted()).isTrue();
        assertThat(turns.blocked(work(USER, 5))).isTrue();
    }


    @Test
    @DisplayName("자리가 나면 먼저 청한 일부터 받고, 다시 청해도 순서가 바뀌지 않으며, 앞에 선 일의 수를 알려 준다")
    void firstComeFirstServed() {
        fillFour();
        request(USER, 5);
        clock.advance(Duration.ofSeconds(10));
        assertThat(request(USER, 6).ahead()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(10));
        assertThat(request(USER, 5).ahead()).isZero();

        finish(USER, 1);

        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 5), "subtask:5"));
    }


    @Test
    @DisplayName("5분까지 자리를 받지 못한 일은 포기하고, 그 뒤 자리가 나도 받지 않는다")
    void givesUpAfterFiveMinutes() {
        fillFour();
        request(USER, 5);
        clock.advance(Duration.ofMinutes(5).minusSeconds(1));
        assertThat(request(USER, 5).reason()).isEqualTo(BrowserTurnReason.OTHER);

        clock.advance(Duration.ofSeconds(1));
        finish(USER, 1);

        assertThat(granted).isEmpty();
        assertThat(turns.gaveUp(work(USER, 5))).isTrue();
        assertThat(request(USER, 5).reason()).isEqualTo(BrowserTurnReason.GAVE_UP);
        assertThat(assigned).doesNotContain(work(USER, 5));
    }


    @Test
    @DisplayName("로그인 카드에서 사람을 기다리는 일은 기다리는 일이 있어도 자리를 지키고, 다른 일은 계속 자기 브라우저를 쓴다")
    void waitingWorkKeepsItsSeat() {
        fillFour();
        human.add(work(USER, 1));
        states.put(work(USER, 1), HolderState.WAITING);
        request(USER, 5);

        turns.sweep();

        verify(browsers, never()).vacate(any(BrowserKey.class));
        assertThat(turns.blocked(work(USER, 5))).isTrue();
        assertThat(request(USER, 1).reason()).isEqualTo(BrowserTurnReason.HANDED);
        assertThat(request(USER, 2).granted()).isTrue();
    }


    @Test
    @DisplayName("사람이 카드를 마치면 원래 일이 같은 자리에서 이어 간다")
    void resumesOnSameSeatAfterHuman() {
        request(USER, 1);
        human.add(work(USER, 1));
        states.put(work(USER, 1), HolderState.WAITING);
        turns.refresh(work(USER, 1));
        assertThat(turns.actor(work(USER, 1))).isEmpty();

        human.remove(work(USER, 1));
        states.put(work(USER, 1), HolderState.ACTIVE);

        assertThat(request(USER, 1).granted()).isTrue();
        verify(browsers, never()).vacate(any(BrowserKey.class));
    }


    @Test
    @DisplayName("카드를 닫고 이어 가는 실행을 만드는 동안은 끝난 일로 보여도 자리를 지키고, 3분이 지나면 돌려준다")
    void holdsSeatWhileResuming() {
        request(USER, 1);
        turns.holdForResume(work(USER, 1), true);
        states.put(work(USER, 1), HolderState.GONE);

        turns.refresh(work(USER, 1));
        assertThat(assigned).contains(work(USER, 1));

        clock.advance(Duration.ofMinutes(3));
        turns.refresh(work(USER, 1));
        assertThat(assigned).isEmpty();
    }


    @Test
    @DisplayName("자리를 받은 하위 작업이 5분 안에 쓰지 않으면 기다리는 일에 넘기고 그 뒤에 다시 선다")
    void unusedSeatPassesToNext() {
        fillFour();
        request(USER, 5);
        clock.advance(Duration.ofSeconds(1));
        finish(USER, 1);
        clock.advance(Duration.ofMinutes(4));
        request(USER, 6);
        clock.advance(Duration.ofMinutes(1));

        turns.refresh(work(USER, 5));

        assertThat(granted).extracting(BrowserTurnGranted::holderKey).containsExactly("subtask:5", "subtask:6");
        assertThat(assigned).contains(work(USER, 6)).doesNotContain(work(USER, 5));
    }


    @Test
    @DisplayName("자리를 비우지 못하면 다른 일에 주지 않고 다음 훑기가 다시 비운다")
    void failedCloseIsRetried() {
        family = 1;
        request(USER, 1);
        request(USER, 2);
        doThrow(new IllegalStateException("docker")).doAnswer(call -> {
            assigned.remove(call.<BrowserKey>getArgument(0));
            turns.onVacated(new BrowserSeatVacated(call.getArgument(0)));
            return null;
        }).when(browsers).vacate(work(USER, 1));

        finish(USER, 1);
        assertThat(granted).isEmpty();
        assertThat(turns.usable(work(USER, 1))).isFalse();

        turns.sweep();
        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 2), "subtask:2"));
    }


    @Test
    @DisplayName("일의 상태를 읽지 못하면 쓰는 중으로 보고 자리를 돌려주지 않는다")
    void unreadableStateKeepsSeat() {
        request(USER, 1);
        when(holders.state(any(), any())).thenThrow(new IllegalStateException("db"));

        turns.refresh(work(USER, 1));

        assertThat(assigned).containsExactly(work(USER, 1));
        assertThat(turns.actor(work(USER, 1))).contains("subtask:1");
    }


    @Test
    @DisplayName("끝났다는 답을 읽는 사이 같은 일이 다시 청하면 그 옛 답으로 자리를 돌려주지 않는다")
    void staleGoneDoesNotTakeSeat() throws Exception {
        request(USER, 1);
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch asked = new CountDownLatch(1);
        when(holders.state(any(), any())).thenAnswer(call -> {
            reading.countDown();
            assertThat(asked.await(2, TimeUnit.SECONDS)).isTrue();
            return HolderState.GONE;
        });
        CompletableFuture<Void> refreshed = CompletableFuture.runAsync(() -> turns.refresh(work(USER, 1)));
        assertThat(reading.await(2, TimeUnit.SECONDS)).isTrue();

        assertThat(request(USER, 1).granted()).isTrue();
        asked.countDown();
        refreshed.join();

        assertThat(assigned).containsExactly(work(USER, 1));
        assertThat(turns.actor(work(USER, 1))).contains("subtask:1");
    }


    @Test
    @DisplayName("기다리는 도구는 자리가 나면 바로 돌아오고, 나지 않으면 정한 시간까지만 기다린다")
    void awaitReturnsOnGrantOrTimeout() throws Exception {
        family = 1;
        request(USER, 1);
        assertThat(turns.await(work(USER, 2), Duration.ofMillis(50)).granted()).isFalse();

        CompletableFuture<BrowserTurnAnswer> waiting = CompletableFuture.supplyAsync(() -> turns.await(work(USER, 2), Duration.ofSeconds(20)));
        finish(USER, 1);

        assertThat(waiting.get(5, TimeUnit.SECONDS).granted()).isTrue();
    }


    @Test
    @DisplayName("사람이 보내던 입력이 끝났는지 확인하지 못하면 조작을 시작하지 않고, 다시 청할 때 한 번 더 확인한다")
    void checksInputsAgainAfterRefusal() {
        doThrow(new ApiException(ErrorCode.BROWSER_START_FAILED, "unavailable")).when(screens).awaitInputs(work(USER, 1));

        assertThatThrownBy(() -> request(USER, 1)).isInstanceOf(ApiException.class);
        assertThat(turns.actor(work(USER, 1))).isEmpty();
        assertThatThrownBy(() -> request(USER, 1)).isInstanceOf(ApiException.class);

        doNothing().when(screens).awaitInputs(work(USER, 1));
        assertThat(request(USER, 1).granted()).isTrue();
    }


    @Test
    @DisplayName("승인한 실행은 그 일의 비서가 조작을 놓은 뒤에 받고, 도는 동안 비서는 같은 화면을 조작하지 못하며 다른 일은 그대로 쓴다")
    void approvalAndWorkTakeTurnsOnOneBrowser() {
        request(USER, 1);
        request(USER, 2);

        assertThat(turns.requestApproval(work(USER, 1), "action:a").granted()).isFalse();
        turns.release(work(USER, 1));

        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 1), "action:a"));
        assertThat(request(USER, 1).granted()).isFalse();
        assertThat(request(USER, 2).granted()).isTrue();

        turns.leaveApproval(work(USER, 1), "action:a");
        assertThat(request(USER, 1).granted()).isTrue();
    }


    @Test
    @DisplayName("서버가 다시 뜨면 배정한 자리를 되찾고, 브라우저를 기다리던 하위 작업은 멈춘 순서대로 다시 선다")
    void restoresSeatsAndWaitingOrder() {
        IntStream.rangeClosed(1, 4).forEach(number -> assigned.add(work(USER, number)));
        turns.restore();
        turns.keepBlocked(work(USER, 6), clock.instant().minusSeconds(10));
        turns.keepBlocked(work(USER, 5), clock.instant().minusSeconds(20));

        finish(USER, 1);

        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 5), "subtask:5"));
    }


    @Test
    @DisplayName("서버가 꺼져 있던 동안 5분이 지난 하위 작업은 다시 세우지 않고 포기한다")
    void restoredWaitExpires() {
        fillFour();

        turns.keepBlocked(work(USER, 5), clock.instant().minus(Duration.ofMinutes(5)));

        assertThat(turns.gaveUp(work(USER, 5))).isTrue();
    }


    @Test
    @DisplayName("기다리던 일을 그만두면 줄에서 빠지고, 자리가 나면 다음 일이 받는다")
    void goneWaiterLeavesTheLine() {
        fillFour();
        request(USER, 5);
        clock.advance(Duration.ofSeconds(1));
        request(USER, 6);

        finish(USER, 5);
        finish(USER, 1);

        assertThat(turns.ahead(work(USER, 5))).isEmpty();
        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 6), "subtask:6"));
    }


    @Test
    @DisplayName("모든 사이트에서 로그아웃하는 동안 그 사용자에게 새 자리를 주지 않고, 끝나면 기다리던 일에 준다")
    void noSeatsWhileLoggingOut() {
        turns.withoutSeats(USER, () -> {
            assertThat(turns.loggingOut(USER)).isTrue();
            assertThat(request(USER, 1).granted()).isFalse();
            assertThat(request(OTHER, 11).granted()).isTrue();
            assertThatThrownBy(() -> turns.withoutSeats(USER, () -> {
            })).isInstanceOf(ApiException.class);
        });

        assertThat(turns.loggingOut(USER)).isFalse();
        assertThat(granted).containsExactly(new BrowserTurnGranted(work(USER, 1), "subtask:1"));
    }


    @Test
    @DisplayName("이어 가는 실행이 막힘 표시를 가져가면 한 번만 참이다")
    void takeBlockedClearsOnce() {
        fillFour();
        request(USER, 5);

        assertThat(turns.takeBlocked(work(USER, 5))).isTrue();
        assertThat(turns.takeBlocked(work(USER, 5))).isFalse();
    }


    @Test
    @DisplayName("서버가 시작한 일은 자리를 받아 하고, 실패해도 끝나면 자리를 돌려준다")
    void occupyReturnsSeat() {
        BrowserKey job = new BrowserKey(USER, "job:1");
        states.put(job, HolderState.GONE);

        assertThatThrownBy(() -> turns.occupy(job, Duration.ofMillis(50), () -> {
            turns.refresh(job);
            assertThat(assigned).containsExactly(job);
            throw new IllegalStateException("job");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(assigned).isEmpty();
    }
}
