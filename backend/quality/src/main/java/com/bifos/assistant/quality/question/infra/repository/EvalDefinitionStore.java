package com.bifos.assistant.quality.question.infra.repository;

import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.DefinitionVersion;
import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.domain.StoredBody;
import com.bifos.assistant.quality.question.domain.StoredDefinition;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.domain.type.DefinitionState;
import com.bifos.assistant.quality.store.infra.EvalColumns;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Collection;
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


    /**
     * 이 묶음을 고치는 다른 트랜잭션이 끝나기를 기다린다. 뒤에 읽는 글은 앞 트랜잭션이 저장한 것이다. 트랜잭션에서 맨 먼저 부른다.
     */
    public void lockBundle(String bundle) {
        database.query(jdbc -> jdbc.sql("select id from eval_definition where bundle_key = :bundle and question_key = '' for update")
            .param("bundle", bundle).query(Long.class).optional());
    }


    /** 쉬는 것과 로컬 전용까지 모두다. 묶음마다 도는 순서다. */
    public List<EvalDefinition> findAll() {
        return findStored().stream().map(StoredDefinition::definition).toList();
    }


    /** 묶음 하나와 그 문항이다. */
    public List<EvalDefinition> findAll(String bundle) {
        return findStored(bundle).stream().map(StoredDefinition::definition).toList();
    }


    /** 쉬는 것과 로컬 전용까지 모두와 지금 글이다. 묶음마다 묶음 줄이 먼저이고 문항은 도는 순서다. */
    public List<StoredDefinition> findStored() {
        return stored("", Map.of());
    }


    /** 묶음 하나와 그 문항, 지금 글이다. */
    public List<StoredDefinition> findStored(String bundle) {
        return stored("where d.bundle_key = :bundle", Map.of("bundle", bundle));
    }


    private List<StoredDefinition> stored(String where, Map<String, ?> params) {
        return database.query(jdbc -> jdbc.sql("""
            select d.id, d.kind, d.bundle_key, d.question_key, d.position, d.current_version, d.applied_rev, d.applied_hash, d.pending_rev,
                d.pending_body, v.version, v.body, v.body_hash, v.reason, v.restored_from, v.author, v.created_at
            from eval_definition d join eval_definition_version v on v.definition_id = d.id and v.version = d.current_version
            %s
            order by d.bundle_key, d.kind, d.position, d.id
            """.formatted(where)).params(params).query((row, index) -> stored(row)).list());
    }


    private static StoredDefinition stored(ResultSet row) throws SQLException {
        String waiting = EvalColumns.json(row, "pending_body");
        BundleFile.Entry pending = waiting == null ? null
            : new BundleFile.Entry(row.getString("question_key"), row.getInt("pending_rev"), DefinitionBody.read(waiting));
        EvalDefinition definition = new EvalDefinition(row.getLong("id"), DefinitionKind.valueOf(row.getString("kind")), row.getString("bundle_key"),
            row.getString("question_key"), row.getInt("position"), row.getInt("current_version"), row.getString("body_hash"),
            row.getInt("applied_rev"), row.getString("applied_hash"), row.getInt("pending_rev"),
            pending == null ? null : pending.body().hash());
        return new StoredDefinition(definition, version(row), pending);
    }


    /** 새 버전부터다. */
    public List<DefinitionVersion> findVersions(Long definitionId) {
        return database.query(jdbc -> jdbc.sql("""
            select v.version, v.body, v.reason, v.restored_from, v.author, v.created_at
            from eval_definition_version v where v.definition_id = :id order by v.version desc
            """).param("id", definitionId).query((row, index) -> version(row)).list());
    }


    private static DefinitionVersion version(ResultSet row) throws SQLException {
        String author = row.getString("author");
        return new DefinitionVersion(row.getInt("version"), DefinitionBody.read(EvalColumns.json(row, "body")),
            DefinitionReason.valueOf(row.getString("reason")), row.getObject("restored_from", Integer.class),
            author == null ? null : Long.valueOf(author), EvalColumns.instant(row, "created_at"));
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
            .query((row, index) -> storedBody(row, "current_version")).list());
    }


    /**
     * 글의 해시가 같은 문항의 버전들이다. 지난 버전도 들고, 같은 글로 되돌린 적이 있으면 앞 버전이 먼저다.
     *
     * @param hashes 찾을 해시. 비어 있으면 찾지 않는다
     */
    public List<StoredBody> findQuestionVersions(Collection<String> hashes) {
        if (hashes.isEmpty()) {
            return List.of();
        }
        return database.query(jdbc -> jdbc.sql("""
            select d.kind, d.bundle_key, d.question_key, v.version, v.body
            from eval_definition d join eval_definition_version v on v.definition_id = d.id
            where d.kind = 'QUESTION' and v.body_hash in (:hashes)
            order by d.id, v.version
            """).param("hashes", hashes).query((row, index) -> storedBody(row, "version")).list());
    }


    private static StoredBody storedBody(ResultSet row, String version) throws SQLException {
        return new StoredBody(DefinitionKind.valueOf(row.getString("kind")), row.getString("bundle_key"), row.getString("question_key"),
            row.getInt(version), DefinitionBody.read(EvalColumns.json(row, "body")));
    }


    /** 파일의 묶음이나 문항을 첫 버전으로 넣고 반영한 것으로 적는다. */
    public void insert(String bundle, BundleFile.Entry entry, int position, DefinitionReason reason) {
        markApplied(create(bundle, entry.question(), entry.body(), position, reason, null), entry);
    }


    /** 화면에서 더한 묶음이나 문항을 첫 버전으로 넣는다. 반영한 파일의 글은 없다. 같은 이름이 있으면 유일 제약이 막는다. */
    public void add(String bundle, String question, DefinitionBody body, int position, Long author) {
        create(bundle, question, body, position, DefinitionReason.EDIT, author);
    }


    private long create(String bundle, String question, DefinitionBody body, int position, DefinitionReason reason, Long author) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        DefinitionKind kind = question.isEmpty() ? DefinitionKind.BUNDLE : DefinitionKind.QUESTION;
        database.query(jdbc -> choice(jdbc.sql("""
            insert into eval_definition (kind, bundle_key, question_key, position, state, local_only, current_version)
            values (:kind, :bundle, :question, :position, :state, :localOnly, 1)
            """), body)
            .param("kind", kind.name())
            .param("bundle", bundle)
            .param("question", question)
            .param("position", position)
            .update(key, "id"));
        long id = key.getKeyAs(Number.class).longValue();
        insertVersion(id, 1, body, reason, null, author);
        return id;
    }


    /** 파일의 글로 새 버전을 만들고 반영한 것으로 적는다. */
    public void deploy(EvalDefinition definition, BundleFile.Entry entry) {
        if (!revise(definition, entry.body(), DefinitionReason.DEPLOY, null, null)) {
            // 읽은 뒤에 다른 서버가 고쳤다. 전체를 되돌리고 다음 접속에서 새 글로 다시 본다
            throw new IllegalStateException("eval definition changed while deploying: " + definition.id());
        }
        markApplied(definition.id(), entry);
    }


    /**
     * 읽은 버전이 아직 지금 것일 때만 이 글로 새 버전을 만든다.
     *
     * @param restoredFrom 되돌린 버전. 되돌리기가 아니면 null
     * @param author 고친 사용자의 번호. 배포가 고쳤으면 null
     * @return 그 사이 다른 버전이 생겼으면 거짓이고 아무것도 바꾸지 않는다
     */
    public boolean revise(EvalDefinition definition, DefinitionBody body, DefinitionReason reason, Integer restoredFrom, Long author) {
        int next = definition.currentVersion() + 1;
        int updated = database.query(jdbc -> choice(jdbc.sql("""
            update eval_definition set current_version = :next, state = :state, local_only = :localOnly
            where id = :id and current_version = :before
            """), body)
            .param("next", next)
            .param("id", definition.id())
            .param("before", definition.currentVersion())
            .update());
        if (updated != 1) {
            return false;
        }
        insertVersion(definition.id(), next, body, reason, restoredFrom, author);
        return true;
    }


    /** 글에서 뽑는 두 칸이다. */
    private static JdbcClient.StatementSpec choice(JdbcClient.StatementSpec sql, DefinitionBody body) {
        return sql.param("state", (body.flag("resting") ? DefinitionState.RESTING : DefinitionState.ACTIVE).name())
            .param("localOnly", body.flag("local"));
    }


    private void insertVersion(long id, int version, DefinitionBody body, DefinitionReason reason, Integer restoredFrom, Long author) {
        database.query(jdbc -> jdbc.sql("""
            insert into eval_definition_version (definition_id, version, body, body_hash, reason, restored_from, author, created_at)
            values (:id, :version, :body, :hash, :reason, :restoredFrom, :author, :createdAt)
            """)
            .param("id", id)
            .param("version", version)
            .param("body", body.json())
            .param("hash", body.hash())
            .param("reason", reason.name())
            .param("restoredFrom", restoredFrom)
            .param("author", author == null ? null : author.toString())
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
