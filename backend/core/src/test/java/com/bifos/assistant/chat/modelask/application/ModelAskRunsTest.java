package com.bifos.assistant.chat.modelask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelask.application.TestModelAskRuns.Judging;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.MidTurnMessage;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.StarterScreen;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.JudgmentSessionCleanup;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * 모델에게 한 번 묻는 실행이 던지지 않고 실패를 돌려주는지 본다. 자리마다 다른 한도와 정리, 실패 코드는 {@code ModelAskCallersTest} 가 표로 본다.
 */
class ModelAskRunsTest {

    private static final CurrentUser USER = new CurrentUser(5L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final ModelChoice CHOICE = ModelChoice.of("p1", "m1", null);

    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final AgentRuntimes runtimes = mock(AgentRuntimes.class, call -> runtime);
    private final ExecutionRecorder recorder = mock(ExecutionRecorder.class);
    private final MidTurnJudgeExecutions midTurnRows = mock(MidTurnJudgeExecutions.class);
    private final ModelTierService tiers = mock(ModelTierService.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final AgentExecution root = mock(AgentExecution.class);
    private final RunResult result = mock(RunResult.class);
    private final Agent agent = mock(Agent.class);
    private final ModelAskRuns asks = TestModelAskRuns.of(runtimes, mock(UserExecutionLimiter.class), recorder, tiers,
        new ModelExecutionStart(TestAgentProfileChanges.lockedOn(agent),
            new StaticListableBeanFactory(Map.of()).getBeanProvider(PersonalCredentialFailures.class)),
        mock(PersonalRunFailures.class), mock(LostRunRelease.class), mock(DeployIntake.class),
        new Judging(TestAgentProfileChanges.lockedOn(agent), midTurnRows, mock(LoginJudgeExecutions.class), mock(JudgmentSessionCleanup.class)));


    @BeforeEach
    void setUp() {
        when(agent.id()).thenReturn(3L);
        when(agent.enabled()).thenReturn(true);
        when(agent.isReadableBy(5L)).thenReturn(true);
        when(agent.runtimeTarget()).thenReturn(new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad"));
        when(execution.id()).thenReturn(90L);
        when(tiers.ownerDetachedChoice(any(), any())).thenReturn(new ResolvedModelTier(CHOICE, ModelTier.MEDIUM));
        when(tiers.judgeChoice(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(CHOICE, ModelTier.INSTANT));
        when(recorder.startDetached(any(), any(), any(), any(), any())).thenReturn(execution);
        when(midTurnRows.start(any(), any(), any(), any(), any(), any(), any())).thenReturn(execution);
        when(runtime.submit(any())).thenReturn("run-1");
        when(runtime.awaitCompletion(any(), eq("run-1"), any())).thenReturn(result);
    }


    @Test
    @DisplayName("부르는 쪽이 준 상한 안에 답이 없으면 원격 실행을 멈추고 시간 초과로 실패하며, 다시 물을 수 있다고 알린다")
    void failsWithTimeoutWhenAnswerIsLate() {
        CountDownLatch late = new CountDownLatch(1);
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenAnswer(call -> {
            late.await(5, TimeUnit.SECONDS);
            return result;
        });

        ModelAnswer<String> answer = asks.ask(
            new ModelAsk<>(USER, new MidTurnMessage(root, () -> ModelTier.INSTANT), () -> "지시문", "물음", () -> Duration.ofMillis(50), text -> text));
        late.countDown();

        assertThat(answer.failureCode()).isEqualTo(ModelAskRuns.TIMED_OUT);
        assertThat(answer.unanswered()).isTrue();
        verify(runtime).stop(any(), eq("run-1"));
        verify(recorder).fail(execution, ModelAskRuns.TIMED_OUT);
    }


    @Test
    @DisplayName("설정에서 판단 단계를 읽지 못하면 모델을 비운 줄을 실패로 남기고 보내지 않는다")
    void leavesFailedRowWhenTierCannotBeRead() {
        ModelAnswer<String> answer = asks.ask(new ModelAsk<>(USER, new MidTurnMessage(root, ModelAskRunsTest::unreadable), () -> "지시문", "물음",
            () -> null, text -> text));

        assertThat(answer.prepared()).isFalse();
        assertThat(answer.failureCode()).isEqualTo("MODEL_CHOICE_FAILED");
        verify(midTurnRows).start(eq(USER), eq(agent), eq(ModelChoice.defaults()), isNull(), isNull(), any(), isNull());
        verify(recorder).fail(execution, "MODEL_CHOICE_FAILED");
        verify(runtime, never()).submit(any());
    }


    @Test
    @DisplayName("지시문이나 기다릴 시간을 읽지 못하면 이미 만든 실행 줄을 실패로 남기고 보내지 않는다")
    void leavesFailedRowWhenInstructionsOrLimitCannotBeRead() {
        MidTurnMessage origin = new MidTurnMessage(root, () -> ModelTier.INSTANT);

        assertThat(asks.ask(new ModelAsk<>(USER, origin, ModelAskRunsTest::unreadable, "물음", () -> null, text -> text)).failureCode())
            .isEqualTo("HERMES_ERROR");
        assertThat(asks.ask(new ModelAsk<>(USER, origin, () -> "지시문", "물음", ModelAskRunsTest::unreadable, text -> text)).failureCode())
            .isEqualTo("HERMES_ERROR");

        verify(recorder, times(2)).fail(execution, "HERMES_ERROR");
        verify(runtime, never()).submit(any());
    }


    private static <T> T unreadable() {
        throw new IllegalStateException("unreadable");
    }


    @Test
    @DisplayName("런타임이 종료 상태를 적지 않은 실패는 UNKNOWN 으로 남긴다")
    void namesFailureWithoutStatusUnknown() {
        assertThat(starter().failureCode()).isEqualTo("UNKNOWN");

        verify(recorder).fail(execution, agent, result, CHOICE, "UNKNOWN");
    }


    @Test
    @DisplayName("실행 줄을 실패로 남기지 못해도 던지지 않고 실패를 돌려준다")
    void returnsFailureEvenWhenRowCannotBeFailed() {
        when(runtime.submit(any())).thenThrow(new IllegalStateException("submit"));
        doThrow(new IllegalStateException("db")).when(recorder).fail(any(), anyString());

        ModelAnswer<String> answer = starter();

        assertThat(answer.failureCode()).isEqualTo("STARTER_GENERATION_FAILED");
        assertThat(answer.executionId()).isEqualTo(90L);
        assertThat(answer.cause()).hasMessage("submit");
    }


    @Test
    @DisplayName("물음과 답을 글로 바꿔도 지시문과 입력, 답 글이 나오지 않는다")
    void hidesTextInToString() {
        when(result.succeeded()).thenReturn(true);
        when(result.output()).thenReturn("비밀 답");

        assertThat(starter().value()).isEqualTo("비밀 답");
        assertThat(starter().toString()).doesNotContain("비밀");
        assertThat(new ModelAsk<>(USER, new StarterScreen(agent, false), "비밀 지시", "비밀 물음", text -> text).toString()).doesNotContain("비밀");
    }


    private ModelAnswer<String> starter() {
        return asks.ask(new ModelAsk<>(USER, new StarterScreen(agent, false), null, "물음", text -> text));
    }
}
