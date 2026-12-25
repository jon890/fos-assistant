package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.SteerChild;
import com.bifos.assistant.chat.turn.application.dto.SteerSettlement;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.TurnSteerLedger;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

/** turn 하나에서 끼운 글의 수명을 run 조합마다 본다. Spring 없이 {@link TurnSteers} 의 사건만 부른다. */
class TurnSteersTest {

    private static final Long USER = 1L;
    private static final Long CONVERSATION = 20L;
    private static final Long ROOT = 300L;
    private static final RuntimeTarget TARGET = new RuntimeTarget(RuntimeKind.HERMES, "location", "profile");

    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final TurnCancellation turns = new TurnCancellation(
        runtimes, Duration.ofSeconds(10), mock(UserExecutionLimiter.class), mock(BackgroundTasks.class));
    private final FakeLedger ledger = new FakeLedger();
    private final TurnSteers steers = new TurnSteers(turns, runtimes, ledger);
    private final Conversation conversation = Conversation.startedBy(USER, "제목", 1L, Instant.parse("2026-12-12T00:00:00Z"));


    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(conversation, "id", CONVERSATION);
        when(runtimes.of(any())).thenReturn(runtime);
        when(runtime.steer(any(), anyString(), anyString())).thenReturn(SteerOutcome.ACCEPTED);
    }


    @AfterEach
    void closeScheduler() {
        turns.shutdown();
    }


    @Test
    @DisplayName("요약 중 받은 글의 판단을 기다려도 중지 단추를 누르면 제출 대기를 바로 푼다")
    void buttonReleasesEarlyJudgmentWait() throws Exception {
        TurnHandle handle = turns.open(USER, CONVERSATION);
        turns.markIntent(handle, new TurnIntent.Fresh());
        var target = steers.judgmentTarget(CONVERSATION).orElseThrow();
        turns.rekey(handle, ROOT);
        steers.turnStarted(handle, ROOT);
        assertThat(target.rootReady()).isCompletedWithValue(ROOT);
        Thread waiting = Thread.ofVirtual().start(() -> steers.awaitEarlyJudgments(handle));
        try {
            assertThat(waiting.join(Duration.ofMillis(100))).isFalse();
            turns.cancel(handle);
            assertThat(waiting.join(Duration.ofSeconds(5))).isTrue();
            assertThat(turns.shouldStopBeforeSubmit(ROOT)).isTrue();
        } finally {
            target.judged().complete(null);
            turns.close(handle);
        }
    }


    @Test
    @DisplayName("run 하나가 돌아온 글 없이 끝나면 끼운 글은 받은 것으로 두고 완료로 정리한다")
    void singleRunCompletesWithoutReturnedText() {
        TurnHandle handle = runningTurn();

        steers.steer(conversation, 1L, "최근 3개월만", USER, ROOT);
        steers.runEnded(handle, succeeded("답", null));
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.events).containsExactly("accept 1 root=300 child=null", "settle root=300 COMPLETED pending=null");
        verify(runtime).steer(TARGET, "run-1", "최근 3개월만");
    }


    @Test
    @DisplayName("run 하나가 넣지 못한 글을 돌려주면 그 글과 함께 완료로 정리한다")
    void singleRunReturnsUnreadText() {
        TurnHandle handle = runningTurn();

        steers.runEnded(handle, succeeded("답", "넣지 못한 글"));
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.completed("넣지 못한 글"));
    }


    @Test
    @DisplayName("빈 답 뒤 다시 물어 run 이 둘이면 첫 run 의 결과로만 정리한다")
    void twoRunsSettleByFirstRun() {
        TurnHandle handle = runningTurn();

        steers.steer(conversation, 1L, "첫 run 에 끼운 글", USER, ROOT);
        steers.runEnded(handle, succeeded("", null));
        steers.nextRunStarting(handle);
        turns.trackRootRun(ROOT, TARGET, "run-2");
        steers.runEnded(handle, succeeded("다시 물은 답", "둘째 run 이 돌려준 글"));
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.completed(null));
    }


    @Test
    @DisplayName("첫 run 이 넘어간 글을 알려 주지 못했으면 다시 물은 run 이 성공해도 확인 못 함으로 정리한다")
    void twoRunsWithUnknownFirstRunSettleUnknown() {
        TurnHandle handle = runningTurn();

        steers.runEnded(handle, result(RunOutcome.SUCCEEDED, "", null, false));
        steers.nextRunStarting(handle);
        steers.runEnded(handle, succeeded("다시 물은 답", null));
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.unknown());
    }


    @Test
    @DisplayName("다시 묻는 run 이 결과 없이 실패하거나 중지돼도 첫 run 의 결과로 정리한다")
    void failedOrStoppedSecondRunStillSettlesByFirstRun() {
        TurnHandle handle = runningTurn();

        steers.runEnded(handle, succeeded("", null));
        steers.nextRunStarting(handle);
        confirmStop(handle);
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.completed(null));
    }


    @Test
    @DisplayName("run 사이에 들어온 글은 런타임에 보내지 않고 거절과 같이 대기열로 둔다")
    void textArrivingBetweenRunsIsRejected() {
        TurnHandle handle = runningTurn();
        steers.runEnded(handle, succeeded("", null));
        steers.nextRunStarting(handle);
        turns.trackRootRun(ROOT, TARGET, "run-2");

        steers.steer(conversation, 7L, "다시 묻는 동안 온 글", USER, ROOT);

        assertThat(ledger.events).containsExactly("reject 7");
        verify(runtime, never()).steer(any(), anyString(), anyString());
        assertThat(steers.acceptingRoot(CONVERSATION)).isEmpty();
        assertThat(steers.isOpen(CONVERSATION, ROOT)).isFalse();
    }


    @Test
    @DisplayName("중지로 끝나면 돌려준 글과 함께 중지로 정리한다")
    void cancelledRunSettlesStopped() {
        TurnHandle handle = runningTurn();

        steers.runEnded(handle, result(RunOutcome.CANCELLED, null, "넣지 못한 글", true));
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.stopped("넣지 못한 글"));
    }


    @Test
    @DisplayName("중지를 확인했는데 결과를 읽지 못했으면 돌려준 글 없는 중지로 정리한다")
    void confirmedStopWithoutResultSettlesStopped() {
        TurnHandle handle = runningTurn();
        confirmStop(handle);

        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.stopped(null));
    }


    @Test
    @DisplayName("중지했어도 넘어간 글이 있었는지 모르면 확인 못 함으로 정리한다")
    void stoppedRunWithUnknownPendingSettlesUnknown() {
        TurnHandle handle = runningTurn();
        confirmStop(handle);

        steers.runEnded(handle, result(RunOutcome.CANCELLED, null, null, false));
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.unknown());
    }


    @Test
    @DisplayName("결과를 읽지 못하고 끝나면 확인 못 함으로 정리한다")
    void turnEndingWithoutResultSettlesUnknown() {
        TurnHandle handle = runningTurn();

        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.unknown());
    }


    @Test
    @DisplayName("실행 줄을 만들기 전에 끝난 turn 은 정리하지 않고, 끝난 turn 을 두 번 알려도 한 번만 정리한다")
    void settlesOnlyStartedTurnAndOnlyOnce() {
        TurnHandle handle = turns.open(USER, CONVERSATION);
        steers.turnEnded(handle, CONVERSATION);
        assertThat(ledger.settlements).isEmpty();

        turns.rekey(handle, ROOT);
        steers.turnStarted(handle, ROOT);
        steers.turnEnded(handle, CONVERSATION);
        steers.turnEnded(handle, CONVERSATION);

        assertThat(ledger.settlements).hasSize(1);
    }


    @Test
    @DisplayName("정리한 뒤에 온 글은 turn 표시가 남아 있어도 끼우지 않는다")
    void textAfterSettleIsRejected() {
        TurnHandle handle = runningTurn();
        steers.runEnded(handle, succeeded("답", null));
        steers.turnEnded(handle, CONVERSATION);

        steers.steer(conversation, 9L, "늦은 글", USER, ROOT);

        assertThat(ledger.events).containsExactly("settle root=300 COMPLETED pending=null", "reject 9");
        assertThat(handle.steerSettled()).isTrue();
    }


    @Test
    @DisplayName("끼우기 응답을 기다리는 동안 turn 이 끝나면 받은 말풍선을 저장한 뒤에 정리한다")
    void settleWaitsForSteerInFlight() throws InterruptedException {
        TurnHandle handle = runningTurn();
        CountDownLatch sent = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        when(runtime.steer(any(), anyString(), anyString())).thenAnswer(call -> {
            sent.countDown();
            assertThat(answer.await(5, TimeUnit.SECONDS)).isTrue();
            return SteerOutcome.ACCEPTED;
        });
        Thread steering = Thread.ofVirtual().start(() -> steers.steer(conversation, 1L, "늦게 받은 글", USER, ROOT));
        assertThat(sent.await(5, TimeUnit.SECONDS)).isTrue();
        steers.runEnded(handle, succeeded("답", null));
        Thread ending = Thread.ofVirtual().start(() -> steers.turnEnded(handle, CONVERSATION));

        ending.join(200);
        assertThat(ledger.events).as("끼우기가 끝나기 전에는 정리하지 않는다").isEmpty();
        answer.countDown();
        steering.join(5000);
        ending.join(5000);

        assertThat(ledger.events).containsExactly("accept 1 root=300 child=null", "settle root=300 COMPLETED pending=null");
    }


    @Test
    @DisplayName("정리가 실패해도 turn 끝은 예외를 올리지 않고, 다음 차례를 정할 때 같은 방식으로 한 번 다시 정리한다")
    void failedSettleIsRetriedWithSameSettlement() {
        TurnHandle handle = runningTurn();
        steers.runEnded(handle, result(RunOutcome.CANCELLED, null, "넣지 못한 글", true));
        ledger.failSettle = true;

        assertThatCode(() -> steers.turnEnded(handle, CONVERSATION)).doesNotThrowAnyException();
        turns.close(handle);
        assertThat(ledger.settlements).isEmpty();

        ledger.failSettle = false;
        steers.retryFailed(CONVERSATION);
        steers.retryFailed(CONVERSATION);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.stopped("넣지 못한 글"));
    }


    @Test
    @DisplayName("받은 글의 저장이 실패하면 받았는지 모르는 글로 정리한다")
    void failedAcceptSaveFallsBackToUnknown() {
        runningTurn();
        ledger.failAccept = true;

        steers.steer(conversation, 1L, "글", USER, ROOT);

        assertThat(ledger.events).containsExactly("unknown 1 root=300");
    }


    @Test
    @DisplayName("끼우기 결과를 끝내 저장하지 못한 대화는 다음 차례를 정할 때 남은 끼우는 중 글을 정리한다")
    void staleSteeringIsResolvedOnRetry() {
        runningTurn();
        ledger.failAccept = true;
        ledger.failUnknown = true;

        steers.steer(conversation, 1L, "글", USER, ROOT);
        assertThat(ledger.events).isEmpty();

        steers.retryFailed(CONVERSATION);
        steers.retryFailed(CONVERSATION);

        assertThat(ledger.events).containsExactly("resolveStale 20");
    }


    @Test
    @DisplayName("런타임이 거절하면 대기열로 두고, 받았는지 모르면 확인 못 함 글로 남긴다")
    void rejectedAndUnknownOutcomes() {
        runningTurn();
        when(runtime.steer(any(), anyString(), anyString())).thenReturn(SteerOutcome.REJECTED, SteerOutcome.UNKNOWN);

        steers.steer(conversation, 1L, "거절될 글", USER, ROOT);
        steers.steer(conversation, 2L, "모르는 글", USER, ROOT);

        assertThat(ledger.events).containsExactly("reject 1", "unknown 2 root=300");
    }


    @Test
    @DisplayName("런타임 호출이 예외로 끝나면 보내지 못한 것으로 보고 대기열로 둔다")
    void sendFailureIsRejected() {
        runningTurn();
        when(runtime.steer(any(), anyString(), anyString())).thenThrow(new IllegalStateException("key"));

        steers.steer(conversation, 1L, "글", USER, ROOT);

        assertThat(ledger.events).containsExactly("reject 1");
    }


    @Test
    @DisplayName("예약 turn 과 다른 루트 실행의 turn 에는 끼우지 않는다")
    void doesNotSteerIntoOtherKindOrOtherRoot() {
        TurnHandle handle = runningTurn();

        steers.steer(conversation, 1L, "다른 turn 을 보고 판단한 글", USER, ROOT + 1);
        turns.markIntent(handle, new TurnIntent.Scheduled("예약 작업"));
        steers.steer(conversation, 2L, "예약 중 글", USER, null);

        assertThat(ledger.events).containsExactly("reject 1", "reject 2");
        assertThat(steers.acceptingRoot(CONVERSATION)).isEmpty();
        verify(runtime, never()).steer(any(), anyString(), anyString());
    }


    @Test
    @DisplayName("하위 에이전트가 돌면 SUBAGENT, 맡긴 실행만 돌면 DELEGATION 을 말풍선에 적는다")
    void recordsRunningChild() {
        TurnHandle handle = runningTurn();
        ledger.delegationRunning = true;
        steers.steer(conversation, 1L, "맡긴 실행만 돌 때", USER, ROOT);
        turns.subagentStarted(handle);
        steers.steer(conversation, 2L, "하위 에이전트가 돌 때", USER, ROOT);

        assertThat(ledger.events).containsExactly(
            "accept 1 root=300 child=" + SteerChild.DELEGATION, "accept 2 root=300 child=" + SteerChild.SUBAGENT);
    }


    @Test
    @DisplayName("도는 turn 에서는 열린 쪽 작업을, 정리했거나 끝난 turn 에서는 끝난 쪽 작업을 돌린다")
    void whileOpenChoosesByTurnState() {
        TurnHandle handle = runningTurn();
        assertThat(steers.isOpen(CONVERSATION, ROOT)).isTrue();
        assertThat(steers.whileOpen(CONVERSATION, ROOT, () -> "open", () -> "ended")).isEqualTo("open");
        assertThat(steers.whileOpen(CONVERSATION, ROOT + 1, () -> "open", () -> "ended")).isEqualTo("ended");

        steers.turnEnded(handle, CONVERSATION);
        assertThat(steers.whileOpen(CONVERSATION, ROOT, () -> "open", () -> "ended")).isEqualTo("ended");

        turns.close(handle);
        assertThat(steers.whileOpen(CONVERSATION, ROOT, () -> "open", () -> "ended")).isEqualTo("ended");
    }


    @Test
    @DisplayName("이 프로세스가 돌리지 않은 실행은 읽은 결과대로 정리하고, 결과가 없으면 확인 못 함으로 정리한다")
    void settlesRecoveredExecutionByItsResult() {
        steers.settleRecovered(ROOT, CONVERSATION, succeeded("답", "돌아온 글"));
        steers.settleRecovered(ROOT, CONVERSATION, result(RunOutcome.CANCELLED, null, null, true));
        steers.settleRecovered(ROOT, CONVERSATION, null);

        assertThat(ledger.settlements).containsExactly(
            SteerSettlement.completed("돌아온 글"), SteerSettlement.stopped(null), SteerSettlement.unknown());
    }


    @Test
    @DisplayName("카드 사실은 말풍선 없이 도는 실행에 보내고, 받았으면 전하지 못한 일을 부르지 않는다")
    void deliveredCardFactLeavesNothing() {
        TurnHandle handle = turnRunningTool();
        AtomicInteger undelivered = new AtomicInteger();

        steers.tellCardFact(handle, ROOT, "카드 사실", undelivered::incrementAndGet);
        steers.runEnded(handle, succeeded("답", null));
        steers.turnEnded(handle, CONVERSATION);
        turns.close(handle);

        verify(runtime).steer(TARGET, "run-1", "카드 사실");
        assertThat(ledger.events).containsExactly("settle root=300 COMPLETED pending=null");
        assertThat(undelivered).hasValue(0);
    }


    @Test
    @DisplayName("도구가 여럿 함께 돌다 하나만 끝났으면 카드 사실을 보내고, 모두 끝나면 첫 글자 전이어도 보내지 않고 turn 끝에 알린다")
    void cardFactIsSentOnlyWhileToolRuns() {
        TurnHandle handle = runningTurn();
        AtomicInteger undelivered = new AtomicInteger();
        steers.tellCardFact(handle, ROOT, "도구 전 사실", undelivered::incrementAndGet);
        steers.observed(handle, event(RunEventKind.TOOL_STARTED, "call-1"));
        steers.observed(handle, event(RunEventKind.TOOL_STARTED, "call-2"));
        steers.observed(handle, event(RunEventKind.TOOL_COMPLETED, "call-1"));
        steers.tellCardFact(handle, ROOT, "도구 중 사실", undelivered::incrementAndGet);
        steers.observed(handle, event(RunEventKind.TOOL_COMPLETED, "call-2"));
        steers.tellCardFact(handle, ROOT, "첫 글자 전 사실", undelivered::incrementAndGet);
        assertThat(undelivered).as("답이 도는 동안에는 부르지 않는다").hasValue(0);

        steers.runEnded(handle, succeeded("답", null));
        steers.turnEnded(handle, CONVERSATION);
        turns.close(handle);

        verify(runtime).steer(any(), anyString(), anyString());
        verify(runtime).steer(TARGET, "run-1", "도구 중 사실");
        assertThat(undelivered).hasValue(2);
    }


    @Test
    @DisplayName("도구의 끝을 보지 못했어도 스트림이 끊기거나 답 글이나 run 의 끝이 오거나 짝 없는 끝 사건이 오면 카드 사실을 보내지 않는다")
    void cardFactIsNotSentWhenToolStateIsUnknown() {
        TurnHandle handle = runningTurn();
        AtomicInteger undelivered = new AtomicInteger();
        List<Runnable> lost = List.of(
            () -> steers.observationEnded(handle),
            () -> steers.observed(handle, event(RunEventKind.MESSAGE_DELTA, null)),
            () -> steers.observed(handle, event(RunEventKind.RUN_COMPLETED, null)),
            () -> steers.observed(handle, event(RunEventKind.TOOL_COMPLETED, "call-other")),
            () -> steers.observed(handle, event(RunEventKind.TOOL_COMPLETED, null)));
        for (Runnable end : lost) {
            steers.observed(handle, event(RunEventKind.TOOL_STARTED, "call-1"));
            end.run();
            steers.tellCardFact(handle, ROOT, "모르는 때의 사실", undelivered::incrementAndGet);
        }
        steers.runEnded(handle, succeeded("답", null));
        steers.turnEnded(handle, CONVERSATION);
        turns.close(handle);

        verify(runtime, never()).steer(any(), anyString(), anyString());
        assertThat(undelivered).hasValue(lost.size());
    }


    private static RunEvent event(RunEventKind kind, String toolCallId) {
        return new RunEvent(kind, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, toolCallId);
    }


    @Test
    @DisplayName("사용자 글과 카드 사실이 함께 돌아오면 사용자 글만 정리에 넘기고 카드 사실은 따로 한 번 알린다")
    void returnedCardFactIsSeparatedFromUserText() {
        TurnHandle handle = turnRunningTool();
        AtomicInteger undelivered = new AtomicInteger();

        steers.steer(conversation, 1L, "최근 3개월만", USER, ROOT);
        steers.tellCardFact(handle, ROOT, "카드 사실", undelivered::incrementAndGet);
        steers.runEnded(handle, succeeded("답", "최근 3개월만\n카드 사실"));
        steers.turnEnded(handle, CONVERSATION);
        steers.turnEnded(handle, CONVERSATION);
        turns.close(handle);

        assertThat(ledger.settlements).containsExactly(SteerSettlement.completed("최근 3개월만"));
        assertThat(undelivered).hasValue(1);
    }


    @Test
    @DisplayName("거절된 카드 사실은 turn 이 끝날 때 알리고, 다시 묻는 run 에는 보내지 않는다")
    void rejectedCardFactIsReportedAtEnd() {
        TurnHandle handle = turnRunningTool();
        AtomicInteger undelivered = new AtomicInteger();
        when(runtime.steer(any(), anyString(), anyString())).thenReturn(SteerOutcome.REJECTED);
        steers.tellCardFact(handle, ROOT, "거절된 사실", undelivered::incrementAndGet);
        steers.runEnded(handle, succeeded("", null));
        steers.nextRunStarting(handle);
        steers.tellCardFact(handle, ROOT, "늦은 사실", undelivered::incrementAndGet);
        assertThat(undelivered).as("답이 도는 동안에는 부르지 않는다").hasValue(0);

        steers.runEnded(handle, succeeded("다시 물은 답", null));
        steers.turnEnded(handle, CONVERSATION);
        turns.close(handle);

        verify(runtime, never()).steer(TARGET, "run-1", "늦은 사실");
        assertThat(undelivered).hasValue(2);
    }


    @Test
    @DisplayName("받았는지 모르거나 사용자가 멈춘 turn 의 카드 사실은 전하지 못한 일로 보지 않는다")
    void unknownOrStoppedCardFactIsNotReported() {
        TurnHandle handle = turnRunningTool();
        AtomicInteger undelivered = new AtomicInteger();
        when(runtime.steer(any(), anyString(), anyString())).thenReturn(SteerOutcome.UNKNOWN);
        steers.tellCardFact(handle, ROOT, "모르는 사실", undelivered::incrementAndGet);
        steers.runEnded(handle, succeeded("답", null));
        steers.turnEnded(handle, CONVERSATION);
        turns.close(handle);

        TurnHandle stopped = turnRunningTool();
        when(runtime.steer(any(), anyString(), anyString())).thenReturn(SteerOutcome.REJECTED);
        steers.tellCardFact(stopped, ROOT, "멈추기 전 사실", undelivered::incrementAndGet);
        confirmStop(stopped);
        steers.tellCardFact(stopped, ROOT, "멈춘 뒤 사실", undelivered::incrementAndGet);
        steers.runEnded(stopped, result(RunOutcome.CANCELLED, null, null, true));
        turns.markStopped(stopped);
        steers.turnEnded(stopped, CONVERSATION);
        turns.close(stopped);

        assertThat(undelivered).hasValue(0);
    }


    @Test
    @DisplayName("받을 답을 이미 정리했거나 다른 답이면 보내지 않고, turn 이 닫힐 때 알린다")
    void cardFactAfterEndIsReportedAtClose() {
        TurnHandle handle = turnRunningTool();
        AtomicInteger undelivered = new AtomicInteger();
        steers.tellCardFact(handle, ROOT + 1, "다른 답의 카드", undelivered::incrementAndGet);
        steers.turnEnded(handle, CONVERSATION);
        steers.tellCardFact(handle, ROOT, "정리한 뒤의 사실", undelivered::incrementAndGet);
        assertThat(undelivered).as("닫히기 전에는 부르지 않는다").hasValue(0);
        turns.close(handle);

        verify(runtime, never()).steer(any(), anyString(), anyString());
        assertThat(undelivered).hasValue(2);
    }


    /** 카드 사실을 알린 때다. */
    private enum Told {
        TOOL_RUNNING,
        WRITING,
        STOP_REQUESTED,
        SETTLED,
        CLOSED
    }

    /** 답이 끝난 모양이다. */
    private enum Ended {
        NORMAL,
        STOP_CONFIRMED,
        /** 결과를 정리한 뒤에야 중지가 확정됐다. */
        STOP_CONFIRMED_LATE,
        STOP_FAILED_THEN_NORMAL,
        /** 결과는 취소인데 중지 응답을 잃어 확정하지 못했다. */
        CANCELLED_WITHOUT_CONFIRM;


        private boolean stopped() {
            return this != NORMAL && this != STOP_FAILED_THEN_NORMAL;
        }
    }


    static Stream<Arguments> cardFactCases() {
        return Stream.of(Told.values()).flatMap(told -> Stream.of(Ended.values())
            .flatMap(ended -> Stream.of(false, true).map(reattached -> Arguments.of(told, ended, reattached))));
    }


    @ParameterizedTest(name = "알린 때 {0}, 끝난 모양 {1}, 다시 붙음 {2}")
    @MethodSource("cardFactCases")
    @DisplayName("전하지 못한 카드 사실은 언제 알렸든 답이 닫힐 때 한 번 정하고, 중지로 닫힌 답이면 알리지 않는다")
    void undeliveredCardFactIsDecidedOnceAtClose(Told told, Ended ended, boolean reattached) {
        TurnHandle handle = reattached ? reattachedTurn() : turnRunningTool();
        AtomicInteger undelivered = new AtomicInteger();
        Consumer<Told> tellAt = now -> {
            if (told == now) {
                steers.tellCardFact(handle, ROOT, "카드 사실", undelivered::incrementAndGet);
            }
        };
        tellAt.accept(Told.TOOL_RUNNING);
        steers.observed(handle, event(RunEventKind.MESSAGE_DELTA, null));
        tellAt.accept(Told.WRITING);
        if (ended != Ended.NORMAL || told == Told.STOP_REQUESTED) {
            turns.cancel(handle);
        }
        tellAt.accept(Told.STOP_REQUESTED);
        if (ended == Ended.STOP_CONFIRMED) {
            turns.confirmStop(handle);
            turns.endStop(handle, false);
        } else if (ended == Ended.STOP_FAILED_THEN_NORMAL || ended == Ended.CANCELLED_WITHOUT_CONFIRM) {
            turns.endStop(handle, true);
            assertThat(handle.cancelled().get()).as("중지 응답을 받지 못해 표시가 내려간다").isFalse();
        }
        // ChatTurnRunner 와 RestartReconciler 는 결과가 취소면 확정되지 않았어도 정리와 닫기 전에 멈췄다고 적는다
        if (ended.stopped()) {
            turns.markStopped(handle);
        }
        if (!reattached) {
            steers.runEnded(handle, ended.stopped() ? result(RunOutcome.CANCELLED, null, null, true) : succeeded("답", null));
            steers.turnEnded(handle, CONVERSATION);
        }
        tellAt.accept(Told.SETTLED);
        if (ended == Ended.STOP_CONFIRMED_LATE) {
            turns.confirmStop(handle);
            turns.endStop(handle, false);
        }
        assertThat(undelivered).as("닫히기 전에는 정하지 않는다").hasValue(0);
        turns.close(handle);
        tellAt.accept(Told.CLOSED);
        turns.close(handle);

        boolean delivered = told == Told.TOOL_RUNNING && !reattached;
        verify(runtime, times(delivered ? 1 : 0)).steer(any(), anyString(), anyString());
        assertThat(undelivered).hasValue(delivered || ended.stopped() ? 0 : 1);
    }


    /** 서버가 다시 뜬 뒤 다시 붙은 turn 이다. 끼우기를 시작하지 않아 루트 run 도 종류도 없다. */
    private TurnHandle reattachedTurn() {
        TurnHandle handle = turns.openRecovered(USER, CONVERSATION);
        turns.rekey(handle, ROOT);
        turns.trackRun(ROOT, TARGET, "run-1");
        return handle;
    }


    /** 루트 run 이 도구를 실행하는 중인 turn 이다. */
    private TurnHandle turnRunningTool() {
        TurnHandle handle = runningTurn();
        steers.observed(handle, event(RunEventKind.TOOL_STARTED, "call-1"));
        return handle;
    }


    /** 루트 run 이 도는, 사람이 보낸 질문의 turn 이다. */
    private TurnHandle runningTurn() {
        TurnHandle handle = turns.open(USER, CONVERSATION);
        turns.rekey(handle, ROOT);
        turns.markIntent(handle, new TurnIntent.Fresh(List.of()));
        steers.turnStarted(handle, ROOT);
        turns.trackRootRun(ROOT, TARGET, "run-1");
        return handle;
    }


    private void confirmStop(TurnHandle handle) {
        turns.cancel(handle);
        turns.confirmStop(handle);
    }


    private static RunResult succeeded(String output, String pendingSteer) {
        return result(RunOutcome.SUCCEEDED, output, pendingSteer, true);
    }


    private static RunResult result(RunOutcome outcome, String output, String pendingSteer, boolean pendingSteerKnown) {
        return new RunResult("run", "session", outcome, "label", output, "model", "provider", null, null, null, pendingSteer,
            pendingSteerKnown, false);
    }


    /** 말풍선 행을 저장하는 대신 받은 호출을 차례대로 적는다. */
    private static final class FakeLedger implements TurnSteerLedger {
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<SteerSettlement> settlements = new ArrayList<>();
        volatile boolean failSettle;
        volatile boolean failAccept;
        volatile boolean failUnknown;
        volatile boolean delegationRunning;


        @Override
        public void settle(Long rootExecutionId, Long conversationId, SteerSettlement settlement) {
            if (failSettle) {
                throw new IllegalStateException("settle");
            }
            settlements.add(settlement);
            events.add("settle root=" + rootExecutionId + " " + settlement.kind() + " pending=" + settlement.pendingSteer());
        }


        @Override
        public void accept(Conversation conversation, Long pendingId, String text, Long userId, Long executionId, SteerChild child) {
            if (failAccept) {
                throw new IllegalStateException("accept");
            }
            events.add("accept " + pendingId + " root=" + executionId + " child=" + child);
        }


        @Override
        public void reject(Conversation conversation, Long pendingId) {
            events.add("reject " + pendingId);
        }


        @Override
        public void unknown(Conversation conversation, Long pendingId, String text, Long userId, Long executionId) {
            if (failUnknown) {
                throw new IllegalStateException("unknown");
            }
            events.add("unknown " + pendingId + " root=" + executionId);
        }


        @Override
        public void resolveStaleSteering(Long conversationId) {
            events.add("resolveStale " + conversationId);
        }


        @Override
        public boolean delegationRunning(Long conversationId) {
            return delegationRunning;
        }


        @Override
        public void carryForward(Long conversationId, List<Long> messageIds) {
            events.add("carryForward");
        }


        @Override
        public void announce(Conversation conversation, List<Long> messageIds) {
            events.add("announce");
        }
    }
}
