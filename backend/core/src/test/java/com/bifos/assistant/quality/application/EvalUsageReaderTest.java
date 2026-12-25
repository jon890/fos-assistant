package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 평가 문항의 사용량 합과 고정 모델 불일치 판정을 본다. */
class EvalUsageReaderTest {

    @Test
    @DisplayName("실행 줄의 토큰과 금액을 더하고, 끝난 도구 사건만 세며, 실제로 돈 모델과 실패 코드를 겹치지 않게 모은다")
    void countsExecutionsAndTools() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 0L);
        AgentExecution child = execution("openrouter", "vendor/model:free", ExecutionStatus.FAILED, "HERMES_RUN_FAILED", null, null, 5L, 9L);
        List<ExecutionEvent> events = List.of(event(ExecutionEventType.TOOL_COMPLETED), event(ExecutionEventType.TOOL_STARTED),
            event(ExecutionEventType.TOOL_COMPLETED));

        ItemUsage usage = EvalUsageReader.count(List.of(root, child), events);

        assertThat(usage.executions()).isEqualTo(2);
        assertThat(usage.toolCalls()).isEqualTo(2);
        assertThat(usage.inputTokens()).isEqualTo(100);
        assertThat(usage.outputTokens()).isEqualTo(10);
        // 실제 청구액이 있는 줄은 그 값(5), 없는 줄은 환산액(0)이다
        assertThat(usage.costMicros()).isEqualTo(5L);
        assertThat(usage.served()).containsExactly(new ServedModel("openrouter", "vendor/model:free", null));
        assertThat(usage.errorCodes()).containsExactly("HERMES_RUN_FAILED");
    }


    @Test
    @DisplayName("금액이 확정되지 않은 실행이 하나라도 있으면 일부만 더한 금액을 남기지 않고 모르는 것으로 둔다")
    void leavesCostUnknownWhileAnyExecutionAwaitsCalls() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 7L);
        AgentExecution child = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 50L, 5L, null, 3L);
        when(child.costBasis()).thenReturn(CostBasis.AWAITING_CALLS);

        ItemUsage usage = EvalUsageReader.count(List.of(root, child), List.of());

        assertThat(usage.costMicros()).isNull();
        assertThat(usage.currency()).isNull();
        assertThat(usage.inputTokens()).isEqualTo(150);
        assertThat(usage.executions()).isEqualTo(2);
    }


    @Test
    @DisplayName("에이전트 번호가 없는 이전 답 중 글 판단은 토큰과 금액에는 더하되 실제로 돈 모델에는 넣지 않아 고정 모델 불일치로 만들지 않는다")
    void legacyJudgeRunIsNotServedModel() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 0L);
        AgentExecution judge = execution("openai-codex", "judge-model", ExecutionStatus.SUCCEEDED, null, 20L, 2L, null, 0L);
        when(judge.agentId()).thenReturn(null);

        ItemUsage usage = EvalUsageReader.count(List.of(root, judge), List.of());

        assertThat(usage.inputTokens()).isEqualTo(120);
        assertThat(usage.served()).containsExactly(new ServedModel("openrouter", "vendor/model:free", null));
        assertThat(EvalUsageReader.mismatched(new PinnedModel("openrouter", "vendor/model:free", null), usage)).isFalse();
    }


    @Test
    @DisplayName("에이전트 번호가 있는 답 중 글 판단은 실제로 돈 모델에서 빼고, 다른 모델로 돈 일반 자식 실행은 고정 모델 불일치로 남긴다")
    void judgedRunWithAgentIsNotServedModel() {
        PinnedModel pinned = new PinnedModel("openrouter", "vendor/model:free", null);
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 0L);
        when(root.id()).thenReturn(10L);
        AgentExecution judge = execution("openai-codex", "judge-model", ExecutionStatus.SUCCEEDED, null, 20L, 2L, null, 0L);
        when(judge.id()).thenReturn(11L);
        AgentExecution delegated = execution("openai-codex", "other-model", ExecutionStatus.SUCCEEDED, null, 5L, 1L, null, 0L);
        when(delegated.id()).thenReturn(12L);
        ExecutionEvent judged = event(ExecutionEventType.INTENT_JUDGED);
        when(judged.executionId()).thenReturn(11L);
        ExecutionEvent tool = event(ExecutionEventType.TOOL_COMPLETED);
        when(tool.executionId()).thenReturn(12L);

        ItemUsage judgedOnly = EvalUsageReader.count(List.of(root, judge), List.of(judged));
        ItemUsage withDelegated = EvalUsageReader.count(List.of(root, judge, delegated), List.of(judged, tool));

        assertThat(judgedOnly.inputTokens()).isEqualTo(120);
        assertThat(judgedOnly.served()).containsExactly(new ServedModel("openrouter", "vendor/model:free", null));
        assertThat(EvalUsageReader.mismatched(pinned, judgedOnly)).isFalse();
        assertThat(withDelegated.served()).containsExactly(
            new ServedModel("openrouter", "vendor/model:free", null), new ServedModel("openai-codex", "other-model", null));
        assertThat(EvalUsageReader.mismatched(pinned, withDelegated)).isTrue();
    }


    @Test
    @DisplayName("고정한 provider 나 모델과 다른 실행이 하나라도 있으면 불일치이고, 고정하지 않았으면 불일치가 아니다")
    void mismatchNeedsPinnedModel() {
        PinnedModel pinned = new PinnedModel("openrouter", "vendor/model:free", null);
        ItemUsage same = new ItemUsage(1, 0, 0, 0, null, null, List.of(new ServedModel("openrouter", "vendor/model:free", "low")), List.of());
        ItemUsage other = new ItemUsage(2, 0, 0, 0, null, null,
            List.of(new ServedModel("openrouter", "vendor/model:free", null), new ServedModel("openai-codex", "frontier", null)), List.of());

        assertThat(EvalUsageReader.mismatched(pinned, same)).isFalse();
        assertThat(EvalUsageReader.mismatched(pinned, other)).isTrue();
        assertThat(EvalUsageReader.mismatched(null, other)).isFalse();
    }


    private static AgentExecution execution(
        String provider, String model, ExecutionStatus status, String errorCode, Long input, Long output, Long actual, Long estimated) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.provider()).thenReturn(provider);
        when(execution.model()).thenReturn(model);
        when(execution.status()).thenReturn(status);
        when(execution.errorCode()).thenReturn(errorCode);
        when(execution.inputTokens()).thenReturn(input);
        when(execution.outputTokens()).thenReturn(output);
        when(execution.actualCostMicros()).thenReturn(actual);
        when(execution.estimatedCostMicros()).thenReturn(estimated);
        when(execution.costCurrency()).thenReturn("USD");
        when(execution.agentId()).thenReturn(1L);
        return execution;
    }


    private static ExecutionEvent event(ExecutionEventType type) {
        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.eventType()).thenReturn(type);
        return event;
    }
}
