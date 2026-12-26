package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.shared.domain.CreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 배포 뒤 확인이나 품질 평가 한 번이다. 테이블을 따로 둔 까닭은 {@code docs/features/admin/agent-quality/design.md} 의 DECISION1 이 갖는다.
 *
 * <p>질문과 답 본문은 담지 않는다. 기능 결과는 기능이 끝날 때마다 더해, 도중에 서버가 다시 떠도 실패한 기능의 대화 번호가 남는다.
 */
@Entity
@Table(name = "quality_run", uniqueConstraints = @UniqueConstraint(name = "uk_quality_run_run_slot", columnNames = "run_slot"))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QualityRun extends CreatedAtEntity {

    /** 묶음 평가와 시나리오가 함께 쓰는 슬롯 이름이다. */
    public static final String SLOT = "QUALITY";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 화면과 API 가 쓰는 번호다. 넣을 때 Hibernate 가 v7 을 채운다. */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    @Column(name = "group_id", nullable = false, updatable = false)
    private Long groupId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 32)
    private QualityRunKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, updatable = false, length = 32)
    private QualityRunTrigger trigger;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private QualityRunStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "item_count", nullable = false)
    private int itemCount;

    @Column(name = "model_call_count", nullable = false)
    private int modelCallCount;

    /** 모델 호출 집계를 마쳤으면 참이고, 수집 중이거나 덜 받았으면 거짓이다. 집계가 도입되기 전의 기록과 배포 뒤 확인은 null이다. */
    @Column(name = "model_calls_complete")
    private Boolean modelCallsComplete;

    @Column(name = "elapsed_ms")
    private Long elapsedMs;

    /** 종류마다 모양이 다르다. 배포 뒤 확인은 기능 결과 배열({@link FeatureResultsConverter}), 평가는 {@link EvalResult}, 시나리오는 {@link ScenarioResult} 다. */
    @Getter(AccessLevel.NONE)
    @Convert(converter = QualityResultConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result_json", columnDefinition = "JSON")
    private QualityResult result = QualityResult.NONE;

    @Column(name = "requested_by_user_id", updatable = false)
    private Long requestedByUserId;

    /**
     * 설치 전체에서 하나만 도는 실행 슬롯을 쥐었으면 {@link #SLOT} 이고 아니면 null 이다. 유일 제약이 한 줄만 쥐게 한다
     * (backend/docs/adr/ADR-20261203-quality-run-slot.md). 줄이 끝나도 비우기를 끝내거나 격리할 때까지 쥔다.
     */
    @Getter(AccessLevel.NONE)
    @Column(name = "run_slot", length = 16)
    private String runSlot;

    /** 실행 마감이다. 지나도 도는 줄은 끊긴 실행으로 보고 끝낸다. 옛 줄과 배포 뒤 확인은 null 이다. */
    @Column(name = "deadline_at")
    private Instant deadlineAt;


    /** 도는 확인 한 줄을 만든다. */
    public static QualityRun start(
        Long groupId, QualityRunKind kind, QualityRunTrigger trigger, Long requestedByUserId, Instant now) {
        QualityRun run = new QualityRun();
        run.groupId = Objects.requireNonNull(groupId, "groupId");
        run.kind = Objects.requireNonNull(kind, "kind");
        run.trigger = Objects.requireNonNull(trigger, "trigger");
        run.status = QualityRunStatus.RUNNING;
        run.startedAt = now.truncatedTo(ChronoUnit.MICROS);
        run.requestedByUserId = requestedByUserId;
        run.result = kind == QualityRunKind.DEPLOY_CHECK ? QualityResult.of(List.<FeatureResult>of()) : QualityResult.NONE;
        return run;
    }


    /**
     * 도는 평가 한 줄을 만든다. 문항 수는 고른 문항 수로 정하고 결과를 더해도 바꾸지 않는다.
     *
     * @param initial 단계와 묶음이 적힌 빈 결과
     */
    public static QualityRun startEval(
        Long groupId, QualityRunTrigger trigger, Long requestedByUserId, int itemCount, EvalResult initial, Instant now) {
        QualityRun run = start(groupId, QualityRunKind.EVAL, trigger, requestedByUserId, now);
        run.modelCallsComplete = false;
        run.itemCount = Math.max(0, itemCount);
        run.result = QualityResult.of(Objects.requireNonNull(initial, "initial"));
        return run;
    }


    /** 도는 시나리오 한 줄을 만든다. 단계 수가 문항 수다. */
    public static QualityRun startScenario(
        Long groupId, QualityRunTrigger trigger, Long requestedByUserId, ScenarioResult initial, Instant deadline, Instant now) {
        QualityRun run = start(groupId, QualityRunKind.SCENARIO, trigger, requestedByUserId, now);
        run.modelCallsComplete = false;
        run.itemCount = initial.steps().size();
        run.result = QualityResult.of(initial);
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
        return result.scenario();
    }


    /** 시나리오 결과를 바꿔 적는다. 끝난 줄에는 적지 않는다. */
    public void recordScenario(ScenarioResult result) {
        requireRunning();
        replaceScenario(result);
    }


    /** 끝난 시나리오의 결과를 고친다. 비우기 끝남, 격리, 보관 기간 뒤 링크 비우기만 쓴다. */
    public void replaceScenario(ScenarioResult result) {
        requireKind(QualityRunKind.SCENARIO);
        this.result = QualityResult.of(Objects.requireNonNull(result, "result"));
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
        this.result = QualityResult.of(next);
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
        this.result = QualityResult.of(Objects.requireNonNull(result, "result"));
    }


    /** 평가 결과다. 평가 줄이 아니면 예외다. */
    public EvalResult evalResult() {
        requireKind(QualityRunKind.EVAL);
        return result.eval();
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
        this.result = QualityResult.of(results().stream().map(FeatureResult::withoutLinks).toList());
    }


    /**
     * 지운 대화의 링크만 비운다. 지우지 못한 대화의 링크는 남겨 다음 정리가 다시 찾게 한다. 대화 없이 실행 번호만 남은 기능은 비운다.
     *
     * @param removed 지웠거나 이미 없는 대화의 공개 식별자
     */
    public void dropLinks(Set<UUID> removed) {
        this.result = QualityResult.of(results().stream()
            .map(result -> result.conversationPublicId() == null || removed.contains(result.conversationPublicId())
                ? result.withoutLinks()
                : result)
            .toList());
    }


    /** 배포 뒤 확인의 기능 결과다. 배포 뒤 확인 줄이 아니면 예외다. */
    public List<FeatureResult> results() {
        requireKind(QualityRunKind.DEPLOY_CHECK);
        return result.features();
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
