package com.bifos.assistant.chat.modelask.application;

import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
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

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestModelAskRuns;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelQuestion;
import com.bifos.assistant.chat.modelask.domain.type.UnfinishedRun;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.chat.modelask.domain.ModelAskCancelled;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** 모델에게 한 번 묻는 실행이 번호를 남기고, 결과를 받지 못한 원격 실행을 정한 대로 정리하는지 본다. */
class ModelAskRunsTest {

    private static final RuntimeTarget TARGET = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad");
    private static final RunCommand COMMAND = new RunCommand(TARGET, "질문", "지시문", "session", "p1", "m1", null);
    private static final ModelChoice CHOICE = ModelChoice.of("p1", "m1", null);

    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class);
    private final ExecutionRecorder recorder = mock(ExecutionRecorder.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final RunResult result = mock(RunResult.class);
    private final Agent agent = mock(Agent.class);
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


    @Test
    @DisplayName("성공한 답을 읽어 돌려주고 실행 줄을 사용량과 함께 끝낸다")
    void readsAnswerAndCompletesRow() {
        when(result.succeeded()).thenReturn(true);
        when(result.output()).thenReturn("답");
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenReturn(result);

        ModelAnswer<Integer> answer = askOnce(question(null, null), String::length);

        assertThat(answer).isEqualTo(new ModelAnswer<>(1, result, null));
        verify(recorder).complete(execution, agent, result, CHOICE);
    }


    @Test
    @DisplayName("실패로 끝난 실행은 정한 코드로, 정한 코드가 없으면 종료 상태로 실행 줄을 실패로 남기고 답을 읽지 않는다")
    void recordsFailedRunWithCode() {
        when(result.statusLabel()).thenReturn("cancelled");
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenReturn(result);

        assertThat(askOnce(question(null, null), String::length)).isEqualTo(new ModelAnswer<>(null, result, "CANCELLED"));
        assertThat(askOnce(question(null, "HERMES_ERROR"), String::length)).isEqualTo(new ModelAnswer<>(null, result, "HERMES_ERROR"));

        verify(recorder).fail(execution, agent, result, CHOICE, "CANCELLED");
        verify(recorder).fail(execution, agent, result, CHOICE, "HERMES_ERROR");
        verify(recorder, never()).complete(any(), any(), any(), any());
    }


    @Test
    @DisplayName("정한 시간 안에 답이 없으면 원격 실행을 멈추고 시간 초과로 실패한다")
    void stopsRunWhenAnswerIsLate() {
        CountDownLatch late = new CountDownLatch(1);
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenAnswer(call -> {
            late.await(5, TimeUnit.SECONDS);
            return result;
        });

        ModelAnswer<Integer> answer = askOnce(question(Duration.ofMillis(50), null), String::length);
        late.countDown();

        assertThat(answer).isEqualTo(new ModelAnswer<>(null, null, ModelAskRuns.TIMED_OUT));
        verify(runtime).stop(TARGET, "run-1");
        verify(recorder).fail(execution, ModelAskRuns.TIMED_OUT);
    }


    @Test
    @DisplayName("시간 제한이 있어도 기다리다 난 오류는 시간 초과가 아니라 그 오류 코드로 남긴다")
    void keepsErrorCodeWithinLimit() {
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThat(askOnce(question(Duration.ofSeconds(5), null), String::length).failureCode()).isEqualTo("HERMES_UNAVAILABLE");

        verify(recorder).fail(execution, "HERMES_UNAVAILABLE");
    }


    @Test
    @DisplayName("보낼 실행을 만들다 실패하거나 그만두면 보내지 않고 그 까닭으로 실행 줄을 실패로 남긴다")
    void doesNotSubmitWhenPreparingFails() {
        assertThat(asks.ask(question(null, null), () -> {
            throw new ApiException(ErrorCode.MODEL_HIDDEN, "hidden");
        }, runId -> {
        }, String::length).failureCode()).isEqualTo("MODEL_HIDDEN");
        assertThat(asks.ask(question(null, null), () -> {
            throw new IllegalStateException("resource");
        }, runId -> {
        }, String::length).failureCode()).isEqualTo("ASK_FAILED");
        assertThat(asks.ask(question(null, null), () -> {
            throw new ModelAskCancelled("STOPPED");
        }, runId -> {
        }, String::length).failureCode()).isEqualTo("STOPPED");

        verify(runtime, never()).submit(any());
        verify(recorder).fail(execution, "MODEL_HIDDEN");
        verify(recorder).fail(execution, "ASK_FAILED");
        verify(recorder).fail(execution, "STOPPED");
    }


    @Test
    @DisplayName("결과를 받은 뒤 실행 줄을 끝내지 못하면 실패로 돌려주되 받은 결과도 함께 돌려준다")
    void returnsResultWhenRowCannotBeCompleted() {
        when(result.succeeded()).thenReturn(true);
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenReturn(result);
        when(recorder.complete(execution, agent, result, CHOICE)).thenThrow(new IllegalStateException("db"));

        assertThat(askOnce(question(null, null), String::length)).isEqualTo(new ModelAnswer<>(null, result, "ASK_FAILED"));
        verify(recorder).fail(execution, "ASK_FAILED");
    }


    private <T> ModelAnswer<T> askOnce(ModelQuestion question, Function<String, T> reader) {
        return asks.ask(question, () -> COMMAND, runId -> {
        }, reader);
    }


    private ModelQuestion question(Duration answerLimit, String failedRunCode) {
        return new ModelQuestion(execution, agent, CHOICE, RunWait.LOGIN_JUDGMENT, answerLimit, UnfinishedRun.STOP, failedRunCode, "ASK_FAILED");
    }


    private ModelAsk ask(UnfinishedRun unfinished) {
        return new ModelAsk(execution, COMMAND, RunWait.LOGIN_JUDGMENT, unfinished);
    }
}
