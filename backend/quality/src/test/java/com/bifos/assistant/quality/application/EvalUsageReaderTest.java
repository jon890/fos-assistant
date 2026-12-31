package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.application.dto.QuestionUsage;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.ModelUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 평가 문항의 사용량 합과 고정 모델 불일치 판정을 본다. */
class EvalUsageReaderTest {

    private static final PinnedModel PINNED = new PinnedModel("openrouter", "vendor/model:free", null);


    @ParameterizedTest(name = "기록한 모델 {0}, 확인 {1}의 고정 평가 결과는 {2}")
    @CsvSource({"vendor/model:free,false,RUN_FAILED", "other,false,MODEL_MISMATCH", "other,true,MODEL_MISMATCH"})
    @DisplayName("모델 불일치는 확인 누락보다 먼저 보고 일치해도 미확인이면 통과시키지 않는다")
    void rejectsContradictoryEvidence(String model, boolean confirmed, String reason) {
        AgentExecution answer = execution(PINNED.provider(), model, ExecutionStatus.SUCCEEDED, null, 10L, 2L, 7L, null);
        when(answer.id()).thenReturn(11L);
        when(answer.modelConfirmed()).thenReturn(confirmed);
        DeployCheckObserver observer = mock(DeployCheckObserver.class);
        when(observer.roots(31L)).thenReturn(List.of(answer));
        EvalUsageReader reader = new EvalUsageReader(observer, mock(ExecutionEventRepository.class), mock(AgentService.class), mock(AgentRuntimes.class));
        QuestionUsage usage = reader.read(List.of(), 31L, List.of(), true);
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(answer), PINNED, usage, id -> false)).isEqualTo(reason);
    }


    @ParameterizedTest
    @CsvSource({
        "RUNNING, vendor/model:free,",
        "RUNNING, other, MODEL_MISMATCH",
        "RUNNING, , RUN_FAILED",
        "SUCCEEDED, other,"
    })
    @DisplayName("로그인 대기 중인 위임은 실행에서 확인한 모델만 쓰고 완료한 위임은 저장한 모델을 쓴다")
    void checksOpenDelegation(ExecutionStatus status, String liveModel, String expectedReason) {
        AgentExecution root = execution(PINNED.provider(), PINNED.model(), ExecutionStatus.SUCCEEDED, null, 10L, 2L, 7L, null);
        when(root.id()).thenReturn(11L);
        when(root.modelConfirmed()).thenReturn(true);
        AgentExecution child = execution(PINNED.provider(), PINNED.model(), status, null, 5L, 1L, 3L, null);
        when(child.id()).thenReturn(12L);
        when(child.parentExecutionId()).thenReturn(11L);
        when(child.hermesRunId()).thenReturn("child");
        when(child.runtime()).thenReturn(RuntimeKind.HERMES);
        when(child.profileName()).thenReturn("eval-child");
        when(child.modelConfirmed()).thenReturn(status == ExecutionStatus.SUCCEEDED);
        DeployCheckObserver observer = mock(DeployCheckObserver.class);
        when(observer.roots(31L)).thenReturn(List.of(root));
        when(observer.descendants(List.of(11L))).thenReturn(List.of(child));
        AgentService agents = mock(AgentService.class);
        Agent agent = mock(Agent.class);
        when(agents.findById(1L)).thenReturn(Optional.of(agent));
        RuntimeTarget target = new RuntimeTarget(RuntimeKind.HERMES, null, "eval-child");
        when(agent.runtimeTargetOf(RuntimeKind.HERMES, "eval-child")).thenReturn(target);
        AgentRuntimes runtimes = mock(AgentRuntimes.class);
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtimes.of(target)).thenReturn(runtime);
        when(runtime.readRunRuntime(target, "child")).thenReturn(new SessionRuntime(liveModel, PINNED.provider()));
        EvalUsageReader reader = new EvalUsageReader(observer, mock(ExecutionEventRepository.class), agents, runtimes);

        QuestionUsage read = reader.read(List.of(), 31L, List.of(), true);

        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(root), PINNED, read, id -> false)).isEqualTo(expectedReason);
        assertThat(read.usage().costMicros()).isEqualTo(10L);
        if (status == ExecutionStatus.RUNNING) {
            verify(runtime).readRunRuntime(target, "child");
            assertThat(read.byModel()).extracting(ModelUsage::model).contains(liveModel);
        } else {
            verify(runtime, never()).readRunRuntime(target, "child");
        }
    }


    @Test
    @DisplayName("요청값과 기록이 같아도 답변이나 채점의 실제 모델을 확인하지 못하면 고정 평가만 미판정으로 남긴다")
    void requiresConfirmedModelsForPinnedEvaluation() {
        AgentExecution answer = execution(PINNED.provider(), PINNED.model(), ExecutionStatus.SUCCEEDED, null, 10L, 2L, 7L, null);
        AgentExecution judge = execution(PINNED.provider(), PINNED.model(), ExecutionStatus.SUCCEEDED, null, 5L, 1L, 3L, null);
        when(answer.id()).thenReturn(11L);
        DeployCheckObserver observer = mock(DeployCheckObserver.class);
        when(observer.roots(31L)).thenReturn(List.of(answer));
        when(observer.executions(List.of(77L))).thenReturn(List.of(judge));
        EvalUsageReader reader = new EvalUsageReader(observer, mock(ExecutionEventRepository.class), mock(AgentService.class), mock(AgentRuntimes.class));

        QuestionUsage unknown = reader.read(List.of(), 31L, List.of(77L), true);
        assertThat(unknown.usage().costMicros()).isEqualTo(7L);
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(answer), PINNED, unknown, id -> false))
            .isEqualTo(EvalRunner.RUN_FAILED);
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(answer), null, unknown, id -> false)).isNull();
        when(answer.modelConfirmed()).thenReturn(true);
        QuestionUsage answerOnly = reader.read(List.of(), 31L, List.of(77L), true);
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(answer), PINNED, answerOnly, id -> false)).isNull();
        assertThat(EvalUsageReader.judgeFailure(PINNED, answerOnly, 1)).isEqualTo(EvalRunner.JUDGE_FAILED);

        when(judge.modelConfirmed()).thenReturn(true);
        assertThat(EvalUsageReader.judgeFailure(PINNED, reader.read(List.of(), 31L, List.of(77L), true), 1)).isNull();
    }


    @Test
    @DisplayName("실행 줄의 토큰과 금액을 더하고, 끝난 도구 사건만 세며, 실제로 돈 모델과 실패 코드를 겹치지 않게 모은다")
    void countsExecutionsAndTools() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 0L);
        AgentExecution child = execution("openrouter", "vendor/model:free", ExecutionStatus.FAILED, "HERMES_RUN_FAILED", null, null, 5L, 9L);
        List<ExecutionEvent> events = List.of(event(ExecutionEventType.TOOL_COMPLETED), event(ExecutionEventType.TOOL_STARTED),
            event(ExecutionEventType.TOOL_COMPLETED));

        ItemUsage usage = EvalUsageReader.count(List.of(root, child), events, Set.of());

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

        ItemUsage usage = EvalUsageReader.count(List.of(root, child), List.of(), Set.of());

        assertThat(usage.costMicros()).isNull();
        assertThat(usage.currency()).isNull();
        assertThat(usage.inputTokens()).isEqualTo(150);
        assertThat(usage.executions()).isEqualTo(2);
    }


    @Test
    @DisplayName("판단 실행은 모델 비교에서 빠져 문항이 통과하고, 토큰과 금액과 도구 호출 수에는 더한다")
    void judgeRunIsCountedButNotServedModel() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 7L);
        when(root.id()).thenReturn(10L);
        AgentExecution loginJudge = execution("judge-provider", "judge-model", ExecutionStatus.SUCCEEDED, null, 20L, 2L, null, 3L);
        when(loginJudge.id()).thenReturn(11L);
        DeployCheckObserver observer = mock(DeployCheckObserver.class);
        ExecutionEventRepository events = mock(ExecutionEventRepository.class);
        List<ExecutionEvent> found = List.of(event(ExecutionEventType.TOOL_COMPLETED), event(ExecutionEventType.TOOL_COMPLETED));
        when(observer.roots(31L)).thenReturn(List.of(root));
        when(observer.descendants(List.of(10L))).thenReturn(List.of(loginJudge));
        when(observer.judgeIds(List.of(10L, 11L))).thenReturn(Set.of(11L));
        when(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(10L, 11L))).thenReturn(found);

        ItemUsage usage = new EvalUsageReader(observer, events, mock(AgentService.class), mock(AgentRuntimes.class)).read(List.of(), 31L, List.of(), true).usage();

        assertThat(usage.executions()).isEqualTo(2);
        assertThat(usage.toolCalls()).isEqualTo(2);
        assertThat(usage.inputTokens()).isEqualTo(120);
        assertThat(usage.outputTokens()).isEqualTo(12);
        assertThat(usage.costMicros()).isEqualTo(10L);
        assertThat(usage.served()).containsExactly(new ServedModel("openrouter", "vendor/model:free", null));
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(root), PINNED, new QuestionUsage(usage, List.of(), true, true), id -> false)).isNull();
    }


    @Test
    @DisplayName("모델마다의 합을 모두 더하면 채점 모델을 뺀 문항 합계와 같고, 채점 모델은 따로 한 줄로 남는다")
    void modelLinesAddUpToTheQuestionTotal() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 7L);
        when(root.id()).thenReturn(10L);
        AgentExecution child = execution("judge-provider", "judge-model", ExecutionStatus.SUCCEEDED, null, 20L, 2L, 3L, 9L);
        when(child.id()).thenReturn(11L);
        AgentExecution again = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 40L, 4L, null, 1L);
        when(again.id()).thenReturn(12L);
        AgentExecution unresolved = execution(null, null, ExecutionStatus.FAILED, "MODEL_NOT_CONFIGURED", null, null, null, null);
        when(unresolved.id()).thenReturn(13L);
        AgentExecution meaning = execution("judge-provider", "judge-model", ExecutionStatus.SUCCEEDED, null, 30L, 3L, null, 5L);
        DeployCheckObserver observer = mock(DeployCheckObserver.class);
        when(observer.roots(31L)).thenReturn(List.of(root, again));
        when(observer.descendants(List.of(10L, 12L))).thenReturn(List.of(child, unresolved));
        when(observer.executions(List.of(77L))).thenReturn(List.of(meaning));

        QuestionUsage read = new EvalUsageReader(observer, mock(ExecutionEventRepository.class), mock(AgentService.class), mock(AgentRuntimes.class)).read(List.of(), 31L, List.of(77L), true);

        assertThat(read.byModel()).containsExactly(
            new ModelUsage("openrouter", "vendor/model:free", 2, 140, 14, 8L, false),
            new ModelUsage("judge-provider", "judge-model", 1, 20, 2, 3L, false),
            new ModelUsage(null, null, 1, 0, 0, null, false),
            new ModelUsage("judge-provider", "judge-model", 1, 30, 3, 5L, true));
        List<ModelUsage> answered = read.byModel().stream().filter(line -> !line.judge()).toList();
        ItemUsage total = read.usage();
        assertThat(answered.stream().mapToInt(ModelUsage::executions).sum()).isEqualTo(total.executions());
        assertThat(answered.stream().mapToLong(ModelUsage::inputTokens).sum()).isEqualTo(total.inputTokens());
        assertThat(answered.stream().mapToLong(ModelUsage::outputTokens).sum()).isEqualTo(total.outputTokens());
        assertThat(answered.stream().map(ModelUsage::costMicros).filter(Objects::nonNull).mapToLong(Long::longValue).sum()).isEqualTo(total.costMicros());
    }


    @Test
    @DisplayName("금액이 확정되지 않은 실행이 있는 모델만 금액을 비우고, 채점 실행의 금액도 확정되기를 기다린다")
    void leavesOnlyTheUnsettledModelWithoutCost() {
        AgentExecution settled = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 7L);
        AgentExecution awaiting = execution("judge-provider", "judge-model", ExecutionStatus.SUCCEEDED, null, 30L, 3L, null, 5L);
        when(awaiting.costBasis()).thenReturn(CostBasis.AWAITING_CALLS);
        DeployCheckObserver observer = mock(DeployCheckObserver.class);
        when(observer.roots(31L)).thenReturn(List.of(settled));
        when(observer.executions(List.of(77L))).thenReturn(List.of(awaiting));
        EvalUsageReader reader = new EvalUsageReader(observer, mock(ExecutionEventRepository.class), mock(AgentService.class), mock(AgentRuntimes.class));

        assertThat(reader.costSettled(List.of(), 31L, List.of())).isTrue();
        assertThat(reader.costSettled(List.of(), 31L, List.of(77L))).isFalse();
        assertThat(reader.read(List.of(), 31L, List.of(77L), true).byModel()).extracting(ModelUsage::costMicros).containsExactly(7L, null);
    }


    @Test
    @DisplayName("판단 실행이 섞여 있어도 다른 모델로 돈 하위 작업은 에이전트 번호가 비었더라도 고정 모델 불일치로 남긴다")
    void delegatedRunOnOtherModelStillMismatches() {
        AgentExecution root = execution("openrouter", "vendor/model:free", ExecutionStatus.SUCCEEDED, null, 100L, 10L, null, 0L);
        when(root.id()).thenReturn(10L);
        AgentExecution judge = execution("judge-provider", "judge-model", ExecutionStatus.SUCCEEDED, null, 20L, 2L, null, 0L);
        when(judge.id()).thenReturn(11L);
        AgentExecution delegated = execution("judge-provider", "judge-model", ExecutionStatus.SUCCEEDED, null, 5L, 1L, null, 0L);
        when(delegated.id()).thenReturn(12L);
        when(delegated.agentId()).thenReturn(null);

        ItemUsage usage = EvalUsageReader.count(List.of(root, judge, delegated), List.of(), Set.of(11L));

        assertThat(usage.served()).containsExactly(
            new ServedModel("openrouter", "vendor/model:free", null), new ServedModel("judge-provider", "judge-model", null));
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, List.of(root), PINNED, new QuestionUsage(usage, List.of(), true, true), id -> false))
            .isEqualTo(EvalUsageReader.MODEL_MISMATCH);
    }


    @Test
    @DisplayName("고정한 provider 나 모델과 다른 실행이 하나라도 있으면 불일치이고, 고정하지 않았으면 불일치가 아니다")
    void mismatchNeedsPinnedModel() {
        ItemUsage same = new ItemUsage(1, 0, 0, 0, null, null, List.of(new ServedModel("openrouter", "vendor/model:free", "low")), List.of());
        ItemUsage other = new ItemUsage(2, 0, 0, 0, null, null,
            List.of(new ServedModel("openrouter", "vendor/model:free", null), new ServedModel("openai-codex", "frontier", null)), List.of());

        assertThat(EvalUsageReader.mismatched(PINNED, same)).isFalse();
        assertThat(EvalUsageReader.mismatched(PINNED, other)).isTrue();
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
