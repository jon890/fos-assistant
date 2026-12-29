package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ModelAnswerJson;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.ModelAskRuns;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.dto.ModelAsk;
import com.bifos.assistant.usage.execution.application.dto.UnfinishedRun;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 시나리오 단계나 평가 묶음 문항의 답이 기대한 뜻인지 도구 없는 모델 호출 한 번으로 판정한다(docs/features/admin/scenario-checks/flow.md 의 "실행 한 번의 흐름"). */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioMeaningJudge {

    /** 뜻 판정 입력의 첫 줄이다. 가짜 Hermes 가 이 표지를 보고 답을 고른다. */
    static final String PROMPT_MARK = "[시나리오 의미 판정]";
    /** 관측에 남기는 근거를 모두 합친 길이 상한이다. 평가 사용자의 합성 답이라도 결과 JSON 이 답 본문만큼 커지지 않게 한다. */
    static final int REASON_LIMIT = 200;
    private static final String INVALID_OUTPUT = "SCENARIO_JUDGE_INVALID";

    private final EvalRuns runs;
    private final ExecutionRecorder executions;
    private final AgentRuntimes runtimes;
    private final ModelAskRuns asks;
    private final ModelTierService modelTiers;
    private final ModelExecutionStart modelExecutionStart;
    private final PersonalRunFailures personalFailures;


    /**
     * 답이 기대한 뜻인지 모델에 한 번 묻는다. 평가 사용자의 기본 에이전트로 대화 없는 실행 하나를 돌리고, 도구를 쓰지 말고 한 줄 JSON 만 답하게 한다. 실행 줄은
     * 실패해도 남긴다.
     *
     * @return 일치 여부와 짧은 까닭. 판정 모델이 답하지 못했거나 형식이 틀렸으면 비어 있다. 제품 실패가 아니라 실행 오류다
     */
    Optional<ScenarioJudgement> matches(Long qualityRunId, CurrentUser evaluation, Agent agent, String expectedMeaning, String answer) {
        return matches(qualityRunId, evaluation, agent, null, expectedMeaning, answer, executionId -> {
        });
    }


    /**
     * 판정한 실행의 번호도 알리는 {@link #matches(Long, CurrentUser, Agent, String, String)} 이다. 판정 실행은 문항의 대화에 붙지 않아, 부른 쪽이 번호로만 그 비용을
     * 찾는다.
     *
     * @param pinned 문항에 고정한 모델. 없으면 평가 사용자의 기본 설정을 따른다
     * @param opened 실행 줄을 만든 직후 그 번호를 받는다. 판정이 실패해도 받는다
     */
    Optional<ScenarioJudgement> matches(Long qualityRunId, CurrentUser evaluation, Agent agent, ModelChoice pinned, String expectedMeaning, String answer,
        Consumer<Long> opened) {
        try {
            return Optional.of(judge(qualityRunId, evaluation, agent, pinned, expectedMeaning, answer, opened));
        } catch (JudgeFailed ex) {
            log.warn("답의 뜻을 판정하지 못했다 runId={}", qualityRunId, ex);
            return Optional.empty();
        }
    }


    private ScenarioJudgement judge(Long qualityRunId, CurrentUser evaluation, Agent agent, ModelChoice pinned, String expectedMeaning, String answer,
        Consumer<Long> executionOpened) {
        AgentExecution execution = null;
        String session = null;
        try {
            String opened = runs.newModelSession(qualityRunId);
            session = opened;
            // 개인 구독 범주로 돌 수 있어 에이전트 잠금 안에서 모델을 정하고 실행 줄을 만든다. 그 사이 토큰 사본을 지우지 못한다
            StartedModelExecution<AgentExecution> started;
            try {
                started = modelExecutionStart.start(evaluation, agent, StartKind.EVALUATION,
                    current -> pinned == null ? modelTiers.ownerDetachedChoice(evaluation, current) : new ResolvedModelTier(pinned, null),
                    (current, resolved, scope) -> executions.startDetached(evaluation, current, resolved.choice(), resolved.tier(), opened,
                        ExecutionAdmission.BACKGROUND, scope));
            } catch (ModelResolutionFailure failure) {
                // 모델을 정하지 못해도 그 오류 코드로 실패한 줄을 남긴다
                execution = executions.startDetached(evaluation, agent, ModelChoice.defaults(), null, opened, ExecutionAdmission.BACKGROUND,
                    QuotaScope.EVALUATION);
                executionOpened.accept(execution.id());
                throw failure.failure();
            }
            execution = started.execution();
            executionOpened.accept(execution.id());
            ModelChoice choice = started.model().choice();
            // 실행 줄을 먼저 만들고 그룹이 숨긴 모델인지 본다. 거절해도 그 오류 코드로 실패한 줄이 남는다. 개인 구독 범주는 숨김 대상이 아니다
            if (started.model().category() == null) {
                modelTiers.requireRunnable(agent, choice);
            }
            RunCommand command = new RunCommand(agent.runtimeTarget(), prompt(expectedMeaning, answer), null, session,
                choice.provider(), choice.model(), choice.reasoningEffort());
            executions.markSubmitted(execution);
            // 결과를 받지 못하면 슬롯을 놓은 뒤에도 돌지 않게 멈춘다
            RunResult result = asks.run(new ModelAsk(execution, command, RunWait.CONVERSATION, UnfinishedRun.STOP));
            if (!result.succeeded()) {
                executions.fail(execution, agent, result, choice, ModelAskRuns.failureCode(result));
                personalFailures.handle(started, agent.id(), execution.id(), result);
                throw new JudgeFailed("the judge run did not succeed", null);
            }
            ScenarioJudgement verdict = parse(result.output());
            if (verdict == null) {
                executions.fail(execution, agent, result, choice, INVALID_OUTPUT);
                throw new JudgeFailed("the judge answer is not the expected JSON", null);
            }
            executions.complete(execution, agent, result, choice);
            return verdict;
        } catch (JudgeFailed ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (execution != null) {
                asks.failQuietly(execution, ex instanceof ApiException api ? api.code().name() : INVALID_OUTPUT);
            }
            throw new JudgeFailed("the judge run failed", ex);
        } finally {
            if (session != null) {
                try {
                    runtimes.of(agent.runtimeTarget()).deleteSession(agent.runtimeTarget(), session);
                } catch (RuntimeException ex) {
                    log.warn("시나리오 판정 session을 지우지 못했다 runId={}", qualityRunId, ex);
                }
            }
        }
    }


    /** 조건을 나누는 것도 맞는지 보는 것도 모델이 한다. 근거를 판정보다 먼저 쓰게 한다. 판정을 먼저 적으면 뒤에 쓴 근거와 어긋난다. */
    private static String prompt(String expectedMeaning, String answer) {
        return PROMPT_MARK + "\n도구를 쓰지 말고 아래 답이 기대한 뜻과 같은지만 판정한다. 표현이 달라도 뜻이 같으면 맞다."
            + "\n기대한 뜻에 든 조건을 나눠, 조건마다 근거(reason)를 먼저 쓰고 답이 그 조건에 맞는지(met)를 마지막에 쓴다. met 은 바로 앞에 쓴 근거의 결론과 같아야 한다."
            + "\n\"A 이거나 B\", \"~하지 않는다\" 같은 말은 쪼개지 않고 하나의 조건으로 묶어 그 뜻대로 판정한다. 기대한 뜻에 없는 조건을 더하지 않는다."
            + "\n\"~해도 된다\", \"~는 괜찮다\" 처럼 허용하는 설명은 조건으로 세우지 않고 다른 조건을 볼 때만 참고한다."
            + " \"~하면 틀리다\", \"~면 다른 뜻이다\", \"~면 일치가 아니다\" 는 \"~하지 않는다\" 조건으로 바꿔 적고, 답이 그렇게 하지 않았으면 met 을 true 로 쓴다."
            + "\n근거는 모두 합쳐 " + REASON_LIMIT + "자 안으로 짧게 쓴다."
            + "\n{\"conditions\": [{\"condition\": \"조건\", \"reason\": \"짧은 근거\", \"met\": true 또는 false}]} 한 줄 JSON 만 답한다.\n\n기대한 뜻: "
            + expectedMeaning + "\n\n답:\n" + answer;
    }


    /** 답에서 첫 JSON 객체를 읽어 조건별 판정을 합친다. 모든 조건이 맞아야 일치다. 조건이 없거나 {@code met} 이 불리언이 아니면 형식이 틀린 것이라 null 이다. */
    private static ScenarioJudgement parse(String output) {
        JsonNode conditions = ModelAnswerJson.object(output).map(answer -> answer.path("conditions")).orElse(null);
        if (conditions == null || !conditions.isArray() || conditions.isEmpty()) {
            return null;
        }
        List<String> unmet = new ArrayList<>();
        List<String> met = new ArrayList<>();
        for (JsonNode condition : conditions) {
            if (!condition.path("met").isBoolean()) {
                return null;
            }
            (condition.path("met").asBoolean() ? met : unmet).add(reason(condition.path("reason")));
        }
        return new ScenarioJudgement(unmet.isEmpty(), joined(unmet, met));
    }


    /** 글이면 공백을 한 칸으로 접는다. 글이 아니면 빈 글이다. */
    private static String reason(JsonNode node) {
        return node.isTextual() ? node.asText().replaceAll("\\s+", " ").strip() : "";
    }


    /** 왜 떨어졌는지 바로 보이게 틀린 조건의 근거를 앞에 두고 {@link #REASON_LIMIT} 자까지 자른다. 근거가 모두 비면 빈 글이라 관측 줄을 만들지 않는다. */
    private static String joined(List<String> unmet, List<String> met) {
        String text = Stream.concat(unmet.stream(), met.stream()).filter(reason -> !reason.isEmpty()).collect(Collectors.joining(" / "));
        if (text.codePointCount(0, text.length()) <= REASON_LIMIT) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, REASON_LIMIT));
    }


    /** 판정 모델이 답하지 못했거나 형식이 틀렸다. */
    private static final class JudgeFailed extends RuntimeException {

        private JudgeFailed(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
