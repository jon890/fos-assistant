package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.ScenarioAction;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 시나리오 한 번({@code kind} {@code SCENARIO})의 {@code eval_run.result_json} 이다. 질문과 답 본문은 담지 않고 단계의 기대와 관측 요약만 둔다.
 *
 * @param steps 정의 순서의 단계 결과. 시작할 때 모두 {@code NOT_RUN} 으로 둔다
 * @param cleaned 실행이 만든 것을 모두 지웠으면 참. 거짓인 끝난 줄은 다음 시작과 하루 정리가 다시 비운다
 * @param isolatedAt 정리 기한이나 실행 마감이 지나 실행 슬롯을 놓은 시각. 관리자 응답에는 넣지 않는다
 */
public record ScenarioResult(
    String scenarioId, int version, String title, String environment, List<StepResult> steps, boolean cleaned, Instant isolatedAt) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ScenarioResult {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }


    public static ScenarioResult started(ScenarioDefinition definition) {
        List<StepResult> steps = definition.steps().stream()
            .map(step -> new StepResult(step.id(), step.action().key(), ScenarioStepStatus.NOT_RUN, null, List.of(), List.of(), null, null, null, null))
            .toList();
        return new ScenarioResult(definition.id(), definition.version(), definition.title(), definition.environment(), steps, false, null);
    }


    /** 같은 id 의 단계를 바꾼다. */
    public ScenarioResult withStep(StepResult step) {
        return withSteps(existing -> existing.id().equals(step.id()) ? step : existing);
    }


    public ScenarioResult withSteps(UnaryOperator<StepResult> change) {
        return new ScenarioResult(scenarioId, version, title, environment, steps.stream().map(change).toList(), cleaned, isolatedAt);
    }


    public ScenarioResult markCleaned() {
        return new ScenarioResult(scenarioId, version, title, environment, steps, true, isolatedAt);
    }


    /** 슬롯을 놓았다고 적는다. 처음 적은 시각을 남긴다. */
    public ScenarioResult markIsolated(Instant at) {
        return new ScenarioResult(scenarioId, version, title, environment, steps, cleaned,
            isolatedAt != null ? isolatedAt : Objects.requireNonNull(at, "at"));
    }


    /** 단계가 쓴 대화 번호다. 같은 대화는 한 번만 낸다. */
    public List<Long> conversationIds() {
        return steps.stream().map(StepResult::conversationId).filter(Objects::nonNull).distinct().toList();
    }


    /** 작업 단계가 쓴 대화 번호다. 예약 작업이면 기본 대화이고 비서 제안이면 지난 부탁을 담은 대화다. 부르는 쪽이 고쳐도 되는 새 집합이다. */
    public Set<Long> taskConversationIds() {
        return steps.stream().filter(step -> ScenarioAction.TASK.matches(step.action())).map(StepResult::conversationId).filter(Objects::nonNull)
            .collect(Collectors.toCollection(HashSet::new));
    }


    public static String write(ScenarioResult result) {
        try {
            return JSON.writeValueAsString(result);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write scenario result", ex);
        }
    }


    public static ScenarioResult read(String json) {
        try {
            return JSON.readValue(json, ScenarioResult.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot read scenario result", ex);
        }
    }


    /**
     * 단계 하나의 결과다.
     *
     * @param action {@code send} 나 {@code press}
     * @param reason 통과하지 못한 까닭의 코드. 통과면 null
     * @param expected 비교한 기대의 짧은 요약(예: {@code card=follow-up})
     * @param observed 관측한 값의 짧은 요약. 답 본문은 넣지 않는다. 뜻 판정은 일치 여부와, 200자까지 자른 까닭({@code meaningReason=})만 넣는다
     * @param conversationId 단계를 돈 대화의 번호. 정리가 쓰고 관리자 응답에는 넣지 않는다
     * @param conversationPublicId 관리자가 여는 대화. 대화를 지웠으면 null
     */
    public record StepResult(
        String id,
        String action,
        ScenarioStepStatus status,
        String reason,
        List<String> expected,
        List<String> observed,
        Instant startedAt,
        Instant finishedAt,
        Long conversationId,
        UUID conversationPublicId) {

        public StepResult {
            expected = expected == null ? List.of() : List.copyOf(expected);
            observed = observed == null ? List.of() : List.copyOf(observed);
        }


        /** 시작한 단계를 그 상태로 닫는다. 시작하지 않은 단계는 그대로다. */
        public StepResult closedIfRunning(ScenarioStepStatus closed, String why, Instant at) {
            return status != ScenarioStepStatus.RUNNING ? this
                : new StepResult(id, action, closed, why, expected, observed, startedAt, at, conversationId, conversationPublicId);
        }


        public StepResult withoutLinks() {
            return new StepResult(id, action, status, reason, expected, observed, startedAt, finishedAt, conversationId, null);
        }
    }
}
