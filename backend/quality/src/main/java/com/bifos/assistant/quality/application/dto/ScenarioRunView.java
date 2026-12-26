package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 시나리오 실행 한 번이다. 관리자 API 와 코디네이터가 읽는다. 대화 번호와 정리 상태는 넣지 않는다.
 *
 * @param status {@code RUNNING}, {@code PASSED}(모든 단계 통과), {@code FAILED}
 * @param interrupted 재기동이나 실행 마감으로 끊긴 단계가 있다. 제품이 기대와 다르게 동작한 실패와 나눠 본다
 * @param steps 정의 순서의 단계 결과
 */
public record ScenarioRunView(
    UUID publicId,
    String scenarioId,
    int version,
    String title,
    String trigger,
    String status,
    Instant startedAt,
    Instant finishedAt,
    Long elapsedMs,
    int modelCallCount,
    Boolean modelCallsComplete,
    boolean interrupted,
    List<StepView> steps) {

    public ScenarioRunView {
        steps = List.copyOf(steps);
    }


    public static ScenarioRunView of(QualityRun run) {
        ScenarioResult result = run.scenarioResult();
        return new ScenarioRunView(run.publicId(), result.scenarioId(), result.version(), result.title(), run.trigger().name(), run.status().name(),
            run.startedAt(), run.finishedAt(), run.elapsedMs(), run.modelCallCount(), run.modelCallsComplete(),
            result.steps().stream().anyMatch(step -> step.status() == ScenarioStepStatus.INTERRUPTED),
            result.steps().stream().map(StepView::of).toList());
    }


    /**
     * 단계 하나다.
     *
     * @param status {@code NOT_RUN}, {@code RUNNING}, {@code PASSED}, {@code FAILED}(제품이 기대와 다름), {@code TIMED_OUT}, {@code ERROR}(실행 오류),
     * {@code INTERRUPTED}
     * @param conversationPublicId 관리자가 여는 평가 대화. 지웠으면 null
     */
    public record StepView(
        String id,
        String action,
        String status,
        String reason,
        List<String> expected,
        List<String> observed,
        Instant startedAt,
        Instant finishedAt,
        UUID conversationPublicId) {

        static StepView of(StepResult step) {
            return new StepView(step.id(), step.action(), step.status().name(), step.reason(), step.expected(), step.observed(), step.startedAt(),
                step.finishedAt(), step.conversationPublicId());
        }
    }
}
