package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * 배포 뒤 확인이나 품질 평가, 시나리오 한 번이다. 상태를 바꾸는 규칙만 갖는다. 평가 DB 의 {@code eval_run} 과 {@code eval_item} 에 적고 읽는 일은
 * {@code EvalRunStore} 가, 관리자 응답은 dto 의 {@code EvalView}, {@code ScenarioRunView}, {@code DeployCheckView} 가 맡는다.
 *
 * <p>질문과 답 본문은 담지 않는다. 기능 결과는 기능이 끝날 때마다 더해, 도중에 서버가 다시 떠도 실패한 기능의 대화 번호가 남는다. 바꾼 뒤에는 부르는 쪽이
 * 저장소에 다시 적는다. JPA 처럼 알아서 적히지 않는다.
 */
@Getter
@Accessors(fluent = true)
@Builder(builderMethodName = "stored", access = AccessLevel.PUBLIC)
public class QualityRun {

    /** 묶음 평가와 시나리오가 함께 쓰는 슬롯 이름이다. */
    public static final String SLOT = "QUALITY";

    /** 저장소가 처음 넣을 때 채운다. */
    private Long id;

    /** 화면과 API, 대화의 session 이 쓰는 번호다. 줄을 넣기 전에 정해 대화보다 먼저 있다. */
    private final UUID publicId;

    /** 결과가 온 곳이다. */
    private final EvalRunSource source;

    /** 온 곳에서 이 실행을 가리키는 번호다. 이 서버가 돌린 실행은 {@code publicId} 와 같다. */
    private final UUID externalKey;

    /** 평가가 돈 코드의 커밋이다. 이 서버가 돌린 실행은 비워 둔다. */
    private final String commitSha;
    private final Long groupId;
    private final QualityRunKind kind;
    private final QualityRunTrigger trigger;
    private QualityRunStatus status;
    private final Instant startedAt;
    private Instant finishedAt;
    private int itemCount;
    private int modelCallCount;

    /** 모델 호출 집계를 마쳤으면 참이고, 수집 중이거나 덜 받았으면 거짓이다. 배포 뒤 확인은 null이다. */
    private Boolean modelCallsComplete;
    private Long elapsedMs;

    /** 배포 뒤 확인만 갖는 기능 결과다. 다른 종류는 null 이다. */
    @Getter(AccessLevel.NONE)
    private List<FeatureResult> features;

    /** 묶음 평가만 갖는 결과다. 다른 종류는 null 이다. */
    @Getter(AccessLevel.NONE)
    private EvalResult eval;

    /** 시나리오만 갖는 결과다. 다른 종류는 null 이다. */
    @Getter(AccessLevel.NONE)
    private ScenarioResult scenario;

    /**
     * 설치 전체에서 하나만 도는 실행 슬롯을 쥐었으면 {@link #SLOT} 이고 아니면 null 이다. 유일 제약이 한 줄만 쥐게 한다
     * (backend/docs/adr/ADR-20261203-quality-run-slot.md). 줄이 끝나도 비우기를 끝내거나 격리할 때까지 쥔다.
     */
    private String runSlot;

    /** 실행 마감이다. 지나도 도는 줄은 끊긴 실행으로 보고 끝낸다. 배포 뒤 확인은 null 이다. */
    private Instant deadlineAt;


    /** 도는 확인 한 줄을 만든다. */
    public static QualityRun start(Long groupId, QualityRunKind kind, QualityRunTrigger trigger, Instant now) {
        UUID publicId = UUID.randomUUID();
        return stored()
            .publicId(publicId)
            .source(EvalRunSource.OPERATIONS)
            .externalKey(publicId)
            .groupId(Objects.requireNonNull(groupId, "groupId"))
            .kind(Objects.requireNonNull(kind, "kind"))
            .trigger(Objects.requireNonNull(trigger, "trigger"))
            .status(QualityRunStatus.RUNNING)
            .startedAt(now.truncatedTo(ChronoUnit.MICROS))
            .features(kind == QualityRunKind.DEPLOY_CHECK ? List.of() : null)
            .build();
    }


    /**
     * 개발자가 로컬에서 돌려 올린 끝난 평가 한 줄이다. 사람이 시작한 실행이고, 모델 호출은 이 서버가 세지 않아 집계 칸을 비운다.
     *
     * @param externalKey 로컬 실행을 시작할 때 만든 번호
     * @param result 문항과 묶음 결과가 모두 찬 결과
     */
    public static QualityRun uploaded(
        Long groupId, UUID externalKey, String commitSha, Instant startedAt, Instant finishedAt, EvalResult result) {
        boolean passed = result.bundles().stream().allMatch(bundle -> "PASSED".equals(bundle.status()));
        return stored()
            .publicId(UUID.randomUUID())
            .source(EvalRunSource.LOCAL)
            .externalKey(Objects.requireNonNull(externalKey, "externalKey"))
            .commitSha(commitSha)
            .groupId(Objects.requireNonNull(groupId, "groupId"))
            .kind(QualityRunKind.EVAL)
            .trigger(QualityRunTrigger.ADMIN)
            .status(passed ? QualityRunStatus.PASSED : QualityRunStatus.FAILED)
            .startedAt(startedAt)
            .finishedAt(finishedAt)
            .elapsedMs(Duration.between(startedAt, finishedAt).toMillis())
            .itemCount(result.items().size())
            .eval(result)
            .build();
    }


    /** 저장소가 줄을 처음 넣고 받은 번호를 적는다. */
    public void assignId(Long assigned) {
        if (id != null) {
            throw new IllegalStateException("quality run already has an id");
        }
        id = Objects.requireNonNull(assigned, "assigned");
    }


    /**
     * 도는 평가 한 줄을 만든다. 문항 수는 고른 문항 수로 정하고 결과를 더해도 바꾸지 않는다.
     *
     * @param initial 단계와 묶음이 적힌 빈 결과
     */
    public static QualityRun startEval(
        Long groupId, QualityRunTrigger trigger, int itemCount, EvalResult initial, Instant now) {
        QualityRun run = start(groupId, QualityRunKind.EVAL, trigger, now);
        run.modelCallsComplete = false;
        run.itemCount = Math.max(0, itemCount);
        run.eval = Objects.requireNonNull(initial, "initial");
        return run;
    }


    /** 도는 시나리오 한 줄을 만든다. 단계 수가 문항 수다. */
    public static QualityRun startScenario(
        Long groupId, QualityRunTrigger trigger, ScenarioResult initial, Instant deadline, Instant now) {
        QualityRun run = start(groupId, QualityRunKind.SCENARIO, trigger, now);
        run.modelCallsComplete = false;
        run.itemCount = initial.steps().size();
        run.scenario = initial;
        run.limitUntil(deadline);
        return run;
    }


    /** 완료된 공급자 응답의 수와 수집 범위를 적는다. */
    public void finishModelCalls(int confirmed, boolean complete) {
        modelCallCount = confirmed;
        modelCallsComplete = complete;
    }


    /** 실행 마감을 적는다. */
    public void limitUntil(Instant deadline) {
        deadlineAt = deadline == null ? null : deadline.truncatedTo(ChronoUnit.MICROS);
    }


    /** 마감이 있고 지났는가. */
    public boolean pastDeadline(Instant now) {
        return deadlineAt != null && !deadlineAt.isAfter(now);
    }


    /** 시나리오 결과다. 시나리오 줄이 아니면 예외다. */
    public ScenarioResult scenarioResult() {
        requireKind(QualityRunKind.SCENARIO);
        return scenario;
    }


    /** 시나리오 결과를 바꿔 적는다. 끝난 줄에는 적지 않는다. */
    public void recordScenario(ScenarioResult result) {
        requireRunning();
        replaceScenario(result);
    }


    /** 끝난 시나리오의 결과를 고친다. 비우기 끝남, 격리, 보관 기간 뒤 링크 비우기만 쓴다. */
    public void replaceScenario(ScenarioResult result) {
        requireKind(QualityRunKind.SCENARIO);
        scenario = Objects.requireNonNull(result, "result");
    }


    /** 평가나 시나리오가 만든 것을 모두 지웠는가. */
    public boolean cleaned() {
        return kind == QualityRunKind.SCENARIO ? scenarioResult().cleaned() : evalResult().cleaned();
    }


    /** 평가나 시나리오에 비우기 끝남을 적는다. */
    public void markCleaned() {
        if (kind == QualityRunKind.SCENARIO) {
            replaceScenario(scenarioResult().markCleaned());
        } else {
            replaceEval(evalResult().markCleaned());
        }
    }


    /** 평가나 시나리오에 슬롯을 놓은 시각을 적는다. 처음 적은 시각을 남긴다. */
    public void markIsolated(Instant now) {
        if (kind == QualityRunKind.SCENARIO) {
            replaceScenario(scenarioResult().markIsolated(now));
        } else {
            replaceEval(evalResult().markIsolated(now));
        }
    }


    /**
     * 마감이 지난 도는 줄을 끝낸다. 시작한 문항이나 단계는 끊김으로 닫고 줄은 실패다. 실행기가 아직 살아 있어도 끝난 줄에는 더 적지 못한다.
     *
     * @param interrupted 끊긴 문항의 까닭 코드
     */
    public void expire(String interrupted, Instant now) {
        if (kind == QualityRunKind.SCENARIO) {
            recordScenario(scenarioResult().withSteps(step -> step.closedIfRunning(ScenarioStepStatus.INTERRUPTED, interrupted, now)));
        } else {
            recordEval(evalResult().withItems(item -> item.status() == EvalItemStatus.RUNNING ? item.closedAs(interrupted) : item));
        }
        finish(QualityRunStatus.FAILED, now);
    }


    /** 기능 하나의 결과를 더한다. 끝난 줄에는 더하지 않는다. */
    public void record(FeatureResult result, int modelCalls) {
        requireRunning();
        List<FeatureResult> next = new ArrayList<>(results());
        next.add(Objects.requireNonNull(result, "result"));
        features = List.copyOf(next);
        itemCount = next.size();
        modelCallCount += Math.max(0, modelCalls);
    }


    /** 평가 결과를 바꿔 적는다. 끝난 줄에는 적지 않는다. */
    public void recordEval(EvalResult result) {
        requireRunning();
        replaceEval(result);
    }


    /** 끝난 평가의 결과를 고친다. 비우기 끝남 표시와 보관 기간 뒤 링크 비우기만 쓴다. 판정과 숫자는 부르는 쪽이 바꾸지 않는다. */
    public void replaceEval(EvalResult result) {
        requireKind(QualityRunKind.EVAL);
        eval = Objects.requireNonNull(result, "result");
    }


    /** 평가 결과다. 평가 줄이 아니면 예외다. */
    public EvalResult evalResult() {
        requireKind(QualityRunKind.EVAL);
        return eval;
    }


    /** 확인을 끝낸다. 도는 줄에서만 바꾸고, 끝난 줄은 다시 바뀌지 않는다. */
    public void finish(QualityRunStatus outcome, Instant now) {
        requireRunning();
        if (outcome == QualityRunStatus.RUNNING) {
            throw new IllegalArgumentException("outcome must be a finished status");
        }
        status = outcome;
        finishedAt = now.truncatedTo(ChronoUnit.MICROS);
        elapsedMs = Duration.between(startedAt, finishedAt).toMillis();
    }


    /** 30일이 지난 실패 기능의 대화와 실행 링크를 비운다. 결과와 숫자는 남는다. */
    public void dropLinks() {
        features = results().stream().map(FeatureResult::withoutLinks).toList();
    }


    /**
     * 지운 대화의 링크만 비운다. 지우지 못한 대화의 링크는 남겨 다음 정리가 다시 찾게 한다. 대화 없이 실행 번호만 남은 기능은 비운다.
     *
     * @param removed 지웠거나 이미 없는 대화의 공개 식별자
     */
    public void dropLinks(Set<UUID> removed) {
        features = results().stream()
            .map(result -> result.conversationPublicId() == null || removed.contains(result.conversationPublicId())
                ? result.withoutLinks()
                : result)
            .toList();
    }


    /** 배포 뒤 확인의 기능 결과다. 배포 뒤 확인 줄이 아니면 예외다. */
    public List<FeatureResult> results() {
        requireKind(QualityRunKind.DEPLOY_CHECK);
        return features;
    }


    /** 실행 슬롯을 쥔다. 도는 줄만 쥔다. */
    public void occupySlot() {
        requireRunning();
        runSlot = SLOT;
    }


    /** 실행 슬롯을 놓는다. 쥐지 않았으면 그대로다. */
    public void releaseSlot() {
        runSlot = null;
    }


    public boolean holdsSlot() {
        return runSlot != null;
    }


    public boolean running() {
        return status == QualityRunStatus.RUNNING;
    }


    private void requireKind(QualityRunKind expected) {
        if (kind != expected) {
            throw new IllegalStateException("quality run kind is " + kind + ", not " + expected);
        }
    }


    private void requireRunning() {
        if (!running()) {
            throw new IllegalStateException("quality run already finished");
        }
    }
}
