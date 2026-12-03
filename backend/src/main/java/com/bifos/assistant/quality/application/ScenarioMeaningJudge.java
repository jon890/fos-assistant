package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 시나리오 단계의 답이 기대한 뜻인지 모델에 한 번 묻는다(docs/features/admin/scenario-checks/design.md 의 "정의와 단계 판정"). 표현이 달라도 뜻이 같으면 일치다.
 *
 * <p>평가 사용자의 기본 에이전트로 대화 없는 실행 하나를 돌리고, 도구를 쓰지 말고 한 줄 JSON 만 답하게 한다. 실행 줄은 실패해도 남긴다. 판정이 실패하면 제품
 * 실패가 아니라 실행 오류이므로 {@link JudgeFailed} 를 던진다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioMeaningJudge {

    /** 판정 입력의 첫 줄이다. 가짜 Hermes 가 이 표지를 보고 답을 고른다. */
    static final String PROMPT_MARK = "[시나리오 의미 판정]";

    static final int MAX_REASON_CHARS = 120;
    private static final String INVALID_OUTPUT = "SCENARIO_JUDGE_INVALID";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ExecutionRecorder executions;
    private final AgentRuntimes runtimes;
    private final ModelTierService modelTiers;


    /** 판정 결과다. 근거는 짧게 자른 모델의 설명이다. */
    record Verdict(boolean match, String reason) {
    }

    /** 판정 모델이 답하지 못했거나 형식이 틀렸다. */
    static final class JudgeFailed extends RuntimeException {

        JudgeFailed(String message, Throwable cause) {
            super(message, cause);
        }
    }


    Verdict judge(CurrentUser evaluation, Agent agent, String expectedMeaning, String answer) {
        AgentExecution execution = null;
        try {
            ResolvedModelTier resolved = modelTiers.detachedChoice(evaluation, agent);
            execution = executions.startDetached(evaluation, agent, resolved.choice(), resolved.tier());
            RunCommand command = new RunCommand(agent.runtimeTarget(), prompt(expectedMeaning, answer), null, null,
                resolved.choice().provider(), resolved.choice().model(), resolved.choice().reasoningEffort());
            String runId = runtimes.of(command.target()).submit(command);
            executions.attachRunId(execution, runId);
            RunResult result = runtimes.of(command.target()).awaitCompletion(command, runId);
            if (!result.succeeded()) {
                executions.fail(execution, agent, result, resolved.choice(), result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase());
                throw new JudgeFailed("the judge run did not succeed", null);
            }
            Verdict verdict = parse(result.output());
            if (verdict == null) {
                executions.fail(execution, agent, result, resolved.choice(), INVALID_OUTPUT);
                throw new JudgeFailed("the judge answer is not the expected JSON", null);
            }
            executions.complete(execution, agent, result, resolved.choice());
            return verdict;
        } catch (JudgeFailed ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (execution != null) {
                try {
                    executions.fail(execution, INVALID_OUTPUT);
                } catch (RuntimeException failure) {
                    log.warn("시나리오 판정 실행 줄을 실패로 남기지 못했다 executionId={}", execution.id(), failure);
                }
            }
            throw new JudgeFailed("the judge run failed", ex);
        }
    }


    static String prompt(String expectedMeaning, String answer) {
        return PROMPT_MARK + "\n도구를 쓰지 말고 아래 답이 기대한 뜻과 같은지만 판정한다. 표현이 달라도 뜻이 같으면 일치다."
            + "\n{\"match\": true 또는 false, \"reason\": \"한 문장 근거\"} 한 줄 JSON 만 답한다.\n\n기대한 뜻: " + expectedMeaning
            + "\n\n답:\n" + answer;
    }


    /** 답에서 첫 JSON 객체를 읽는다. 형식이 틀리면 null 이다. */
    static Verdict parse(String output) {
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
            String reason = node.path("reason").asString("");
            return new Verdict(node.path("match").asBoolean(), reason.length() > MAX_REASON_CHARS ? reason.substring(0, MAX_REASON_CHARS) : reason);
        } catch (JacksonException ex) {
            return null;
        }
    }
}
