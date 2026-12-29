package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 평가 문항 하나가 쓴 실행을 센다(docs/features/admin/agent-quality/design.md 의 「모델을 고정한 평가」). 모델별 비교표의 도구 호출 수, 토큰, 금액과
 * 실제로 돈 모델이 여기서 온다. 고정 평가에서 열린 위임은 실행 번호로 실제 모델을 조회한다.
 */
@Component
@RequiredArgsConstructor
class EvalUsageReader {

    /** 고정한 모델이 아닌 모델로 돈 실행이 있는 문항의 까닭이다. 판정까지 가지 못한 문항(묶음의 오류)으로 센다. */
    static final String MODEL_MISMATCH = "MODEL_MISMATCH";

    private final DeployCheckObserver observer;
    private final ExecutionEventRepository events;
    private final AgentService agents;
    private final AgentRuntimes runtimes;


    /**
     * 문항의 앞 대화와 판정한 대화의 루트와 자손 실행을 센다. 채점 실행은 대화에 붙지 않아 번호로 읽고, 합계에는 넣지 않고 모델마다의 줄에만 따로 둔다.
     *
     * @param judgeRunIds 답의 뜻을 채점한 실행의 번호. 묻지 않은 문항이면 비어 있다
     */
    QuestionUsage read(List<Long> setupConversationIds, Long judgedConversationId, List<Long> judgeRunIds, boolean pinned) {
        List<AgentExecution> executions = executions(setupConversationIds, judgedConversationId);
        List<Long> ids = executions.stream().map(AgentExecution::id).toList();
        List<ExecutionEvent> found = ids.isEmpty() ? List.of() : events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(ids);
        Set<Long> internal = observer.judgeIds(ids);
        Map<Long, SessionRuntime> open = new LinkedHashMap<>();
        if (pinned) {
            for (AgentExecution run : executions) {
                if (run.status() == ExecutionStatus.RUNNING && run.parentExecutionId() != null && !internal.contains(run.id())) {
                    open.put(run.id(), runningModel(run));
                }
            }
        }
        List<ModelUsage> byModel = new ArrayList<>(byModel(executions, false, open));
        List<AgentExecution> judges = observer.executions(judgeRunIds);
        byModel.addAll(byModel(judges, true, Map.of()));
        boolean answersConfirmed = executions.stream().filter(run -> !internal.contains(run.id()))
            .allMatch(run -> modelOf(run, open).confirmed());
        return new QuestionUsage(count(executions, found, internal, open), byModel, answersConfirmed, judges.stream().allMatch(AgentExecution::modelConfirmed));
    }


    /** 로그인 등을 기다리는 위임은 끝나기 전에 판정한다. 실행 번호로 한 번만 확인하고 저장된 실행과 비용은 건드리지 않는다. */
    private SessionRuntime runningModel(AgentExecution run) {
        SessionRuntime unknown = new SessionRuntime(null, null);
        if (run.hermesRunId() == null || run.hermesRunId().isBlank()) {
            return unknown;
        }
        try {
            return agents.findById(run.agentId()).map(agent -> {
                RuntimeTarget target = agent.runtimeTargetOf(run.runtime(), run.profileName());
                return runtimes.of(target).readRunRuntime(target, run.hermesRunId());
            }).filter(SessionRuntime::confirmed).orElse(unknown);
        } catch (RuntimeException ex) {
            return unknown;
        }
    }


    private static SessionRuntime modelOf(AgentExecution execution, Map<Long, SessionRuntime> open) {
        return open.getOrDefault(execution.id(), new SessionRuntime(execution.model(), execution.provider(), execution.modelConfirmed()));
    }


    /** {@link #read} 가 셀 실행의 금액이 모두 확정됐는가. 왕복을 기다리는 동안의 금액은 최종 금액보다 작다. */
    boolean costSettled(List<Long> setupConversationIds, Long judgedConversationId, List<Long> judgeRunIds) {
        return executions(setupConversationIds, judgedConversationId).stream().noneMatch(EvalUsageReader::awaitingCost)
            && observer.executions(judgeRunIds).stream().noneMatch(EvalUsageReader::awaitingCost);
    }


    private static boolean awaitingCost(AgentExecution execution) {
        return execution.costBasis() == CostBasis.AWAITING_CALLS;
    }


    private List<AgentExecution> executions(List<Long> setupConversationIds, Long judgedConversationId) {
        List<Long> conversationIds = new ArrayList<>(setupConversationIds);
        conversationIds.add(judgedConversationId);
        List<AgentExecution> executions = new ArrayList<>();
        for (Long conversationId : conversationIds) {
            List<AgentExecution> roots = observer.roots(conversationId);
            executions.addAll(roots);
            executions.addAll(observer.descendants(roots.stream().map(AgentExecution::id).toList()));
        }
        return executions;
    }


    /** 실행 줄과 사건으로 합을 낸다. 금액은 실제 청구액이 있는 줄은 그 값, 없으면 환산액이다. 확정되지 않은 줄이 있으면 합을 모르므로 비운다. {@code judgeIds} 의 판단 실행은 합에는 넣고 실제로 돈 모델에서만 뺀다. */
    static ItemUsage count(List<AgentExecution> executions, List<ExecutionEvent> found, Set<Long> judgeIds) {
        return count(executions, found, judgeIds, Map.of());
    }


    private static ItemUsage count(List<AgentExecution> executions, List<ExecutionEvent> found, Set<Long> judgeIds, Map<Long, SessionRuntime> open) {
        int toolCalls = (int)found.stream().filter(event -> event.eventType() == ExecutionEventType.TOOL_COMPLETED).count();
        long input = 0;
        long output = 0;
        Long cost = null;
        String currency = null;
        Set<ServedModel> served = new LinkedHashSet<>();
        Set<String> errors = new LinkedHashSet<>();
        for (AgentExecution execution : executions) {
            input += execution.inputTokens() == null ? 0 : execution.inputTokens();
            output += execution.outputTokens() == null ? 0 : execution.outputTokens();
            Long micros = costOf(execution);
            cost = plus(cost, micros);
            currency = micros != null && currency == null ? execution.costCurrency() : currency;
            // Control Plane 이 부른 화면 판단(로그인, 결제, 주문)과 답 중 글 판단은 고정 모델과 상관없이 판단 단계로 돌아 실제로 돈 모델에 넣지 않는다
            SessionRuntime model = modelOf(execution, open);
            if (!judgeIds.contains(execution.id()) && (model.provider() != null || model.model() != null)) {
                served.add(new ServedModel(model.provider(), model.model(), execution.reasoningEffort()));
            }
            if (execution.status() == ExecutionStatus.FAILED && execution.errorCode() != null) {
                errors.add(execution.errorCode());
            }
        }
        if (executions.stream().anyMatch(EvalUsageReader::awaitingCost)) {
            cost = null;
            currency = null;
        }
        return new ItemUsage(executions.size(), toolCalls, input, output, cost, currency, List.copyOf(served), List.copyOf(errors));
    }


    /** 실행을 provider 와 모델마다 나눠 더한다. 처음 나온 순서다. 모델이 적히지 않은 실행도 한 줄로 두어 줄을 모두 더하면 전체 합과 같다. */
    private static List<ModelUsage> byModel(List<AgentExecution> executions, boolean judge, Map<Long, SessionRuntime> open) {
        Map<ServedModel, List<AgentExecution>> byModel = executions.stream().collect(Collectors.groupingBy(
            execution -> {
                SessionRuntime model = modelOf(execution, open);
                return new ServedModel(model.provider(), model.model(), null);
            }, LinkedHashMap::new, Collectors.toList()));
        List<ModelUsage> lines = new ArrayList<>();
        byModel.forEach((model, runs) -> {
            long input = 0;
            long output = 0;
            Long cost = null;
            for (AgentExecution run : runs) {
                input += run.inputTokens() == null ? 0 : run.inputTokens();
                output += run.outputTokens() == null ? 0 : run.outputTokens();
                cost = plus(cost, costOf(run));
            }
            boolean unsettled = runs.stream().anyMatch(EvalUsageReader::awaitingCost);
            lines.add(new ModelUsage(model.provider(), model.model(), runs.size(), input, output, unsettled ? null : cost, judge));
        });
        return lines;
    }


    private static Long costOf(AgentExecution execution) {
        return execution.actualCostMicros() != null ? execution.actualCostMicros() : execution.estimatedCostMicros();
    }


    private static Long plus(Long sum, Long micros) {
        if (micros == null) {
            return sum;
        }
        return sum == null ? micros : Long.valueOf(sum + micros);
    }


    /**
     * 판정까지 가지 못한 문항으로 바꿀 까닭이다. 바꾸지 않으면 null 이다.
     *
     * <p>통과했거나 규칙에 미달한 문항이라도 판정한 대화의 마지막 루트 실행이 실패했거나 성공하고도 답이 비었으면 {@link EvalRunner#RUN_FAILED} 다. 실행이 실패해도
     * 보내기는 끝난 것으로 돌아와 규칙 판정까지 간다. 그대로 두면 무료 한도나 제공업체 장애가 품질 미달로 섞이고, 부르지 말아야 할 도구만 보는 문항은 답이 없어도
     * 통과한다. 멈춘 실행은 답이 없어도 정상이라 그대로 둔다. 고정한 모델과 다른 모델로 돈 실행이 있으면 {@link #MODEL_MISMATCH} 다.
     *
     * @param status 지금까지 정한 판정
     * @param reason 지금까지 정한 까닭
     * @param roots 판정한 대화의 루트 실행. 오래된 것부터다
     * @param answerMissing 그 실행 번호가 남긴 답 글이 없는가
     */
    static String unjudgedReason(EvalItemStatus status, String reason, List<AgentExecution> roots, PinnedModel pinned, QuestionUsage question,
        Predicate<Long> answerMissing) {
        ItemUsage usage = question.usage();
        if (mismatched(pinned, usage)) {
            return MODEL_MISMATCH;
        }
        boolean judged = status == EvalItemStatus.PASSED || EvalRunner.RULES.equals(reason) || EvalJudge.NO_ANSWER.equals(reason);
        if (judged && pinned != null && (!question.answersConfirmed() || usage == null || usage.served().isEmpty())) {
            return EvalRunner.RUN_FAILED;
        }
        if (!judged || roots.isEmpty()) {
            return null;
        }
        AgentExecution last = roots.getLast();
        boolean unanswered = last.status() == ExecutionStatus.SUCCEEDED && !EvalJudge.NO_ANSWER.equals(reason)
            && answerMissing.test(last.id());
        return last.status() == ExecutionStatus.FAILED || unanswered ? EvalRunner.RUN_FAILED : null;
    }


    /** 대화 밖에서 채점한 실행만 고정값과 대조한다. 규칙만으로 끝난 문항은 채점 실행이 없어도 된다. */
    static String judgeFailure(PinnedModel pinned, QuestionUsage question, int expectedRuns) {
        if (!question.judgesConfirmed() && expectedRuns > 0) {
            return EvalRunner.JUDGE_FAILED;
        }
        int recorded = 0;
        for (ModelUsage line : question.byModel()) {
            if (line.judge()) {
                if (!pinned.provider().equals(line.provider()) || !pinned.model().equals(line.model())) {
                    return MODEL_MISMATCH;
                }
                recorded += line.executions();
            }
        }
        return recorded == expectedRuns ? null : EvalRunner.JUDGE_FAILED;
    }


    /** 고정한 모델과 다른 provider 나 모델로 돈 실행이 있는가. 고정하지 않았거나 센 값이 없으면 거짓이다. */
    static boolean mismatched(PinnedModel pinned, ItemUsage usage) {
        return pinned != null && usage != null && mismatched(pinned, usage.served());
    }


    static boolean mismatched(PinnedModel pinned, List<ServedModel> served) {
        return pinned.differsFrom(served);
    }
}
