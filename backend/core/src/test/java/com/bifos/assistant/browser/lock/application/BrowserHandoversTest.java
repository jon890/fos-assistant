package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 평가 문항의 차례 도중 가져오기({@link BrowserHandovers#takeOverWork})가 실제 차례 줄에서 확인, 사람 차지, 맡아 두기를 한 잠금 안에서 하는지 본다
 * (docs/features/admin/eval-screen-actions/design.md 의 「동작하는 때와 기다림」). 사람 차지 저장은 대역이다.
 */
class BrowserHandoversTest {

    private static final Long USER = 7L;
    private static final String MINE = "turn:1";
    private static final Long MY_CONVERSATION = 10L;
    private static final String OTHER = "turn:2";
    private static final Long OTHER_CONVERSATION = 20L;

    private final TestClock clock = new TestClock();
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final AtomicReference<Optional<HumanCharge>> human = new AtomicReference<>(Optional.of(HumanCharge.NOBODY));
    private final Map<String, HolderState> states = new ConcurrentHashMap<>();
    private final BrowserHumanHold holds = mock(BrowserHumanHold.class);
    private BrowserTurns turns;
    private final BrowserScreens screens = mock(BrowserScreens.class);
    private BrowserHandovers handovers;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-10T00:00:00Z"));
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> states.getOrDefault(call.getArgument(1), HolderState.ACTIVE));
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofMillis(300), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        when(charge.known(anyLong())).thenAnswer(call -> human.get());
        when(charge.read(anyLong())).thenAnswer(call -> human.get().orElseThrow());
        when(charge.lastKnown(anyLong())).thenAnswer(call -> human.get());
        turns = new BrowserTurns(charge, holders, mock(ApplicationEventPublisher.class), LiveProperties.fixed(BrowserTurnProperties.class, properties), clock,
            mock(BrowserScreenLifecycle.class));
        handovers = new BrowserHandovers(holds, new BrowserLoginHold(), new BrowserTurnSeats(turns), mock(ApplicationEventPublisher.class), screens);
    }


    @Test
    @DisplayName("돌려주기 입력 확인이 끝나기 전에는 사람 차지를 놓지 않는다")
    void keepsOwnerUntilInputsFinish() {
        doAnswer(call -> {
            verify(holds, never()).giveBack(USER);
            call.getArgument(1, Runnable.class).run();
            return null;
        }).when(screens).giveBack(eq(USER), any());
        handovers.giveBack(USER, null);
        verify(holds).giveBack(USER);
    }


    @Test
    @DisplayName("문항 대화의 일이 차례를 쥐었으면 사람 차지를 적고 그 일을 맡아 둬, 그 일의 다음 청하기가 TAKEN 이다")
    void takesOverOwnConversationsWork() {
        assertThat(turns.request(USER, MINE, MY_CONVERSATION, false).granted()).isTrue();
        doAnswer(call -> {
            human.set(Optional.of(taken()));
            return null;
        }).when(holds).takeOver(USER, "conv-1");

        assertThat(handovers.takeOverWork(USER, "conv-1", MY_CONVERSATION)).isTrue();

        assertThat(turns.request(USER, MINE, MY_CONVERSATION, false).reason()).isEqualTo(BrowserTurnReason.TAKEN);
    }


    @Test
    @DisplayName("다른 대화의 일이 차례를 쥐었으면 사람 차지를 적지 않고 줄도 바꾸지 않아, 그 일은 계속 차례를 쓴다")
    void leavesOtherConversationsWork() {
        assertThat(turns.request(USER, OTHER, OTHER_CONVERSATION, false).granted()).isTrue();

        assertThat(handovers.takeOverWork(USER, "conv-1", MY_CONVERSATION)).isFalse();

        verify(holds, never()).takeOver(any(), any());
        assertThat(turns.holder(USER)).contains(OTHER);
        assertThat(turns.request(USER, OTHER, OTHER_CONVERSATION, false).granted()).isTrue();
    }


    @Test
    @DisplayName("사람 차지가 거절되면(승인한 실행이 도는 중) 줄을 바꾸지 않고 거절을 올려, 원래 일이 차례를 그대로 쥔다")
    void keepsHolderWhenHumanHoldIsRefused() {
        assertThat(turns.request(USER, MINE, MY_CONVERSATION, false).granted()).isTrue();
        doThrow(new ApiException(ErrorCode.BROWSER_APPROVAL_RUNNING, "running")).when(holds).takeOver(USER, "conv-1");

        assertThatThrownBy(() -> handovers.takeOverWork(USER, "conv-1", MY_CONVERSATION))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_APPROVAL_RUNNING));

        assertThat(turns.holder(USER)).contains(MINE);
        assertThat(turns.request(USER, MINE, MY_CONVERSATION, false).granted()).isTrue();
        assertThat(turns.request(USER, OTHER, OTHER_CONVERSATION, false).granted()).isFalse();
    }


    @Test
    @DisplayName("다른 대화의 청하기가 사람 차지를 적기 전 상태(없음)를 읽고 줄의 잠금을 기다리는 동안, 원래 일이 끝나고 사람 차지가 적혀 주인 변경 사건으로 줄을 다시 봐도, 그 청하기는 잠금 안에서 마지막 사람 차지로 판정해 차례를 받지 못한다")
    void otherConversationWaitsUntilTakeoverEnds() throws Exception {
        assertThat(turns.request(USER, MINE, MY_CONVERSATION, false).granted()).isTrue();
        AtomicReference<CompletableFuture<BrowserTurnAnswer>> racing = new AtomicReference<>();
        doAnswer(call -> {
            // 다른 대화의 청하기가 사람 차지 없음을 읽은 뒤 줄의 잠금 앞에서 멈추게 한다
            Thread thread = Thread.currentThread();
            racing.set(CompletableFuture.supplyAsync(() -> turns.request(USER, OTHER, OTHER_CONVERSATION, false)));
            awaitBlockedOrDone(racing.get(), thread);
            assertThat(racing.get()).as("가져오기가 줄의 잠금을 쥔 동안에는 끝나지 않는다").isNotDone();
            // 원래 일이 끝났고, 사람 차지를 적은 뒤 운영처럼 같은 스레드에서 주인 변경 사건으로 줄을 다시 본다
            states.put(MINE, HolderState.GONE);
            human.set(Optional.of(taken()));
            turns.onOwnerChanged(new BrowserOwnerChanged(USER));
            return null;
        }).when(holds).takeOver(USER, "conv-1");

        assertThat(handovers.takeOverWork(USER, "conv-1", MY_CONVERSATION)).isTrue();

        BrowserTurnAnswer other = racing.get().get(5, TimeUnit.SECONDS);
        assertThat(other.granted()).isFalse();
        assertThat(other.reason()).isEqualTo(BrowserTurnReason.HUMAN);
    }


    /** 다른 스레드가 줄의 잠금 앞에서 멈출 때까지 기다린다. 이미 끝났으면 바로 돌아온다. 잠금 쥔 쪽은 기다리는 스레드를 깨우지 않으므로 상태로 본다. */
    private static void awaitBlockedOrDone(CompletableFuture<?> future, Thread owner) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!future.isDone() && !anyBlockedOn(owner)) {
            assertThat(System.nanoTime()).as("다른 스레드가 잠금 앞에서 멈추기를 기다린다").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }


    private static boolean anyBlockedOn(Thread owner) {
        return Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread != owner)
            .anyMatch(thread -> thread.getState() == Thread.State.BLOCKED && isTurnsCall(thread));
    }


    private static boolean isTurnsCall(Thread thread) {
        for (StackTraceElement frame : thread.getStackTrace()) {
            if (frame.getClassName().equals(BrowserTurns.class.getName())) {
                return true;
            }
        }
        return false;
    }


    private HumanCharge taken() {
        return new HumanCharge(true, false, clock.instant().minusSeconds(600), clock.instant(), null);
    }
}
