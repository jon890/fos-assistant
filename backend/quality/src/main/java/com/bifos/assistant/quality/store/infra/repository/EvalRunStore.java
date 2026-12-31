package com.bifos.assistant.quality.store.infra.repository;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalStartReceipt;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.FeatureResultsConverter;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.EvalColumns;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 DB 의 {@code eval_run} 과 {@code eval_item} 을 적고 읽는다. 평가의 문항은 {@code eval_item} 의 줄이고, 시나리오의 단계와 배포 뒤 확인의 기능은
 * {@code eval_run.result_json} 에 둔다.
 *
 * <p>{@code detail} 과 {@code result_json} 이 원본이다. 나란한 칸은 SQL 로 세려고 적을 때마다 원본에서 다시 뽑는다. 읽을 때는 원본만 본다. 줄을 지우는
 * 메서드는 두지 않는다. 지난번과 비교하려고 결과를 쌓는다.
 */
@Repository
@RequiredArgsConstructor
public class EvalRunStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** {@code eval_item.rule} 의 길이다. */
    private static final int RULE_LENGTH = 100;

    private final EvalDatabase database;
    private final Clock clock;


    /**
     * 줄을 넣거나 고친다. 평가의 문항은 바뀐 것만 적는다. 읽은 줄을 고쳐 적는 쪽은 공통 시작 잠금 안에서 읽고 적어 다른 쓰기를 덮지 않는다(rule-68).
     *
     * @return 넘긴 그 줄. 처음 넣었으면 번호가 채워진다
     */
    public QualityRun save(QualityRun run) {
        return database.inTransaction(() -> {
            if (run.id() == null) {
                insert(run);
            } else {
                update(run);
            }
            if (run.kind() == QualityRunKind.EVAL) {
                saveItems(run.id(), run.evalResult());
            }
            return run;
        });
    }


    private void insert(QualityRun run) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        PinnedModel planned = run.kind() == QualityRunKind.EVAL ? run.evalResult().model() : null;
        database.query(jdbc -> state(jdbc.sql("""
                insert into eval_run (public_id, source, external_key, commit_sha, group_id, kind, trigger_type, status, run_slot, tier, planned_provider,
                    planned_model, started_at, finished_at, deadline_at, elapsed_ms, item_count, model_call_count, model_calls_complete, result_json,
                    created_at)
                values (:publicId, :source, :externalKey, :commitSha, :groupId, :kind, :trigger, :status, :runSlot, :tier, :plannedProvider,
                    :plannedModel, :startedAt, :finishedAt, :deadlineAt, :elapsedMs, :itemCount, :modelCallCount, :modelCallsComplete, :result,
                    :createdAt)
                """), run)
            .param("publicId", bytes(run.publicId()))
            .param("source", run.source().name())
            .param("externalKey", run.externalKey().toString())
            .param("commitSha", run.commitSha())
            .param("groupId", run.groupId())
            .param("kind", run.kind().name())
            .param("trigger", run.trigger().name())
            .param("tier", run.kind() == QualityRunKind.EVAL ? run.evalResult().tier() : null)
            .param("plannedProvider", planned == null ? null : planned.provider())
            .param("plannedModel", planned == null ? null : planned.model())
            .param("startedAt", EvalColumns.utc(run.startedAt()))
            .param("createdAt", EvalColumns.utc(clock.instant()))
            .update(key, "id"));
        run.assignId(key.getKeyAs(Number.class) == null ? null : key.getKeyAs(Number.class).longValue());
    }


    private void update(QualityRun run) {
        int updated = database.query(jdbc -> state(jdbc.sql("""
                update eval_run set status = :status, run_slot = :runSlot, finished_at = :finishedAt, deadline_at = :deadlineAt,
                    elapsed_ms = :elapsedMs, item_count = :itemCount, model_call_count = :modelCallCount, model_calls_complete = :modelCallsComplete,
                    result_json = :result
                where id = :id
                """), run)
            .param("id", run.id())
            .update());
        if (updated != 1) {
            throw new IllegalStateException("no eval run to update: " + run.id());
        }
    }


    /** 처음 넣을 때와 고칠 때 함께 적는 칸이다. */
    private static JdbcClient.StatementSpec state(JdbcClient.StatementSpec sql, QualityRun run) {
        return sql.param("status", run.status().name())
            .param("runSlot", run.runSlot())
            .param("finishedAt", EvalColumns.utc(run.finishedAt()))
            .param("deadlineAt", EvalColumns.utc(run.deadlineAt()))
            .param("elapsedMs", run.elapsedMs())
            .param("itemCount", run.itemCount())
            .param("modelCallCount", run.modelCallCount())
            .param("modelCallsComplete", run.modelCallsComplete())
            .param("result", result(run));
    }


    private void saveItems(Long runId, EvalResult result) {
        List<ItemResult> stored = items(List.of(runId)).getOrDefault(runId, List.of());
        List<Integer> attempts = result.attempts();
        for (int index = 0; index < attempts.size(); index++) {
            ItemResult item = result.items().get(index);
            int attempt = attempts.get(index);
            Optional<ItemResult> before = stored.stream().filter(existing -> existing.sameQuestion(item)).skip(attempt - 1L).findFirst();
            if (before.isEmpty()) {
                database.query(jdbc -> values(jdbc.sql("""
                        insert into eval_item (run_id, bundle_key, question_key, attempt, definition_version, status, reason_code, cause, rule, stopped_turn, elapsed_ms,
                            input_tokens, output_tokens, cost_micros, currency, detail)
                        values (:runId, :bundle, :question, :attempt, :definitionVersion, :status, :reasonCode, :cause, :rule, :stoppedTurn, :elapsedMs,
                            :inputTokens, :outputTokens, :costMicros, :currency, :detail)
                        """), runId, item, attempt).update());
            } else if (!before.get().equals(item)) {
                database.query(jdbc -> values(jdbc.sql("""
                        update eval_item set definition_version = :definitionVersion, status = :status, reason_code = :reasonCode, cause = :cause, rule = :rule, stopped_turn = :stoppedTurn,
                            elapsed_ms = :elapsedMs, input_tokens = :inputTokens, output_tokens = :outputTokens, cost_micros = :costMicros,
                            currency = :currency, detail = :detail
                        where run_id = :runId and bundle_key = :bundle and question_key = :question and attempt = :attempt
                        """), runId, item, attempt).update());
            }
        }
    }


    private static JdbcClient.StatementSpec values(JdbcClient.StatementSpec sql, Long runId, ItemResult item, int attempt) {
        ItemUsage usage = item.usage();
        String rule = item.rule();
        return sql.param("runId", runId)
            .param("bundle", item.bundle())
            .param("question", item.question())
            .param("attempt", attempt)
            .param("definitionVersion", item.definitionVersion())
            .param("status", item.status().name())
            .param("reasonCode", item.reasonCode())
            .param("cause", item.cause() == null ? null : item.cause().name())
            .param("rule", rule == null || rule.length() <= RULE_LENGTH ? rule : rule.substring(0, RULE_LENGTH))
            .param("stoppedTurn", item.stoppedTurn())
            .param("elapsedMs", item.elapsedMs())
            .param("inputTokens", usage == null ? null : usage.inputTokens())
            .param("outputTokens", usage == null ? null : usage.outputTokens())
            .param("costMicros", usage == null ? null : usage.costMicros())
            .param("currency", usage == null ? null : usage.currency())
            .param("detail", JSON.writeValueAsString(item));
    }


    public Optional<QualityRun> findById(Long id) {
        return find("where id = :id", Map.of("id", id)).stream().findFirst();
    }


    /** 공개 번호가 null 이면 비어 있다. session 이 평가의 것이 아니면 번호가 없다. */
    public Optional<QualityRun> findByPublicId(UUID publicId) {
        return publicId == null ? Optional.empty() : find("where public_id = :publicId", Map.of("publicId", bytes(publicId))).stream().findFirst();
    }


    /** 온 곳의 번호로 찾는다. 같은 결과가 다시 올라왔는지 본다. */
    public Optional<QualityRun> findByKey(EvalRunSource source, UUID externalKey) {
        return find("where source = :source and external_key = :externalKey", Map.of("source", source.name(), "externalKey", externalKey.toString()))
            .stream().findFirst();
    }


    /** 시작을 접수한 번호다. 다른 관리자나 그룹의 줄을 읽지 않는다. */
    public Optional<EvalStartReceipt> findStartReceipt(Long groupId, Long adminId, UUID requestId) {
        return database.query(jdbc -> jdbc.sql("""
                select fingerprint, run_id from eval_start_receipt
                where group_id = :groupId and admin_id = :adminId and request_id = :requestId
                """)
            .param("groupId", groupId).param("adminId", adminId).param("requestId", requestId.toString())
            .query((row, index) -> new EvalStartReceipt(groupId, adminId, requestId,
                row.getString("fingerprint"), row.getLong("run_id")))
            .optional());
    }


    /** 공통 시작 잠금과 실행을 적는 트랜잭션 안에서만 부른다. */
    public void saveStartReceipt(EvalStartReceipt receipt) {
        database.query(jdbc -> jdbc.sql("""
                insert into eval_start_receipt (group_id, admin_id, request_id, fingerprint, run_id)
                values (:groupId, :adminId, :requestId, :fingerprint, :runId)
                """)
            .param("groupId", receipt.groupId()).param("adminId", receipt.adminId())
            .param("requestId", receipt.requestId().toString()).param("fingerprint", receipt.fingerprint())
            .param("runId", receipt.runId()).update());
    }


    /** 실행 슬롯을 쥔 줄이다. 유일 제약이 한 줄만 허용한다. 공통 시작 잠금 안에서 읽는다. */
    public Optional<QualityRun> findSlotHolder() {
        return find("where run_slot = :slot", Map.of("slot", QualityRun.SLOT)).stream().findFirst();
    }


    /** 그룹에서 지금 도는 그 종류의 실행이다. */
    public Optional<QualityRun> findRunning(Long groupId, QualityRunKind kind) {
        return find("where group_id = :groupId and kind = :kind and status = 'RUNNING' order by id desc limit 1",
            Map.of("groupId", groupId, "kind", kind.name())).stream().findFirst();
    }


    /** 끝내지 못한 그 종류의 줄이다. */
    public List<QualityRun> findRunning(QualityRunKind kind) {
        return find("where kind = :kind and status = 'RUNNING' order by id", Map.of("kind", kind.name()));
    }


    /** 이 서버가 돌려 끝난 그 종류의 줄이다. 비우기가 끝나지 않은 실행을 찾는다. */
    public List<QualityRun> findEnded(QualityRunKind kind) {
        return find("where kind = :kind and source = 'OPERATIONS' and status <> 'RUNNING' order by id", Map.of("kind", kind.name()));
    }


    /** 그룹에서 그 시각부터 시작한 그 종류의 줄을 오래된 것부터 읽는다. 기간을 모아 셀 때 쓴다. */
    public List<QualityRun> findStartedSince(Long groupId, QualityRunKind kind, Instant from) {
        return find("where group_id = :groupId and kind = :kind and started_at >= :from order by started_at, id",
            Map.of("groupId", groupId, "kind", kind.name(), "from", EvalColumns.utc(from)));
    }


    /** {@link #findStartedSince} 와 같되 이 서버가 돌린 줄만 읽는다. */
    public List<QualityRun> findOperationsStartedSince(Long groupId, QualityRunKind kind, Instant from) {
        return find("where group_id = :groupId and kind = :kind and source = 'OPERATIONS' and started_at >= :from order by started_at, id",
            Map.of("groupId", groupId, "kind", kind.name(), "from", EvalColumns.utc(from)));
    }


    /** 그룹의 그 종류 실행을 최근 순으로 읽는다. 첫 쪽이다. */
    public List<QualityRun> findRecent(Long groupId, QualityRunKind kind, int limit) {
        return find("where group_id = :groupId and kind = :kind order by id desc limit :limit",
            Map.of("groupId", groupId, "kind", kind.name(), "limit", limit));
    }


    /** 이 서버가 돌린 그 종류 실행만 최근 순으로 읽는다. 올린 결과가 많아도 읽는 수를 차지하지 않는다. */
    public List<QualityRun> findRecentOperations(Long groupId, QualityRunKind kind, int limit) {
        return find("where group_id = :groupId and kind = :kind and source = 'OPERATIONS' order by id desc limit :limit",
            Map.of("groupId", groupId, "kind", kind.name(), "limit", limit));
    }


    /** {@code id} 보다 앞선 실행을 최근 순으로 읽는다. 다음 쪽이다. */
    public List<QualityRun> findRecentBefore(Long groupId, QualityRunKind kind, Long id, int limit) {
        return find("where group_id = :groupId and kind = :kind and id < :id order by id desc limit :limit",
            Map.of("groupId", groupId, "kind", kind.name(), "id", id, "limit", limit));
    }


    /** 온 곳과 종류가 같은 실행 가운데 먼저 시작한 것을 가까운 것부터 읽는다. 올린 결과는 받은 순서와 돈 순서가 다를 수 있어 시작한 때로 찾는다. */
    public List<QualityRun> findStartedEarlier(QualityRun run, int limit) {
        return find("where group_id = :groupId and kind = :kind and source = :source and (started_at < :at or (started_at = :at and id < :id))"
            + " order by started_at desc, id desc limit :limit",
            Map.of("groupId", run.groupId(), "kind", run.kind().name(), "source", run.source().name(), "at", EvalColumns.utc(run.startedAt()), "id", run.id(),
                "limit", limit));
    }


    /** 진행 중인 모든 종류의 줄 수다. 배포가 끊길 일을 셀 때 쓴다. */
    public int countRunning() {
        return database.query(jdbc -> jdbc.sql("select count(*) from eval_run where status = 'RUNNING'").query(Integer.class).single());
    }


    private List<QualityRun> find(String where, Map<String, ?> params) {
        List<RunRow> rows = database.query(jdbc -> jdbc.sql("""
                select id, public_id, source, external_key, commit_sha, group_id, kind, trigger_type, status, run_slot, started_at, finished_at, deadline_at, elapsed_ms, item_count,
                    model_call_count, model_calls_complete, result_json
                from eval_run
                """ + where).params(params).query((row, index) -> row(row)).list());
        Map<Long, List<ItemResult>> items = items(rows.stream().filter(row -> row.kind() == QualityRunKind.EVAL).map(RunRow::id).toList());
        return rows.stream().map(row -> row.toRun(items.getOrDefault(row.id(), List.of()))).toList();
    }


    /** 평가마다의 문항이다. 문항을 시작한 순서다. */
    private Map<Long, List<ItemResult>> items(List<Long> runIds) {
        Map<Long, List<ItemResult>> byRun = new HashMap<>();
        if (runIds.isEmpty()) {
            return byRun;
        }
        database.query(jdbc -> jdbc.sql("select run_id, detail from eval_item where run_id in (:runIds) order by id").param("runIds", runIds)
            .query((row, index) -> byRun.computeIfAbsent(row.getLong("run_id"), id -> new ArrayList<>())
                .add(JSON.readValue(EvalColumns.json(row, "detail"), ItemResult.class)))
            .list());
        return byRun;
    }


    private static RunRow row(ResultSet row) throws SQLException {
        return new RunRow(row.getLong("id"), QualityRunKind.valueOf(row.getString("kind")), EvalColumns.json(row, "result_json"), QualityRun.stored()
            .id(row.getLong("id"))
            .publicId(uuid(row.getBytes("public_id")))
            .source(EvalRunSource.valueOf(row.getString("source")))
            .externalKey(UUID.fromString(row.getString("external_key")))
            .commitSha(row.getString("commit_sha"))
            .groupId(row.getLong("group_id"))
            .kind(QualityRunKind.valueOf(row.getString("kind")))
            .trigger(QualityRunTrigger.valueOf(row.getString("trigger_type")))
            .status(QualityRunStatus.valueOf(row.getString("status")))
            .runSlot(row.getString("run_slot"))
            .startedAt(EvalColumns.instant(row, "started_at"))
            .finishedAt(EvalColumns.instant(row, "finished_at"))
            .deadlineAt(EvalColumns.instant(row, "deadline_at"))
            .elapsedMs(row.getObject("elapsed_ms", Long.class))
            .itemCount(row.getInt("item_count"))
            .modelCallCount(row.getInt("model_call_count"))
            .modelCallsComplete(row.getObject("model_calls_complete", Boolean.class)));
    }


    /** 문항을 읽기 전의 줄이다. */
    private record RunRow(Long id, QualityRunKind kind, String result, QualityRun.QualityRunBuilder columns) {

        QualityRun toRun(List<ItemResult> items) {
            return switch (kind) {
                case EVAL -> columns.eval(EvalResult.read(result).replaceItems(items)).build();
                case SCENARIO -> columns.scenario(ScenarioResult.read(result)).build();
                case DEPLOY_CHECK -> columns.features(FeatureResultsConverter.read(result)).build();
            };
        }
    }


    private static String result(QualityRun run) {
        return switch (run.kind()) {
            case EVAL -> EvalResult.write(run.evalResult().replaceItems(List.of()));
            case SCENARIO -> ScenarioResult.write(run.scenarioResult());
            case DEPLOY_CHECK -> FeatureResultsConverter.write(run.results());
        };
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    private static UUID uuid(byte[] value) {
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
