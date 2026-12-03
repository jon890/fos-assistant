package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.OpenedScenario;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시나리오 한 줄({@code kind} {@code SCENARIO})의 쓰기를 맡는다. 쓰기마다 짧은 트랜잭션 하나이고, 실행 슬롯을 바꾸는 쓰기는 {@link QualityRunSlot} 의 공통
 * 시작 잠금 아래에서 한다. 단계를 시작할 때 대화 번호를 먼저 적어, 도중에 서버가 다시 떠도 비울 대상이 남는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioRuns {

    private final QualityRunRepository runs;
    private final AppUserRepository users;
    private final QualityRunSlot slot;
    private final Clock clock;


    /**
     * 실행 슬롯이 비었으면 새 줄을 만들고 쥔다. 같은 그룹의 도는 시나리오가 쥐었으면 그 줄을 돌려준다. 정리 기한이나 실행 마감이 지난 줄이 쥐었으면 격리하고 새 줄을
     * 만든다.
     *
     * @throws ApiException {@code QUALITY_RUN_BUSY}. 다른 그룹의 실행, 같은 그룹의 묶음 평가, 비우기를 마치지 못한 실행이 슬롯을 쥐었다. 그 줄은 응답에 넣지 않는다
     */
    OpenedScenario open(Long evaluationUserId, ScenarioDefinition definition, Instant deadline, Long requestedByUserId) {
        return slot.underLock(() -> {
            AppUser evaluation = users.findById(evaluationUserId)
                .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "the evaluation user is missing"));
            Optional<QualityRun> holder = slot.holder();
            if (holder.isPresent()) {
                QualityRun held = holder.get();
                if (held.running() && !held.pastDeadline(clock.instant()) && held.kind() == QualityRunKind.SCENARIO
                    && held.groupId().equals(evaluation.groupId())) {
                    return new OpenedScenario(held, false);
                }
                if (!slot.isolateIfExpired(held)) {
                    throw new ApiException(ErrorCode.QUALITY_RUN_BUSY, "another quality run holds the slot");
                }
                // 놓은 슬롯을 같은 트랜잭션에서 다시 쥐면 쓰기 순서에 따라 유일 제약에 걸릴 수 있어 먼저 반영한다
                runs.flush();
            }
            QualityRun created = QualityRun.startScenario(evaluation.groupId(), QualityRunTrigger.ADMIN, requestedByUserId,
                ScenarioResult.started(definition), deadline, clock.instant());
            created.occupySlot();
            return new OpenedScenario(runs.save(created), true);
        });
    }


    /**
     * 단계 결과를 바꿔 적는다. 마감으로 줄을 끝내는 쪽과 덮어쓰지 않게 공통 시작 잠금 안에서 줄이 돌 때만 적는다(rule-68).
     *
     * @return 적었으면 참. 줄이 이미 끝났으면 거짓이고 실행기는 남은 단계를 멈춘다
     */
    boolean record(Long runId, StepResult step, int modelCalls) {
        return slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            if (!run.running()) {
                return false;
            }
            run.recordScenario(run.scenarioResult().withStep(step), modelCalls);
            return true;
        });
    }


    /**
     * 줄을 끝낸다. 모든 단계가 통과해야 {@code PASSED} 다. 마무리하지 못한 단계는 실행 오류로 닫는다. 비우기 끝남과 슬롯 반납을 같은 트랜잭션에서 적는다.
     *
     * @param cleaned 실행이 만든 것을 모두 지웠으면 참
     */
    QualityRun finish(Long runId, boolean cleaned) {
        return slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            if (run.running()) {
                Instant now = clock.instant();
                ScenarioResult closed = run.scenarioResult().withSteps(step -> step.closedIfRunning(ScenarioStepStatus.ERROR, ScenarioRunner.RUN_FAILED, now));
                run.recordScenario(closed, 0);
                boolean passed = closed.steps().stream().allMatch(step -> step.status() == ScenarioStepStatus.PASSED);
                run.finish(passed ? QualityRunStatus.PASSED : QualityRunStatus.FAILED, now);
            }
            if (cleaned) {
                markCleaned(run);
            }
            return run;
        });
    }


    /** 실행이 만든 것을 모두 지웠다고 적는다. 끝난 줄이면 슬롯도 놓는다. */
    void markCleaned(Long runId) {
        slot.underLock(() -> {
            runs.findById(runId).ifPresent(ScenarioRuns::markCleaned);
            return null;
        });
    }


    private static void markCleaned(QualityRun run) {
        run.markCleaned();
        if (!run.running()) {
            run.releaseSlot();
        }
    }


    /** 지운 대화의 링크를 비운다. 비우기 끝남과 슬롯 반납을 덮어쓰지 않게 공통 시작 잠금 안에서 적는다(rule-68). */
    public void dropLinks(Long runId, Set<UUID> removed) {
        slot.underLock(() -> runs.findById(runId).map(run -> {
            run.replaceScenario(run.scenarioResult().withSteps(step -> step.conversationPublicId() != null
                && removed.contains(step.conversationPublicId()) ? step.withoutLinks() : step));
            return run;
        }));
    }


    /** 비우기가 끝나지 않은 끝난 시나리오 줄이다. */
    @Transactional(readOnly = true)
    public List<Long> uncleaned() {
        return runs.findByKindAndStatusNot(QualityRunKind.SCENARIO, QualityRunStatus.RUNNING).stream()
            .filter(run -> !run.cleaned())
            .map(QualityRun::id)
            .toList();
    }


    /**
     * 서버가 다시 떠 끊긴 시나리오를 끝낸다. 시작한 단계는 끊김, 시작하지 않은 단계는 미실행으로 남겨 제품의 기대 불일치와 나눈다. 다시 돌리지 않는다. 슬롯은
     * 쥔 채 두고 {@link EvalCleaner} 가 이어 비운 뒤 놓는다.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    @Transactional
    public void interruptRunning() {
        Instant now = clock.instant();
        for (QualityRun run : runs.findByKindAndStatus(QualityRunKind.SCENARIO, QualityRunStatus.RUNNING)) {
            run.expire(EvalRuns.INTERRUPTED, now);
            log.warn("서버가 다시 떠 끊긴 시나리오를 실패로 끝냈다 runId={}", run.id());
        }
    }
}
