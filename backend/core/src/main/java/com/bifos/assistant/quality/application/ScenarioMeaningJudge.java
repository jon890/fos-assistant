package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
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
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.ModelAskRuns;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.dto.ModelAsk;
import com.bifos.assistant.usage.execution.application.dto.UnfinishedRun;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 시나리오 단계나 평가 묶음 문항의 답이 기대한 뜻인지 도구 없는 모델 호출 한 번으로 판정한다(docs/features/admin/scenario-checks/flow.md 의 "실행 한 번의 흐름"). */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioMeaningJudge {

    /** 뜻 판정 입력의 첫 줄이다. 가짜 Hermes 가 이 표지를 보고 답을 고른다. */
    static final String PROMPT_MARK = "[시나리오 의미 판정]";
    /** 관측에 남기는 까닭의 길이 상한이다. 평가 사용자의 합성 답이라도 결과 JSON 이 답 본문만큼 커지지 않게 한다. */
    static final int REASON_LIMIT = 200;
    private static final String INVALID_OUTPUT = "SCENARIO_JUDGE_INVALID";
    private static final JsonMapper JSON = JsonMapper.builder().build();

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
        try {
            return Optional.of(judge(qualityRunId, evaluation, agent, expectedMeaning, answer));
        } catch (JudgeFailed ex) {
            log.warn("답의 뜻을 판정하지 못했다 runId={}", qualityRunId, ex);
            return Optional.empty();
        }
    }


    private ScenarioJudgement judge(Long qualityRunId, CurrentUser evaluation, Agent agent, String expectedMeaning, String answer) {
        AgentExecution execution = null;
        String session = null;
        try {
            String opened = runs.newModelSession(qualityRunId);
            session = opened;
            // 개인 구독 범주로 돌 수 있어 에이전트 잠금 안에서 모델을 정하고 실행 줄을 만든다. 그 사이 토큰 사본을 지우지 못한다
            StartedModelExecution<AgentExecution> started;
            try {
                started = modelExecutionStart.start(evaluation, agent,
                    current -> modelTiers.ownerDetachedChoice(evaluation, current),
                    (current, resolved) -> executions.startDetached(evaluation, current, resolved.choice(), resolved.tier(), opened,
                        ExecutionAdmission.BACKGROUND, QuotaScope.EVALUATION));
            } catch (ModelResolutionFailure failure) {
                // 모델을 정하지 못해도 그 오류 코드로 실패한 줄을 남긴다
                execution = executions.startDetached(evaluation, agent, ModelChoice.defaults(), null, opened, ExecutionAdmission.BACKGROUND,
                    QuotaScope.EVALUATION);
                throw failure.failure();
            }
            execution = started.execution();
            ModelChoice choice = started.model().choice();
            // 실행 줄을 먼저 만들고 그룹이 숨긴 모델인지 본다. 거절해도 그 오류 코드로 실패한 줄이 남는다. 개인 구독 범주는 숨김 대상이 아니다
            if (started.model().category() == null) {
                modelTiers.requireRunnable(evaluation, agent, choice);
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


    /** 까닭을 판정보다 먼저 쓰게 한다. 판정을 먼저 적으면 모델이 정한 판정과 뒤에 쓴 까닭이 어긋난다. */
    private static String prompt(String expectedMeaning, String answer) {
        return PROMPT_MARK + "\n도구를 쓰지 말고 아래 답이 기대한 뜻과 같은지만 판정한다. 표현이 달라도 뜻이 같으면 일치다."
            + "\n까닭(reason)을 먼저 쓰고 판정(match)을 마지막에 쓴다. 까닭에는 기대한 뜻에 든 조건마다 답이 맞는지 틀리는지를 짧게 짚고, 모두 합쳐 " + REASON_LIMIT + "자 안으로 쓴다."
            + "\n판정은 그 까닭의 결론과 같아야 한다. 모든 조건이 맞으면 true, 하나라도 틀리면 false 다."
            + "\n{\"reason\": \"조건마다 짚은 근거\", \"match\": true 또는 false} 한 줄 JSON 만 답한다.\n\n기대한 뜻: " + expectedMeaning
            + "\n\n답:\n" + answer;
    }


    /** 답에서 첫 JSON 객체를 읽는다. 형식이 틀리면 null 이다. 까닭과 판정이 어긋나 보여도 판정을 그대로 쓴다. 까닭은 객체를 다 읽은 뒤에 잘라 판정이 잘리지 않는다. */
    private static ScenarioJudgement parse(String output) {
        if (output == null) {
            return null;
        }
        int start = output.indexOf('{');
        int end = output.lastIndexOf('}');
        if (start < 0 || end < start) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(output.substring(start, end + 1));
            if (!node.path("match").isBoolean()) {
                return null;
            }
            return new ScenarioJudgement(node.path("match").asBoolean(), reason(node.path("reason")));
        } catch (JacksonException ex) {
            return null;
        }
    }


    /** 글이면 공백을 한 칸으로 접고 {@link #REASON_LIMIT} 자까지 자른다. 글이 아니면 빈 글이라 관측 줄을 만들지 않는다. */
    private static String reason(JsonNode node) {
        if (!node.isTextual()) {
            return "";
        }
        String text = node.asText().replaceAll("\\s+", " ").strip();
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
