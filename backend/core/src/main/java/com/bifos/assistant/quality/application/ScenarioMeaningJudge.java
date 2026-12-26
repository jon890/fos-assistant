package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ModelAnswerJson;
import com.bifos.assistant.chat.modelask.application.ModelAskRuns;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.EvaluationAnswer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

    private final EvalRuns runs;
    private final AgentRuntimes runtimes;
    private final ModelAskRuns asks;


    /**
     * 답이 기대한 뜻인지 모델에 한 번 묻는다. 평가 사용자의 기본 에이전트로 대화 없는 실행 하나를 돌리고, 도구를 쓰지 말고 한 줄 JSON 만 답하게 한다. 실행 줄은
     * 실패해도 남긴다.
     *
     * @return 일치 여부와 짧은 까닭. 판정 모델이 답하지 못했거나 형식이 틀렸으면 비어 있다. 제품 실패가 아니라 실행 오류다
     */
    Optional<ScenarioJudgement> matches(Long qualityRunId, CurrentUser evaluation, Agent agent, String expectedMeaning, String answer) {
        String session;
        try {
            session = runs.newModelSession(qualityRunId);
        } catch (RuntimeException ex) {
            log.warn("답의 뜻을 판정하지 못했다 runId={}", qualityRunId, ex);
            return Optional.empty();
        }
        try {
            ModelAnswer<ScenarioJudgement> judged = asks.ask(new ModelAsk<>(evaluation, new EvaluationAnswer(agent, session), null,
                prompt(expectedMeaning, answer), ScenarioMeaningJudge::parse));
            if (!judged.succeeded()) {
                log.warn("답의 뜻을 판정하지 못했다 runId={} code={}", qualityRunId, judged.failureCode(), judged.cause());
            }
            return Optional.ofNullable(judged.value());
        } finally {
            try {
                runtimes.of(agent.runtimeTarget()).deleteSession(agent.runtimeTarget(), session);
            } catch (RuntimeException ex) {
                log.warn("시나리오 판정 session을 지우지 못했다 runId={}", qualityRunId, ex);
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
}
