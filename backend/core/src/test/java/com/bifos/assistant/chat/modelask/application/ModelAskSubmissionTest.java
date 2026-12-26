package com.bifos.assistant.chat.modelask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelask.domain.type.ModelAskKind;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 모델에게 한 번 묻는 실행이 번호를 남기고, 결과를 받지 못한 원격 실행을 정한 대로 정리하는지 본다. */
class ModelAskSubmissionTest {

    private static final RuntimeTarget TARGET = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad");
    private static final RunCommand COMMAND = new RunCommand(TARGET, "질문", "지시문", "session", "p1", "m1", null);
    /** 결과를 받지 못하면 끝날 때까지 자리를 쥐는 물음 */
    private static final ModelAskKind HOLDING = ModelAskKind.LOGIN_JUDGE;
    /** 결과를 받지 못하면 멈추라고만 보내는 물음 */
    private static final ModelAskKind STOPPING = ModelAskKind.MID_TURN_JUDGE;

    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class);
    private final ExecutionRecorder recorder = mock(ExecutionRecorder.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final RunResult result = mock(RunResult.class);
    private final ModelAskSubmission submission = new ModelAskSubmission(runtimes, limiter,
        new StaticListableBeanFactory(Map.of("recorder", recorder)).getBeanProvider(ExecutionRecorder.class), new TrackingBackgroundTasks());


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

        assertThat(submission.run(execution, COMMAND, HOLDING, null, onSubmitted)).isSameAs(result);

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

        assertThatThrownBy(() -> run(HOLDING, null)).isSameAs(failure);

        verify(limiter).holdUntilRemoteEnds(5L, 90L, TARGET, "run-1", false);
        verify(runtime, never()).stop(any(), any());
    }


    @Test
    @DisplayName("멈추기로 정한 실행은 자리를 쥐지 않고 멈추라고 보내며, 멈추지 못해도 처음 예외를 던진다")
    void stopsWithoutHoldingSlot() {
        IllegalStateException failure = new IllegalStateException("poll");
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenThrow(failure);
        doThrow(new IllegalStateException("stop")).when(runtime).stop(TARGET, "run-1");

        assertThatThrownBy(() -> run(STOPPING, null)).isSameAs(failure);

        verify(runtime).stop(TARGET, "run-1");
        verifyNoInteractions(limiter);
    }


    @Test
    @DisplayName("번호를 실행 줄에 적지 못해도 이미 보낸 원격 실행을 정리한다")
    void settlesWhenRunIdCannotBeRecorded() {
        doThrow(new IllegalStateException("db")).when(recorder).attachRunId(execution, "run-1");

        assertThatThrownBy(() -> run(HOLDING, null)).hasMessage("db");

        verify(limiter).holdUntilRemoteEnds(5L, 90L, TARGET, "run-1", false);
    }


    @Test
    @DisplayName("부르는 쪽이 준 더 짧은 상한 안에 답이 없으면 원격 실행을 정리하고 시간 초과를 던진다")
    void settlesWhenAnswerIsLate() {
        CountDownLatch late = new CountDownLatch(1);
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenAnswer(call -> {
            late.await(5, TimeUnit.SECONDS);
            return result;
        });

        assertThatThrownBy(() -> run(STOPPING, Duration.ofMillis(50))).isInstanceOf(AnswerTimedOut.class);
        late.countDown();

        verify(runtime).stop(TARGET, "run-1");
    }


    @Test
    @DisplayName("상한이 있어도 기다리다 난 오류는 시간 초과로 바꾸지 않는다")
    void keepsErrorWithinLimit() {
        IllegalStateException failure = new IllegalStateException("poll");
        when(runtime.awaitCompletion(COMMAND, "run-1", RunWait.LOGIN_JUDGMENT)).thenThrow(failure);

        assertThatThrownBy(() -> run(STOPPING, Duration.ofSeconds(5))).isSameAs(failure);
    }


    @Test
    @DisplayName("보내지 못하면 정리할 원격 실행이 없다")
    void nothingToSettleWhenSubmitFails() {
        when(runtime.submit(COMMAND)).thenThrow(new IllegalStateException("submit"));

        assertThatThrownBy(() -> run(STOPPING, null)).hasMessage("submit");

        verify(runtime, never()).stop(any(), any());
        verifyNoInteractions(limiter, recorder);
    }


    private RunResult run(ModelAskKind kind, Duration limit) {
        return submission.run(execution, COMMAND, kind, limit, runId -> {
        });
    }
}
