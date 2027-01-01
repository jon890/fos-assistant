package com.bifos.assistant.quality.store.infra.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalStartReceipt;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.FeatureResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

/** 운영과 같은 마이그레이션으로 만든 표에 적고 다시 읽는다. MySQL 에서 도는지는 {@code EvalDbMysqlTest} 가 본다. */
class EvalRunStoreTest {

    private static final Long GROUP = 1L;
    private static final Instant NOW = Instant.parse("2026-12-11T06:00:00.123456Z");

    private final EvalDatabase database = EvalTestDatabase.connected();
    private final EvalRunStore store = new EvalRunStore(database, Clock.systemUTC());


    @AfterEach
    void close() {
        database.destroy();
    }


    @Test
    @DisplayName("평가를 적고 공개 번호로 읽으면 문항과 고정한 모델, 시각, 슬롯이 적은 그대로다")
    void readsEvalAsWritten() {
        QualityRun run = eval(NOW, item("q1", EvalItemStatus.RUNNING), item("q2", EvalItemStatus.RUNNING));
        run.occupySlot();
        run.limitUntil(NOW.plusSeconds(600));
        store.save(run);

        QualityRun read = store.findByPublicId(run.publicId()).orElseThrow();

        assertThat(read).usingRecursiveComparison().isEqualTo(run);
        assertThat(store.findSlotHolder().orElseThrow().id()).isEqualTo(run.id());
        assertThat(store.countRunning()).isOne();
    }


    @Test
    @DisplayName("문항 하나를 고쳐 적으면 그 문항의 줄과 세는 칸만 바뀌고 다른 문항의 줄은 다시 만들지 않는다")
    void updatesOnlyChangedItem() {
        QualityRun run = store.save(eval(NOW, item("q1", EvalItemStatus.RUNNING), item("q2", EvalItemStatus.RUNNING)));
        List<Long> before = itemIds();
        ItemResult failed = new ItemResult("b", "q1", EvalItemStatus.FAILED, "RULES", List.of("MISSING_TOOL:task_create"), 1200, NOW, 3L, null,
            List.of(5L), false).withTurns(List.of(new TurnTrace(1, NOW, 900L, EvalTurnState.STOPPED, EvalTurnStep.JUDGE))).withDefinitionVersion(4);

        run.recordEval(run.evalResult().withItem(failed));
        store.save(run);

        assertThat(itemIds()).isEqualTo(before);
        assertThat(store.findById(run.id()).orElseThrow().evalResult().items()).as("시작한 순서다").containsExactly(failed, item("q2", EvalItemStatus.RUNNING));
        Map<String, Object> row = database.query(jdbc -> jdbc.sql("select * from eval_item where question_key = 'q1'").query().singleRow());
        assertThat(row).containsEntry("status", "FAILED").containsEntry("reason_code", "RULES").containsEntry("elapsed_ms", 1200L)
            .containsEntry("cause", failed.cause().name()).containsEntry("rule", failed.rule()).containsEntry("stopped_turn", failed.stoppedTurn())
            .containsEntry("definition_version", 4);
    }


    @Test
    @DisplayName("배포 뒤 확인의 기능 결과를 적고 다시 읽는다")
    void readsDeployCheckAsWritten() {
        QualityRun run = store.save(QualityRun.start(GROUP, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, NOW));
        run.record(new FeatureResult(QualityFeature.SEARCH, FeatureStatus.FAILED, "NO_SOURCES", 10, UUID.randomUUID(), List.of(2L)), 3);
        run.finish(QualityRunStatus.FAILED, NOW.plusSeconds(5));
        store.save(run);

        assertThat(store.findById(run.id()).orElseThrow()).usingRecursiveComparison().isEqualTo(run);
        assertThat(store.countRunning()).isZero();
    }


    @Test
    @DisplayName("실행 슬롯은 한 줄만 쥐어, 두 번째로 쥐려는 줄은 저장되지 않는다")
    void onlyOneRunHoldsTheSlot() {
        QualityRun first = eval(NOW);
        first.occupySlot();
        store.save(first);
        QualityRun second = eval(NOW);
        second.occupySlot();

        assertThatThrownBy(() -> store.save(second)).isInstanceOf(DuplicateKeyException.class);

        assertThat(store.findRunning(QualityRunKind.EVAL)).extracting(QualityRun::id).containsExactly(first.id());
    }


    @Test
    @DisplayName("문항을 적다 실패하면 실행 줄도 남지 않는다")
    void writesRunAndItemsTogether() {
        QualityRun run = eval(NOW, new ItemResult("b", "x".repeat(400), EvalItemStatus.RUNNING, null, List.of(), 0, NOW, null, null, List.of(), false));

        assertThatThrownBy(() -> store.save(run)).isInstanceOf(RuntimeException.class);

        assertThat(store.countRunning()).isZero();
    }


    @Test
    @DisplayName("접수 기록과 평가를 한 트랜잭션에 적고 그룹과 관리자 번호로만 찾는다")
    void storesScopedStartReceiptsAtomically() {
        UUID request = UUID.randomUUID();
        QualityRun first = database.inTransaction(() -> {
            QualityRun run = store.save(eval(NOW));
            store.saveStartReceipt(new EvalStartReceipt(GROUP, 7L, request, "a".repeat(64), run.id()));
            return run;
        });

        assertThat(store.findStartReceipt(GROUP, 7L, request)).contains(new EvalStartReceipt(GROUP, 7L, request, "a".repeat(64), first.id()));
        assertThat(store.findStartReceipt(2L, 7L, request)).isEmpty();
        assertThat(store.findStartReceipt(GROUP, 8L, request)).isEmpty();
        assertThatThrownBy(() -> database.inTransaction(() -> {
            QualityRun run = store.save(eval(NOW));
            store.saveStartReceipt(new EvalStartReceipt(GROUP, 7L, request, "b".repeat(64), run.id()));
            return run;
        })).isInstanceOf(DuplicateKeyException.class);
        assertThat(store.findRecent(GROUP, QualityRunKind.EVAL, 10)).extracting(QualityRun::id).containsExactly(first.id());
    }


    @Test
    @DisplayName("같은 요청 번호라도 관리자와 그룹이 다르면 다른 접수 줄이고 다시 접속해도 남는다")
    void receiptKeysAreScopedAndPersistAcrossReconnect() {
        String url = EvalTestDatabase.newUrl();
        UUID request = UUID.randomUUID();
        Long firstId;
        Long peerId;
        Long otherId;
        EvalDatabase initial = EvalTestDatabase.at(url);
        try {
            initial.connect(() -> {
            });
            EvalRunStore writer = new EvalRunStore(initial, Clock.systemUTC());
            firstId = writer.save(eval(NOW)).id();
            peerId = writer.save(eval(NOW)).id();
            otherId = writer.save(QualityRun.startEval(2L, QualityRunTrigger.ADMIN, 0, EvalResult.started(null, List.of()), NOW)).id();
            writer.saveStartReceipt(new EvalStartReceipt(GROUP, 7L, request, "a".repeat(64), firstId));
            writer.saveStartReceipt(new EvalStartReceipt(GROUP, 8L, request, "b".repeat(64), peerId));
            writer.saveStartReceipt(new EvalStartReceipt(2L, 7L, request, "c".repeat(64), otherId));
        } finally {
            initial.destroy();
        }
        EvalDatabase reopened = EvalTestDatabase.at(url);
        try {
            reopened.connect(() -> {
            });
            EvalRunStore reader = new EvalRunStore(reopened, Clock.systemUTC());
            assertThat(reader.findStartReceipt(GROUP, 7L, request).orElseThrow().runId()).isEqualTo(firstId);
            assertThat(reader.findStartReceipt(GROUP, 8L, request).orElseThrow().runId()).isEqualTo(peerId);
            assertThat(reader.findStartReceipt(2L, 7L, request).orElseThrow().runId()).isEqualTo(otherId);
        } finally {
            reopened.destroy();
        }
    }


    @Test
    @DisplayName("그룹과 종류, 기간으로 찾고 최근 순과 다음 쪽을 준다")
    void findsByGroupKindAndPeriod() {
        QualityRun old = store.save(eval(NOW.minusSeconds(3600)));
        QualityRun recent = store.save(eval(NOW));
        store.save(QualityRun.startEval(2L, QualityRunTrigger.ADMIN, 0, EvalResult.started(null, List.of()), NOW));
        store.save(QualityRun.start(GROUP, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.ADMIN, NOW));

        assertThat(store.findRecent(GROUP, QualityRunKind.EVAL, 10)).extracting(QualityRun::id).containsExactly(recent.id(), old.id());
        assertThat(store.findRecentBefore(GROUP, QualityRunKind.EVAL, recent.id(), 10)).extracting(QualityRun::id).containsExactly(old.id());
        assertThat(store.findStartedSince(GROUP, QualityRunKind.EVAL, NOW)).extracting(QualityRun::id).containsExactly(recent.id());
        assertThat(store.findRunning(GROUP, QualityRunKind.EVAL).orElseThrow().id()).isEqualTo(recent.id());
        assertThat(store.findByPublicId(null)).isEmpty();
    }


    @Test
    @DisplayName("같은 문항을 여러 번 돌린 결과는 회차마다 한 줄로 적고, 고치면 그 회차의 줄만 바뀌며, 문항의 버전도 회차마다 남는다")
    void keepsEveryAttempt() {
        QualityRun run = eval(NOW);
        run.recordEval(run.evalResult().replaceItems(List.of(item("q1", EvalItemStatus.PASSED).withDefinitionVersion(3), item("q2", EvalItemStatus.PASSED),
            item("q1", EvalItemStatus.PASSED))));
        store.save(run);
        List<Long> before = itemIds();

        List<ItemResult> changed = List.of(run.evalResult().items().get(0), run.evalResult().items().get(1), item("q1", EvalItemStatus.FAILED));
        run.recordEval(run.evalResult().replaceItems(changed));
        store.save(run);

        assertThat(itemIds()).isEqualTo(before).hasSize(3);
        assertThat(store.findById(run.id()).orElseThrow().evalResult().items()).isEqualTo(changed);
        List<String> stored = database.query(jdbc -> jdbc.sql("select concat(question_key, '/', attempt, '/', status, '/', coalesce(definition_version, 0)) from eval_item"
            + " order by id").query(String.class).list());
        assertThat(stored).containsExactly("q1/1/PASSED/3", "q2/1/PASSED/0", "q1/2/FAILED/0");
    }


    @Test
    @DisplayName("운영만 찾으면 로컬에서 올린 줄은 DB 에서부터 읽지 않는다")
    void findsOperationsOnly() {
        QualityRun operations = store.save(eval(NOW));
        QualityRun local = store.save(QualityRun.uploaded(GROUP, UUID.randomUUID(), null, NOW.plusSeconds(1), NOW.plusSeconds(2), EvalResult.started(null, List.of())));

        assertThat(store.findStartedSince(GROUP, QualityRunKind.EVAL, NOW)).extracting(QualityRun::id).containsExactly(operations.id(), local.id());
        assertThat(store.findOperationsStartedSince(GROUP, QualityRunKind.EVAL, NOW)).extracting(QualityRun::id).containsExactly(operations.id());
    }


    @Test
    @DisplayName("서버의 시간대가 한국이어도 시각을 UTC 로 적고 그대로 읽는다")
    void keepsUtcInSeoul() {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        try {
            QualityRun run = store.save(eval(NOW));

            assertThat(store.findById(run.id()).orElseThrow().startedAt()).isEqualTo(NOW);
            String stored = database.query(jdbc -> jdbc.sql("select cast(started_at as varchar) from eval_run").query(String.class).single());
            assertThat(stored).startsWith("2026-12-11 06:00:00");
        } finally {
            TimeZone.setDefault(before);
        }
    }


    private List<Long> itemIds() {
        return database.query(jdbc -> jdbc.sql("select id from eval_item order by id").query(Long.class).list());
    }


    private static QualityRun eval(Instant startedAt, ItemResult... items) {
        QualityRun run = QualityRun.startEval(GROUP, QualityRunTrigger.ADMIN, items.length,
            EvalResult.started("MEDIUM", new PinnedModel("openrouter", "vendor/model", null), List.of("b")), startedAt);
        for (ItemResult item : items) {
            run.recordEval(run.evalResult().withItem(item));
        }
        return run;
    }


    private static ItemResult item(String question, EvalItemStatus status) {
        return new ItemResult("b", question, status, null, List.of(), 0, NOW, null, null, List.of(), false);
    }
}
