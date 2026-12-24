package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.usage.pricing.application.CostEstimator;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.worklog.application.WorkLogResults;
import java.time.Clock;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 실행 종료 때 실제 모델과 사용량, 당시 가격의 비용을 같은 실행 줄에 저장한다.
 *
 * <p>답은 {@link ExecutionOutputs} 가 암호화해 적는다. 종료 상태와 답을 함께 저장하며 시작과 실행 한도, 문맥 출처 기록은 실행 facade가 맡는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ExecutionCompletionRecorder {
    private final Clock clock;
    private final AgentExecutionRepository executions;
    private final CostEstimator costs;
    private final AgentRuntimes runtimes;
    private final ExecutionOutputs outputs;
    private final WorkLogResults workLogs;
    private final TransactionTemplate transactions;


    /**
     * 끝난 실행을 SUCCEEDED 로 갱신한다.
     *
     * <p>기록할 provider 와 모델은 {@link #served} 가 고른다. v0.21.5 의 실행 {@code runtime} 이 짝을 주면 그것을,
     * 아니면 세션 조회와 대화가 고른 값으로 채운다. 모두 읽지 못해도 실행은 성공으로 남긴다. 모델 이름을 모르는
     * 것이 답을 버릴 이유가 되지 않는다.
     *
     * @param requested 대화가 고른 provider, 모델, effort. null 이면 기본값으로 본다
     */
    public AgentExecution complete(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested) {
        return complete(execution, agent, result, requested, null);
    }


    /**
     * 끝난 실행을 SUCCEEDED 로 갱신하며 답을 같은 저장에서 적는다.
     *
     * <p>다른 에이전트에게 맡긴 실행이 쓴다. 답을 따로 저장하면 그 사이 {@code agent_status} 가 답 없는 SUCCEEDED 를
     * 읽는다. 길이를 자르는 것은 부르는 쪽이 한다.
     *
     * @param outputText 실행 줄의 {@code output_text} 에 적을 답. null 이면 적지 않는다
     */
    public AgentExecution complete(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String outputText) {
        return finished(succeed(execution, agent, result, served(execution, agent, result, requested), outputText));
    }


    /**
     * 끝난 실행을 SUCCEEDED 로 갱신하며 {@code together} 가 적는 것을 같은 트랜잭션에 둔다. 대화 turn 의 답이 쓴다.
     *
     * <p>세션 조회(HTTP)는 트랜잭션을 열기 전에, 새 연결을 쓰는 작업 기록 정리는 커밋한 뒤에 한다. 트랜잭션 안에서 하면 끝나는 turn 마다 DB 연결을
     * 오래 쥐거나 둘씩 쓴다. 이미 열린 트랜잭션 안에서 부르지 않는다.
     */
    public <T> T completeWith(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, Function<AgentExecution, T> together) {
        SessionRuntime served = served(execution, agent, result, requested);
        T written = transactions.execute(status -> together.apply(succeed(execution, agent, result, served, null)));
        finished(execution);
        return written;
    }


    private AgentExecution succeed(AgentExecution execution, Agent agent, RunResult result, SessionRuntime served, String outputText) {
        TokenUsage usage = result.usage() == null ? TokenUsage.empty() : result.usage();
        String provider = served.provider();
        String model = served.model();
        execution.attachRunId(result.runId());
        execution.markSucceeded(
            provider, model, usage, costs.estimate(provider, model, usage, agent.costMode()), clock.instant(), result.sessionId());
        outputs.record(execution, outputText);
        return executions.save(execution);
    }


    /** 최종 결과를 받지 못한 실행을 FAILED 로 갱신한다. 이미 적힌 사용량은 보존한다. */
    public AgentExecution fail(AgentExecution execution, String errorCode) {
        execution.markFailed(errorCode, clock.instant());
        return finished(executions.save(execution));
    }


    /** 최종 실패 결과의 사용량과 실제 모델을 보존하며 FAILED 와 오류 코드를 함께 남긴다. */
    public AgentExecution fail(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String errorCode) {
        return fail(execution, agent, result, requested, errorCode, null);
    }


    /**
     * 최종 실패 결과를 남기고, 멈추기 전까지 받은 답을 같은 저장에서 적는다. 다른 에이전트에게 맡긴 실행이 쓴다. 길이를 자르는 것은 부르는 쪽이 한다.
     *
     * @param outputText 실행 줄의 {@code output_text} 에 적을 답. null 이면 적지 않는다
     */
    public AgentExecution fail(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String errorCode, String outputText) {
        if (result == null) {
            return fail(execution, errorCode);
        }
        TokenUsage usage = result.usage() == null ? TokenUsage.empty() : result.usage();
        SessionRuntime served = served(execution, agent, result, requested);
        String provider = served.provider();
        String model = served.model();
        execution.attachRunId(result.runId());
        execution.markFailed(
            provider,
            model,
            usage,
            costs.estimate(provider, model, usage, agent.costMode()),
            errorCode,
            clock.instant());
        outputs.record(execution, outputText);
        return finished(executions.save(execution));
    }


    /** Hermes 가 돌려준 사용량을 보존하며 실행을 취소로 남긴다. */
    public AgentExecution cancel(AgentExecution execution, Agent agent, RunResult result, ModelChoice requested) {
        return cancel(execution, agent, result, requested, null);
    }


    /**
     * Hermes 가 돌려준 사용량을 보존하며 실행을 취소로 남기고, 멈춘 자리까지의 답을 같은 저장에서 적는다.
     *
     * <p>다른 에이전트에게 맡긴 실행이 쓴다. 답을 따로 저장하면 그 사이 {@code agent_status} 가 답 없는 CANCELLED 를
     * 읽는다. 길이를 자르는 것은 부르는 쪽이 한다.
     *
     * @param outputText 실행 줄의 {@code output_text} 에 적을 답. null 이면 적지 않는다
     */
    public AgentExecution cancel(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String outputText) {
        if (result == null) {
            return cancel(execution);
        }
        return finished(stop(execution, agent, result, served(execution, agent, result, requested), outputText));
    }


    /** 실행을 취소로 남기며 {@code together} 가 적는 것을 같은 트랜잭션에 둔다. 나머지는 {@link #completeWith} 와 같다. 결과를 받지 못했으면 {@code result} 는 null 이다. */
    public <T> T cancelWith(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, Function<AgentExecution, T> together) {
        SessionRuntime served = result == null ? null : served(execution, agent, result, requested);
        T written = transactions.execute(status -> together.apply(
            result == null ? stop(execution) : stop(execution, agent, result, served, null)));
        finished(execution);
        return written;
    }


    private AgentExecution stop(AgentExecution execution, Agent agent, RunResult result, SessionRuntime served, String outputText) {
        TokenUsage usage = result.usage() == null ? TokenUsage.empty() : result.usage();
        String provider = served.provider();
        String model = served.model();
        execution.attachRunId(result.runId());
        execution.markCancelled(
            provider, model, usage, costs.estimate(provider, model, usage, agent.costMode()), clock.instant());
        outputs.record(execution, outputText);
        return executions.save(execution);
    }


    /** 이미 적은 토큰을 보존하며 실행을 취소로 남긴다. */
    public AgentExecution cancel(AgentExecution execution) {
        return finished(stop(execution));
    }


    private AgentExecution stop(AgentExecution execution) {
        execution.markCancelled(clock.instant());
        return executions.save(execution);
    }


    /**
     * 끝난 실행에서 hook 결과가 오지 않은 작업 기록 줄을 결과 모름으로 채운다(ADR-20261203 / work-log). 새 트랜잭션에서 하고, 실패해도 실행
     * 마무리는 그대로 남긴다. 실행 기록은 실패해도 남긴다.
     */
    private AgentExecution finished(AgentExecution execution) {
        try {
            workLogs.settleUnfinished(execution.id());
        } catch (RuntimeException ex) {
            log.warn("끝난 실행의 작업 기록 결과를 채우지 못했다 executionId={} reason={}", execution.id(), ex.getClass().getSimpleName());
        }
        return execution;
    }


    /**
     * 기록할 provider 와 모델의 짝을 고른다.
     *
     * <p>v0.21.5 실행 조회의 {@code runtime} 에 둘 다 있으면 그 짝을 통째로 쓴다. 출처가 다른 두 값을 한 짝으로
     * 적으면 금액도 틀린 짝으로 계산된다. 없으면 세션 조회, {@code runtime}, 대화가 고른 값 순서로 칸마다 채운다.
     *
     * <p>모델을 부르기 전에 끝난 실행은 고른 짝을 그대로 쓴다. 세션에는 앞 실행의 모델이 남아 있어, 칸마다 채우면 고른 제공자와 앞 실행의
     * 모델이 한 줄에 섞인다.
     */
    private SessionRuntime served(AgentExecution execution, Agent agent, RunResult result, ModelChoice requested) {
        SessionRuntime runtime = result.runtime();
        if (runtime != null && !isBlank(runtime.provider()) && !isBlank(runtime.model())) {
            return runtime;
        }
        if (!result.succeeded() && usedNoTokens(result.usage())
            && requested != null && !isBlank(requested.provider()) && !isBlank(requested.model())) {
            return new SessionRuntime(requested.model(), requested.provider());
        }
        SessionRuntime actual = readActualRuntime(execution, agent, result);
        String provider = firstNonBlank(
            actual == null ? null : actual.provider(),
            firstNonBlank(
                runtime == null ? null : runtime.provider(), requested == null ? null : requested.provider()));
        String model = firstNonBlank(
            actual == null ? null : actual.model(),
            firstNonBlank(runtime == null ? null : runtime.model(), requested == null ? null : requested.model()));
        return new SessionRuntime(model, provider);
    }


    /** 모델을 부르지 못하고 끝났는가. Hermes 는 부르지 않은 실행의 토큰을 비우거나 0 으로 준다. */
    private static boolean usedNoTokens(TokenUsage usage) {
        return usage == null || isZero(usage.inputTokens()) && isZero(usage.outputTokens()) && isZero(usage.totalTokens());
    }


    private static boolean isZero(Long tokens) {
        return tokens == null || tokens == 0;
    }


    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }


    /** 실행 기록에 저장된 격리 단위로 읽는다. 에이전트의 값이 바뀐 뒤 복구한 실행도 그 실행이 돈 곳의 세션을 읽는다. */
    private SessionRuntime readActualRuntime(AgentExecution execution, Agent agent, RunResult result) {
        RuntimeTarget target = agent.runtimeTargetOf(execution.runtime(), execution.profileName());
        SessionRuntime actual = runtimes.of(target).readSessionRuntime(target, result.sessionId());
        if (actual == null) {
            log.info("실제로 돈 모델을 읽지 못해 대화가 고른 값을 적는다 profile={} sessionId={}", target.unit(), result.sessionId());
        }
        return actual;
    }


    private static String firstNonBlank(String preferred, String fallback) {
        return preferred == null || preferred.isBlank() ? fallback : preferred;
    }
}
