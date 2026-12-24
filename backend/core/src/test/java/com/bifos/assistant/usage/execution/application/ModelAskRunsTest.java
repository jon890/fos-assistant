package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.testsupport.TestModelAskRuns;
import com.bifos.assistant.usage.execution.application.dto.ModelAsk;
import com.bifos.assistant.usage.execution.application.dto.UnfinishedRun;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** 모델에게 한 번 묻는 실행이 번호를 남기고, 결과를 받지 못한 원격 실행을 정한 대로 정리하는지 본다. */
class ModelAskRunsTest {

    private static final RuntimeTarget TARGET = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad");
    private static final RunCommand COMMAND = new RunCommand(TARGET, "질문", "지시문", "session", "p1", "m1", null);

    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class);
    private final ExecutionRecorder recorder = mock(ExecutionRecorder.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final RunResult result = mock(RunResult.class);
    private final ModelAskRuns asks = TestModelAskRuns.of(runtimes, limiter, recorder);


    @BeforeEach
    void setUp() {
        when(runtimes.of(TARGET)).thenReturn(runtime);
        when(runtime.submit(COMMAND)).thenReturn("run-1");
        when(execution.id()).thenReturn(90L);
        when(execution.userId()).thenReturn(5L);
    }


    @Test
    @DisplayName("보낸 직후 부르는 쪽에 번호를 알리고 실행 줄에 적은 뒤 정한 한도로 기다린 결과를 돌려준다")
    void returnsResultAfterRecordingRunId() {
        @SuppressWarnings("unchecked")
        Consumer<String> onSubmitted = mock(Consumer.class);
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenReturn(result);

        assertThat(asks.run(ask(UnfinishedRun.HOLD_SLOT), onSubmitted, Supplier::get)).isSameAs(result);

        InOrder order = inOrder(runtime, onSubmitted, recorder);
        order.verify(runtime).submit(COMMAND);
        order.verify(onSubmitted).accept("run-1");
        order.verify(recorder).attachRunId(execution, "run-1");
        order.verify(runtime).awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT);
        verify(runtime, never()).stop(any(), any());
        verifyNoInteractions(limiter);
    }


    @Test
    @DisplayName("결과를 받지 못하면 원격 실행이 끝날 때까지 사용자 자리를 쥐고 그 예외를 그대로 던진다")
    void holdsSlotWhenResultIsMissing() {
        IllegalStateException failure = new IllegalStateException("poll");
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenThrow(failure);

        assertThatThrownBy(() -> asks.run(ask(UnfinishedRun.HOLD_SLOT))).isSameAs(failure);

        verify(limiter).holdUntilRemoteEnds(5L, 90L, TARGET, "run-1", false);
        verify(runtime, never()).stop(any(), any());
    }


    @Test
    @DisplayName("멈추기로 정한 실행은 자리를 쥐지 않고 멈추라고 보내며, 멈추지 못해도 처음 예외를 던진다")
    void stopsWithoutHoldingSlot() {
        IllegalStateException failure = new IllegalStateException("poll");
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenThrow(failure);
        doThrow(new IllegalStateException("stop")).when(runtime).stop(TARGET, "run-1");

        assertThatThrownBy(() -> asks.run(ask(UnfinishedRun.STOP))).isSameAs(failure);

        verify(runtime).stop(TARGET, "run-1");
        verifyNoInteractions(limiter);
    }


    @Test
    @DisplayName("번호를 실행 줄에 적지 못해도 이미 보낸 원격 실행을 정리한다")
    void settlesWhenRunIdCannotBeRecorded() {
        doThrow(new IllegalStateException("db")).when(recorder).attachRunId(execution, "run-1");

        assertThatThrownBy(() -> asks.run(ask(UnfinishedRun.HOLD_SLOT))).hasMessage("db");

        verify(limiter).holdUntilRemoteEnds(5L, 90L, TARGET, "run-1", false);
    }


    @Test
    @DisplayName("부르는 쪽이 더 짧은 상한에 그만두면 결과를 받지 못한 것으로 정리한다")
    void settlesWhenCallerGivesUpWaiting() {
        assertThatThrownBy(() -> asks.run(ask(UnfinishedRun.STOP), runId -> {
        }, waiting -> {
            throw new IllegalStateException("limit");
        })).hasMessage("limit");

        verify(runtime).stop(TARGET, "run-1");
    }


    @Test
    @DisplayName("보내지 못하면 정리할 원격 실행이 없다")
    void nothingToSettleWhenSubmitFails() {
        when(runtime.submit(COMMAND)).thenThrow(new IllegalStateException("submit"));

        assertThatThrownBy(() -> asks.run(ask(UnfinishedRun.STOP))).hasMessage("submit");

        verify(runtime, never()).stop(any(), any());
        verifyNoInteractions(limiter, recorder);
    }


    @Test
    @DisplayName("실행 줄을 실패로 남기지 못해도 던지지 않고, 실패 코드는 종료 상태를 대문자로 쓴다")
    void failsRowQuietlyAndNamesFailure() {
        doThrow(new IllegalStateException("db")).when(recorder).fail(execution, "X");
        assertThatCode(() -> asks.failQuietly(execution, "X")).doesNotThrowAnyException();

        when(result.statusLabel()).thenReturn("failed", "failed", null);
        assertThat(ModelAskRuns.failureCode(result)).isEqualTo("FAILED");
        assertThat(ModelAskRuns.failureCode(result)).isEqualTo("UNKNOWN");
    }


    private ModelAsk ask(UnfinishedRun unfinished) {
        return new ModelAsk(execution, COMMAND, RunWait.LOGIN_JUDGMENT, unfinished);
    }
}
