package com.bifos.assistant.quality.question.infra.repository;

import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.DefinitionKey;
import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.domain.StoredBody;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.domain.type.DefinitionState;
import com.bifos.assistant.quality.store.infra.EvalColumns;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 평가 DB 의 {@code eval_definition} 과 {@code eval_definition_version} 을 적고 읽는다. 버전은 더하기만 하고 고치거나 지우지 않는다.
 *
 * <p>{@code applied_rev} 와 {@code applied_hash} 는 {@link #markApplied} 만 쓴다. 둘은 늘 함께 바뀐다.
 */
@Repository
@RequiredArgsConstructor
public class EvalDefinitionStore {

    private final EvalDatabase database;
    private final Clock clock;


    /** 평가 DB 만의 트랜잭션 하나로 돌린다. */
    public <T> T inTransaction(Supplier<T> work) {
        return database.inTransaction(work);
    }


    /** 쉬는 것과 로컬 전용까지 모두다. 묶음마다 도는 순서다. */
    public List<EvalDefinition> findAll() {
        return definitions("", Map.of());
    }


    /** 묶음 하나와 그 문항이다. */
    public List<EvalDefinition> findAll(String bundle) {
        return definitions("where d.bundle_key = :bundle", Map.of("bundle", bundle));
    }


    private List<EvalDefinition> definitions(String where, Map<String, ?> params) {
        return database.query(jdbc -> jdbc.sql("""
            select d.id, d.kind, d.bundle_key, d.question_key, d.position, d.current_version, d.applied_rev, d.applied_hash, d.pending_rev,
                d.pending_body, v.body_hash
            from eval_definition d join eval_definition_version v on v.definition_id = d.id and v.version = d.current_version
            %s
            order by d.bundle_key, d.kind, d.position, d.id
            """.formatted(where)).params(params).query((row, index) -> definition(row)).list());
    }


    private static EvalDefinition definition(ResultSet row) throws SQLException {
        String pending = EvalColumns.json(row, "pending_body");
        return new EvalDefinition(row.getLong("id"), DefinitionKind.valueOf(row.getString("kind")), row.getString("bundle_key"),
            row.getString("question_key"), row.getInt("position"), row.getInt("current_version"), row.getString("body_hash"),
            row.getInt("applied_rev"), row.getString("applied_hash"), row.getInt("pending_rev"),
            pending == null ? null : DefinitionBody.read(pending).hash());
    }


    /** 이 서버의 평가가 고를 수 있는 글이다. 쉬는 것과 로컬 전용은 뺀다. 묶음마다 묶음 줄이 먼저이고 문항은 도는 순서다. */
    public List<StoredBody> findRunnable() {
        return bodies("where d.state = 'ACTIVE' and d.local_only = false", Map.of());
    }


    /** 묶음 하나와 그 문항이다. */
    public List<StoredBody> findRunnable(String bundle) {
        return bodies("where d.state = 'ACTIVE' and d.local_only = false and d.bundle_key = :bundle", Map.of("bundle", bundle));
    }


    /** 쉬는 것까지 모든 묶음의 글이다. 문항은 없다. */
    public List<StoredBody> findBundles() {
        return bodies("where d.kind = 'BUNDLE'", Map.of());
    }


    private List<StoredBody> bodies(String where, Map<String, ?> params) {
        return database.query(jdbc -> jdbc.sql("""
            select d.kind, d.bundle_key, d.question_key, d.current_version, v.body
            from eval_definition d join eval_definition_version v on v.definition_id = d.id and v.version = d.current_version
            %s
            order by d.bundle_key, d.kind, d.position, d.id
            """.formatted(where)).params(params)
            .query((row, index) -> new StoredBody(DefinitionKind.valueOf(row.getString("kind")), row.getString("bundle_key"),
                row.getString("question_key"), row.getInt("current_version"), DefinitionBody.read(EvalColumns.json(row, "body"))))
            .list());
    }


    /**
     * 글의 해시가 같은 문항의 버전이다. 글에 문항 id 가 들어 있어 한 묶음에서 해시가 같으면 같은 문항이다. 같은 글로 되돌린 적이 있으면 나중 버전이다.
     *
     * @param hashes 찾을 해시. 비어 있으면 찾지 않는다
     * @return 묶음과 해시마다의 버전. 없는 것은 들지 않는다
     */
    public Map<DefinitionKey, Integer> findQuestionVersions(Collection<String> hashes) {
        if (hashes.isEmpty()) {
            return Map.of();
        }
        Map<DefinitionKey, Integer> found = new HashMap<>();
        database.query(jdbc -> jdbc.sql("""
            select d.bundle_key, v.body_hash, max(v.version) as version
            from eval_definition d join eval_definition_version v on v.definition_id = d.id
            where d.kind = 'QUESTION' and v.body_hash in (:hashes)
            group by d.bundle_key, v.body_hash
            """).param("hashes", hashes)
            .query((row, index) -> found.put(new DefinitionKey(row.getString("bundle_key"), row.getString("body_hash")), row.getInt("version")))
            .list());
        return found;
    }


    /** 파일의 묶음이나 문항을 첫 버전으로 넣고 반영한 것으로 적는다. */
    public void insert(String bundle, BundleFile.Entry entry, int position, DefinitionReason reason) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        DefinitionKind kind = entry.question().isEmpty() ? DefinitionKind.BUNDLE : DefinitionKind.QUESTION;
        database.query(jdbc -> choice(jdbc.sql("""
            insert into eval_definition (kind, bundle_key, question_key, position, state, local_only, current_version)
            values (:kind, :bundle, :question, :position, :state, :localOnly, 1)
            """), entry.body())
            .param("kind", kind.name())
            .param("bundle", bundle)
            .param("question", entry.question())
            .param("position", position)
            .update(key, "id"));
        long id = key.getKeyAs(Number.class).longValue();
        insertVersion(id, 1, entry.body(), reason);
        markApplied(id, entry);
    }


    /** 파일의 글로 새 버전을 만들고 반영한 것으로 적는다. */
    public void deploy(EvalDefinition definition, BundleFile.Entry entry) {
        int next = definition.currentVersion() + 1;
        insertVersion(definition.id(), next, entry.body(), DefinitionReason.DEPLOY);
        int updated = database.query(jdbc -> choice(jdbc.sql("""
            update eval_definition set current_version = :next, state = :state, local_only = :localOnly
            where id = :id and current_version = :before
            """), entry.body())
            .param("next", next)
            .param("id", definition.id())
            .param("before", definition.currentVersion())
            .update());
        if (updated != 1) {
            // 읽은 뒤에 다른 서버가 고쳤다. 전체를 되돌리고 다음 접속에서 새 글로 다시 본다
            throw new IllegalStateException("eval definition changed while deploying: " + definition.id());
        }
        markApplied(definition.id(), entry);
    }


    /** 글에서 뽑는 두 칸이다. */
    private static JdbcClient.StatementSpec choice(JdbcClient.StatementSpec sql, DefinitionBody body) {
        return sql.param("state", (body.flag("resting") ? DefinitionState.RESTING : DefinitionState.ACTIVE).name())
            .param("localOnly", body.flag("local"));
    }


    private void insertVersion(long id, int version, DefinitionBody body, DefinitionReason reason) {
        database.query(jdbc -> jdbc.sql("""
            insert into eval_definition_version (definition_id, version, body, body_hash, reason, created_at)
            values (:id, :version, :body, :hash, :reason, :createdAt)
            """)
            .param("id", id)
            .param("version", version)
            .param("body", body.json())
            .param("hash", body.hash())
            .param("reason", reason.name())
            .param("createdAt", EvalColumns.utc(clock.instant()))
            .update());
    }


    /** 파일의 글을 반영한 것으로 적는다. 그 글이나 더 앞선 글이 기다리고 있었으면 없앤다. */
    public void markApplied(Long id, BundleFile.Entry entry) {
        database.query(jdbc -> jdbc.sql("update eval_definition set applied_rev = :rev, applied_hash = :hash where id = :id")
            .param("rev", entry.rev())
            .param("hash", entry.body().hash())
            .param("id", id)
            .update());
        database.query(jdbc -> jdbc.sql("update eval_definition set pending_body = null, pending_rev = null where id = :id and pending_rev <= :rev")
            .param("rev", entry.rev())
            .param("id", id)
            .update());
    }


    /** 화면에서 고친 글과 겹친 파일의 글을 기다리게 둔다. 지금 글은 바꾸지 않는다. */
    public void hold(Long id, BundleFile.Entry entry) {
        database.query(jdbc -> jdbc.sql("update eval_definition set pending_body = :body, pending_rev = :rev where id = :id")
            .param("body", entry.body().json())
            .param("rev", entry.rev())
            .param("id", id)
            .update());
    }


    public void move(Long id, int position) {
        database.query(jdbc -> jdbc.sql("update eval_definition set position = :position where id = :id")
            .param("position", position)
            .param("id", id)
            .update());
    }
}
