package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.application.ScenarioMeaningJudge.JudgeFailed;
import com.bifos.assistant.quality.application.ScenarioMeaningJudge.Verdict;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 시나리오 판정기가 모델의 한 줄 JSON 을 읽고, 실행 실패와 형식 오류를 실행 오류로 올리며 실행 줄을 남기는지 본다. */
class ScenarioMeaningJudgeTest {

    private final ExecutionRecorder executions = mock(ExecutionRecorder.class);
    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final ModelTierService modelTiers = mock(ModelTierService.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final RunResult result = mock(RunResult.class);
    private final Agent agent = mock(Agent.class);
    private final CurrentUser evaluation = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
    private ScenarioMeaningJudge judge;


    @BeforeEach
    void setUp() {
        judge = new ScenarioMeaningJudge(executions, runtimes, modelTiers);
        when(modelTiers.detachedChoice(evaluation, agent)).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(executions.startDetached(eq(evaluation), eq(agent), any(), any())).thenReturn(execution);
        when(runtimes.of(any())).thenReturn(runtime);
        when(runtime.submit(any())).thenReturn("run-1");
        when(runtime.awaitCompletion(any(), eq("run-1"))).thenReturn(result);
        when(result.succeeded()).thenReturn(true);
    }


    @Test
    @DisplayName("모델이 일치라고 답하면 일치와 근거를 돌려주고, 입력은 표지와 기대한 뜻, 답만 담으며 실행 줄을 성공으로 끝낸다")
    void readsTheVerdict() {
        when(result.output()).thenReturn("판정: {\"match\": true, \"reason\": \"같은 일을 다른 말로 한다\"}");

        Verdict verdict = judge.judge(evaluation, agent, "보험 서류를 챙긴다", "자동차 보험 갱신 서류 제출을 잡아 두었어요");

        assertThat(verdict).isEqualTo(new Verdict(true, "같은 일을 다른 말로 한다"));
        ArgumentCaptor<RunCommand> command = ArgumentCaptor.forClass(RunCommand.class);
        verify(runtime).submit(command.capture());
        assertThat(command.getValue().input()).startsWith(ScenarioMeaningJudge.PROMPT_MARK)
            .contains("보험 서류를 챙긴다", "자동차 보험 갱신 서류 제출을 잡아 두었어요");
        verify(executions).complete(eq(execution), eq(agent), eq(result), any());
    }


    @Test
    @DisplayName("답이 JSON 이 아니거나 실행이 실패하면 판정 실패이고 실행 줄은 실패로 남는다")
    void failuresAreJudgeErrors() {
        when(result.output()).thenReturn("같은 뜻이에요");
        assertThatThrownBy(() -> judge.judge(evaluation, agent, "뜻", "답")).isInstanceOf(JudgeFailed.class);
        verify(executions).fail(eq(execution), eq(agent), eq(result), any(), eq("SCENARIO_JUDGE_INVALID"));

        when(result.succeeded()).thenReturn(false);
        when(result.statusLabel()).thenReturn("failed");
        assertThatThrownBy(() -> judge.judge(evaluation, agent, "뜻", "답")).isInstanceOf(JudgeFailed.class);
        verify(executions).fail(eq(execution), eq(agent), eq(result), any(), eq("FAILED"));
        verify(executions, never()).complete(any(), any(), any(), any());
    }


    @Test
    @DisplayName("근거는 정해진 길이로 자르고, match 가 참거짓이 아니면 읽지 않는다")
    void parseLimits() {
        Verdict longReason = ScenarioMeaningJudge.parse("{\"match\": false, \"reason\": \"" + "가".repeat(300) + "\"}");

        assertThat(longReason.match()).isFalse();
        assertThat(longReason.reason()).hasSize(ScenarioMeaningJudge.MAX_REASON_CHARS);
        assertThat(ScenarioMeaningJudge.parse("{\"match\": \"yes\"}")).isNull();
        assertThat(ScenarioMeaningJudge.parse(null)).isNull();
    }
}
