package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.delegation.domain.RunningDelegation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.orchestration.work.application.dto.DelegationWait;
import com.bifos.assistant.orchestration.work.application.support.DelegatorWaits;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DelegationWaiterTest {

    private static final Long ROOT_ID = 10L;
    private static final Long CHILD_ID = 11L;
    private static final Long WORK_ID = 12L;

    private final AgentDelegationService delegations = mock(AgentDelegationService.class);
    private final TurnCancellation turns = mock(TurnCancellation.class);
    private final ProactiveCheckGuard checkGuard = mock(ProactiveCheckGuard.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final DelegatedAsks asks = mock(DelegatedAsks.class);
    private final DelegatedSubtaskRepository subtasks = mock(DelegatedSubtaskRepository.class);
    private final MovableClock clock = new MovableClock(Instant.parse("2026-11-21T00:00:00Z"));
    private final DelegatorWaits waits = new DelegatorWaits(clock);
    private Duration waitMax = Duration.ofMinutes(2);
    private DelegationWaiter waiter;


    @BeforeEach
    void setUp() {
        LiveProperties<DelegationProperties> properties = LiveProperties.fixed(DelegationProperties.class,
            new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 100, Duration.ofSeconds(20), waitMax));
        waiter = new DelegationWaiter(delegations, turns, checkGuard, properties, executions, clock, subtasks,
            mock(WorkViews.class), mock(WorkFinisher.class), mock(WorkResultSource.class), mock(AgentService.class),
            asks, waits);
    }


    @Test
    @DisplayName("도는 turn 의 예산은 처음 기다린 때부터 흐른 시간으로 줄고 상한이 지나면 0 이며 다른 루트는 따로 센다")
    void budgetShrinksFromFirstWaitAndExpires() {
        Duration max = Duration.ofMinutes(2);
        when(turns.find(ROOT_ID)).thenReturn(Optional.of(mock(TurnHandle.class)));

        assertThat(waiter.remaining(ROOT_ID, max)).isEqualTo(max);
        clock.advance(Duration.ofSeconds(30));
        assertThat(waiter.remaining(ROOT_ID, max)).isEqualTo(Duration.ofSeconds(90));
        assertThat(waiter.remaining(99L, max)).as("다른 루트는 따로 센다").isEqualTo(max);
        clock.advance(Duration.ofMinutes(2));
        assertThat(waiter.remaining(ROOT_ID, max)).isZero();
        assertThat(waiter.remaining(ROOT_ID, Duration.ZERO)).isZero();
    }


    @Test
    @DisplayName("같은 turn 이 오래 돌아 상한의 두 배가 지나도 그 답의 남은 시간은 0 이다")
    void sameTurnDoesNotGetBudgetAgainAfterLongTime() {
        Duration max = Duration.ofMinutes(2);
        when(turns.find(ROOT_ID)).thenReturn(Optional.of(mock(TurnHandle.class)));

        waiter.remaining(ROOT_ID, max);
        clock.advance(Duration.ofMinutes(5));
        waiter.remaining(99L, max);

        assertThat(waiter.remaining(ROOT_ID, max)).isZero();
    }


    @Test
    @DisplayName("닫힌 turn 의 기록은 다른 루트가 부를 때 지워져 같은 번호가 다시 오면 새로 센다")
    void closedTurnEntryIsRemoved() {
        Duration max = Duration.ofMinutes(2);

        waiter.remaining(ROOT_ID, max);
        clock.advance(Duration.ofMinutes(5));
        waiter.remaining(99L, max);

        assertThat(waiter.remaining(ROOT_ID, max)).isEqualTo(max);
    }


    @Test
    @DisplayName("대화 turn 의 루트가 맡긴 실행이 끝나면 다시 읽은 줄을 전해도 된다고 돌려준다")
    void returnsDeliverableWhenChildEndsWithinBudget() {
        RunningDelegation running = new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "child"));
        running.markEnded();
        when(delegations.running(CHILD_ID)).thenReturn(running);
        AgentExecution ended = child(ExecutionStatus.SUCCEEDED);

        DelegationWait waited = waiter.await(root(), CHILD_ID);

        assertThat(waited.execution()).isSameAs(ended);
        assertThat(waited.deliverable()).isTrue();
    }


    @Test
    @DisplayName("맡은 실행 아래에 열린 질문이 생기면 실행이 돌고 있어도 기다림을 풀고 결과는 전하지 않는다")
    void releasesWhenChildBranchHasAnOpenQuestion() {
        RunningDelegation running = mock(RunningDelegation.class);
        when(running.awaitEnded(any(Duration.class))).thenReturn(true);
        when(delegations.running(CHILD_ID)).thenReturn(running);
        AgentExecution execution = child(ExecutionStatus.RUNNING);
        when(asks.askingUnder(execution)).thenReturn(true);

        DelegationWait waited = waiter.await(root(), CHILD_ID);

        assertThat(waited.waited()).isTrue();
        assertThat(waited.asking()).isTrue();
        assertThat(waited.deliverable()).isFalse();
        verify(running, never()).awaitEnded(any(Duration.class));
    }


    @Test
    @DisplayName("맡긴 결과를 기다리는 동안만 기다리는 실행으로 적고, 기다리기 시작하기 전의 시각으로 물으면 없다")
    void marksDelegatorOnlyWhileWaiting() {
        AgentExecution origin = root();
        when(origin.id()).thenReturn(ROOT_ID);
        Instant started = clock.instant();
        AtomicReference<Set<Long>> during = new AtomicReference<>();
        AtomicReference<Set<Long>> before = new AtomicReference<>();
        RunningDelegation running = mock(RunningDelegation.class);
        when(running.awaitEnded(any(Duration.class))).thenAnswer(call -> {
            during.set(waits.waitingSince(started));
            before.set(waits.waitingSince(started.minusMillis(1)));
            return true;
        });
        when(delegations.running(CHILD_ID)).thenReturn(running);
        child(ExecutionStatus.SUCCEEDED);

        waiter.await(origin, CHILD_ID);

        assertThat(during.get()).containsExactly(ROOT_ID);
        assertThat(before.get()).isEmpty();
        assertThat(waits.waitingSince(clock.instant())).as("기다림이 끝났다").isEmpty();
    }


    @Test
    @DisplayName("대화에서 맡긴 일의 하위 작업들을 기다리는 동안에도 기다리는 실행으로 적고, 끝나거나 도중에 실패하면 지운다")
    void marksDelegatorWhileWaitingForWork() {
        // 테스트 시계는 스스로 가지 않아 마감이 지나지 않는다. 상한을 줄여 POLL 1초를 쉬지 않게 한다.
        waitMax = Duration.ofMillis(10);
        setUp();
        AgentExecution origin = root();
        when(origin.id()).thenReturn(ROOT_ID);
        List<DelegatedSubtask> running = List.of(subtask(SubtaskStatus.RUNNING));
        List<DelegatedSubtask> ended = List.of(subtask(SubtaskStatus.SUCCEEDED));
        AtomicReference<Set<Long>> during = new AtomicReference<>();
        when(subtasks.findByWorkIdOrderBySeqAsc(WORK_ID)).thenReturn(running).thenAnswer(call -> {
            during.set(waits.waitingSince(clock.instant()));
            return ended;
        }).thenReturn(running).thenThrow(new IllegalStateException("read failed"));

        assertThat(waiter.awaitWork(origin, WORK_ID).waited()).isTrue();

        assertThat(during.get()).containsExactly(ROOT_ID);
        assertThat(waits.waitingSince(clock.instant())).as("기다림이 끝났다").isEmpty();

        assertThatThrownBy(() -> waiter.awaitWork(origin, WORK_ID)).isInstanceOf(IllegalStateException.class);
        assertThat(waits.waitingSince(clock.instant())).as("기다리다 실패했다").isEmpty();
    }


    private static DelegatedSubtask subtask(SubtaskStatus status) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        when(row.status()).thenReturn(status);
        return row;
    }


    @Test
    @DisplayName("실패로 끝나도 결과로 전한다")
    void deliversFailedResult() {
        RunningDelegation running = new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "child"));
        running.markEnded();
        when(delegations.running(CHILD_ID)).thenReturn(running);
        child(ExecutionStatus.FAILED);

        assertThat(waiter.await(root(), CHILD_ID).deliverable()).isTrue();
    }


    @Test
    @DisplayName("상한이 0 이거나 손자 위임이거나 먼저 살펴보기 트리면 기다리지 않고 전하지 않는다")
    void doesNotWaitOutsideTarget() {
        RunningDelegation running = new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "child"));
        when(delegations.running(CHILD_ID)).thenReturn(running);
        child(ExecutionStatus.RUNNING);

        AgentExecution grandParent = mock(AgentExecution.class);
        when(grandParent.parentExecutionId()).thenReturn(5L);
        assertThat(waiter.await(grandParent, CHILD_ID).deliverable()).isFalse();

        AgentExecution check = root();
        when(checkGuard.isCheckTree(check)).thenReturn(true);
        assertThat(waiter.await(check, CHILD_ID).deliverable()).isFalse();

        waitMax = Duration.ZERO;
        setUp();
        long started = System.nanoTime();
        assertThat(waiter.await(root(), CHILD_ID).deliverable()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(500));
    }


    @Test
    @DisplayName("맡은 실행이 비서와 같은 profile 이면 그 도구 호출이 기다림 뒤에 서므로 기다리지 않는다")
    void doesNotWaitForSameProfileChild() {
        RunningDelegation running = new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "assistant"));
        when(delegations.running(CHILD_ID)).thenReturn(running);
        AgentExecution child = child(ExecutionStatus.RUNNING);
        when(child.profileName()).thenReturn("assistant");
        AgentExecution origin = root();
        when(origin.profileName()).thenReturn("assistant");

        long started = System.nanoTime();
        DelegationWait waited = waiter.await(origin, CHILD_ID);

        assertThat(waited.waited()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(500));
    }


    @Test
    @DisplayName("루트 turn 에 중지 표시가 서면 곧 풀리고, 끝난 결과도 전하지 않는다")
    void releasesAndDoesNotDeliverWhenRootStopped() {
        RunningDelegation running = new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "child"));
        running.markEnded();
        when(delegations.running(CHILD_ID)).thenReturn(running);
        child(ExecutionStatus.CANCELLED);
        when(turns.isCancelled(ROOT_ID)).thenReturn(true);

        DelegationWait waited = waiter.await(root(), CHILD_ID);

        assertThat(waited.deliverable()).isFalse();
        assertThat(waited.execution().status()).isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("예산이 다 되면 도는 실행을 RUNNING 으로 돌려주고 전하지 않는다")
    void returnsRunningWhenBudgetRunsOut() {
        waitMax = Duration.ofMillis(1);
        setUp();
        when(delegations.running(CHILD_ID)).thenReturn(new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "child")));
        child(ExecutionStatus.RUNNING);
        clock.autoAdvance(Duration.ofMillis(5));

        DelegationWait waited = waiter.await(root(), CHILD_ID);

        assertThat(waited.deliverable()).isFalse();
        assertThat(waited.execution().status()).isEqualTo(ExecutionStatus.RUNNING);
    }


    private AgentExecution root() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.parentExecutionId()).thenReturn(null);
        when(origin.treeRootId()).thenReturn(ROOT_ID);
        return origin;
    }


    private AgentExecution child(ExecutionStatus status) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.status()).thenReturn(status);
        when(executions.findById(CHILD_ID)).thenReturn(Optional.of(execution));
        return execution;
    }


    /** 테스트가 옮기는 시계다. {@link #autoAdvance} 를 주면 읽을 때마다 그만큼 간다. */
    private static final class MovableClock extends Clock {
        private final AtomicReference<Instant> now;
        private Duration step = Duration.ZERO;


        MovableClock(Instant start) {
            now = new AtomicReference<>(start);
        }


        void advance(Duration duration) {
            now.updateAndGet(value -> value.plus(duration));
        }


        void autoAdvance(Duration duration) {
            step = duration;
        }


        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now.getAndUpdate(value -> value.plus(step));
        }
    }
}
