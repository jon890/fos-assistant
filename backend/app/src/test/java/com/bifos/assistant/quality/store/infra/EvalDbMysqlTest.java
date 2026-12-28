package com.bifos.assistant.quality.store.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionDetail;
import com.bifos.assistant.quality.question.application.service.EvalDefinitionDeploy;
import com.bifos.assistant.quality.question.application.service.EvalDefinitionEditor;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.application.dto.GivenDefinition;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.store.config.EvalDbProperties;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.upload.application.EvalImportReader;
import com.bifos.assistant.quality.upload.application.EvalImportService;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.quality.upload.application.dto.ImportedEval;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.testsupport.MysqlTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 실제 MySQL 에 비서 DB 와 평가 DB 를 함께 띄워 표가 섞이지 않고 평가를 적고 읽는지 본다. */
@BackendIntegrationTest
@MysqlIntegrationTest
class EvalDbMysqlTest {

    private static final Instant NOW = Instant.parse("2026-12-11T06:00:00.123456Z");
    private static final String TABLES = "select table_name from information_schema.tables where table_schema = database()";

    private static final CurrentUser EDITOR = new CurrentUser(7L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);

    @Autowired
    EvalDatabase database;

    @Autowired
    EvalDefinitionEditor editor;

    @Autowired
    EvalRunStore runs;

    @Autowired
    EvalDefinitionStore definitions;

    @Autowired
    EvalDefinitionDeploy deploy;

    @Autowired
    EvalBundles bundles;

    @Autowired
    JdbcTemplate assistant;

    @Autowired
    EvalImportReader reader;

    @Autowired
    EvalImportService imports;


    @Test
    @DisplayName("비서 DB 와 평가 DB 를 함께 띄우면 평가 표는 평가 DB 에만 있고, 평가를 적고 고쳐 읽은 값이 적은 그대로다")
    void keepsEvalInItsOwnDatabase() {
        List<String> evalTables = database.query(jdbc -> jdbc.sql(TABLES).query(String.class).list());
        assertThat(evalTables).contains("eval_run", "eval_item", "eval_definition", "eval_definition_version").doesNotContain("app_user", "quality_model_call");
        assertThat(assistant.queryForList(TABLES, String.class)).contains("app_user", "quality_model_call")
            .doesNotContain("eval_run", "eval_item", "quality_run");
        writesAndReads(runs);
    }


    @Test
    @DisplayName("DROP 권한이 없는 계정으로도 평가 DB 의 마이그레이션이 돌고 평가를 적고 읽는다")
    void migratesWithoutDropPrivilege() throws SQLException {
        MysqlTestDatabase separate = MysqlTestDatabase.create();
        String user = "eval_" + UUID.randomUUID().toString().substring(0, 8);
        String password = UUID.randomUUID().toString();
        String name = separate.url().replaceFirst(".*/", "");
        try (Connection connection = DriverManager.getConnection(separate.url(), separate.username(), separate.password());
            Statement statement = connection.createStatement()) {
            statement.execute("CREATE USER '" + user + "'@'%' IDENTIFIED BY '" + password + "'");
            statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON " + name + ".* TO '" + user + "'@'%'");
        }
        EvalDatabase restricted = new EvalDatabase(new EvalDbProperties(separate.url(), user, password, Duration.ofSeconds(10), Duration.ofSeconds(5)));
        try {
            restricted.connect(() -> {
            });
            writesAndReads(new EvalRunStore(restricted, Clock.systemUTC()));
        } finally {
            restricted.destroy();
        }
    }


    @Test
    @DisplayName("올린 결과를 다시 보내면 앞 줄을 주고, 같은 번호로 내용이 다르면 거절한다")
    void receivesLocalResultOnce() {
        UUID key = UUID.randomUUID();
        ImportedEval first = imports.receive(1L, imported(key, 1000));

        assertThat(first.created()).isTrue();
        assertThat(imports.receive(1L, imported(key, 1000))).isEqualTo(new ImportedEval(first.publicId(), false));
        assertThatThrownBy(() -> imports.receive(1L, imported(key, 1001)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_EVAL_IMPORT_CONFLICT));
        assertThat(runs.findRecent(1L, QualityRunKind.EVAL, 10)).extracting(QualityRun::publicId).containsExactly(first.publicId());
    }


    /** MySQL 이 담지 못하는 나노초와 비용, 차례가 든 결과다. */
    private EvalImport imported(UUID key, long elapsedMs) {
        return reader.read("""
            {"externalKey": "%s", "startedAt": "2026-12-11T06:00:00.123456789Z", "finishedAt": "2026-12-11T06:01:00.987654321Z", "tier": "MEDIUM",
             "items": [{"bundle": "b", "question": "q", "attempt": 1, "status": "PASSED", "startedAt": "2026-12-11T06:00:01.123456789Z", "elapsedMs": %d,
               "usage": {"executions": 1, "toolCalls": 0, "inputTokens": 10, "outputTokens": 1, "costMicros": 5, "currency": "USD",
                 "served": [{"provider": "p", "model": "m"}], "errorCodes": []},
               "turns": [{"index": 1, "startedAt": "2026-12-11T06:00:01.123456789Z", "elapsedMs": 900, "state": "DONE", "step": "JUDGE"}]}]}
            """.formatted(key, elapsedMs).getBytes(StandardCharsets.UTF_8));
    }


    @Test
    @DisplayName("뜨면서 배포한 문항을 평가 DB 에 채우고, 다시 반영하면 MySQL 이 JSON 의 모양을 바꿨어도 아무 줄도 바뀌지 않는다")
    void deploysDefinitionsOnce() {
        List<EvalDefinition> before = definitions.findAll();
        assertThat(before).isNotEmpty().allSatisfy(each -> assertThat(each.edited()).isFalse());
        assertThat(bundles.all()).isNotEmpty();

        deploy.apply();
        assertThat(definitions.findAll()).isEqualTo(before);
        String bundle = bundles.all().getFirst().id();
        assertThat(bundles.find(bundle)).isPresent();
        assertThat(bundles.find(bundle.toUpperCase(Locale.ROOT))).as("MySQL 이 대소문자를 가리지 않아도 같은 묶음을 두 이름으로 고르지 않는다").isEmpty();

        EvalDefinition question = before.stream().filter(each -> !each.question().isEmpty()).findFirst().orElseThrow();
        assertThat(definitions.findQuestionVersions(List.of(question.currentHash())))
            .as("MySQL 이 바꾼 JSON 에서 읽어도 같은 해시다").singleElement().satisfies(found -> {
                assertThat(found.question()).isEqualTo(question.question());
                assertThat(found.version()).isEqualTo(question.currentVersion());
                assertThat(found.body().hash()).isEqualTo(question.currentHash());
            });

        EvalDefinition first = before.getFirst();
        BundleFile.Entry held = new BundleFile.Entry(first.question(), first.appliedRev() + 1, DefinitionBody.read("{\"b\":1.0,\"a\":[0.10]}"));
        try {
            definitions.hold(first.id(), held);
            assertThat(definitions.findAll().getFirst().pendingHash()).as("기다리는 글도 같은 해시로 읽는다").isEqualTo(held.body().hash());
        } finally {
            database.query(jdbc -> jdbc.sql("update eval_definition set pending_body = null, pending_rev = null where id = :id").param("id", first.id()).update());
        }
    }


    @Test
    @DisplayName("두 관리자가 같은 버전에서 거의 함께 저장하거나 같은 문항을 함께 더하면 하나만 저장되고 나머지는 409 다")
    void savesOnlyOneOfConcurrentEdits() throws Exception {
        String bundle = "concurrent-edit";
        try {
            editor.add(EDITOR, DefinitionKind.BUNDLE, bundle, given("{\"id\":\"" + bundle + "\",\"title\":\"함께 고치기\"}"));
            assertThat(together(turn -> editor.add(EDITOR, DefinitionKind.QUESTION, bundle, question("더함 " + turn))))
                .containsExactlyInAnyOrder("SAVED", "EVAL_DEFINITION_CHANGED", "EVAL_DEFINITION_CHANGED", "EVAL_DEFINITION_CHANGED");

            assertThat(together(turn -> editor.save(EDITOR, bundle, "q", 1, question("고침 " + turn))))
                .containsExactlyInAnyOrder("SAVED", "EVAL_DEFINITION_CHANGED", "EVAL_DEFINITION_CHANGED", "EVAL_DEFINITION_CHANGED");

            EvalDefinitionDetail saved = editor.get(bundle, "q");
            assertThat(saved.definition().version()).isEqualTo(2);
            assertThat(saved.versions()).extracting(EvalDefinitionDetail.Version::version).containsExactly(2, 1);
            assertThat(saved.body()).isEqualTo(saved.versions().getFirst().body());

            // 읽은 뒤 잠그기 전에 배포가 고친 것과 같다
            EvalDefinition stale = definitions.findAll(bundle).getLast();
            editor.save(EDITOR, bundle, "q", 2, question("먼저"));
            assertThat(definitions.revise(stale, question("늦음").body(), DefinitionReason.EDIT, null, 7L)).isFalse();
            assertThat(editor.get(bundle, "q").versions()).hasSize(3);
        } finally {
            forget(bundle);
        }
    }


    @Test
    @DisplayName("MySQL 이 JSON 의 모양을 바꿔도 같은 글을 저장하면 버전이 늘지 않고, 되돌린 글로 새 버전이 생긴다")
    void restoresStoredBody() {
        String bundle = "restore-stored";
        try {
            editor.add(EDITOR, DefinitionKind.BUNDLE, bundle, given("""
                {"title":"되돌리기","id":"restore-stored","pass":{"type":"ratio","ratio":0.50}}
                """));
            editor.add(EDITOR, DefinitionKind.QUESTION, bundle, question("처음"));
            assertThat(editor.save(EDITOR, bundle, "_bundle", 1, new GivenDefinition(editor.get(bundle, "_bundle").body())).versions()).hasSize(1);

            editor.save(EDITOR, bundle, "q", 1, question("고침"));
            EvalDefinitionDetail restored = editor.restore(EDITOR, bundle, "q", 2, 1);

            assertThat(restored.versions()).extracting(EvalDefinitionDetail.Version::reason, EvalDefinitionDetail.Version::restoredFrom)
                .containsExactly(tuple(DefinitionReason.RESTORE, 1), tuple(DefinitionReason.EDIT, null), tuple(DefinitionReason.EDIT, null));
            assertThat(bundles.find(bundle).orElseThrow().questions().getFirst().turns().getFirst().text()).isEqualTo("처음");
        } finally {
            forget(bundle);
        }
    }


    /** 네 요청을 함께 보내고 저장했으면 {@code SAVED}, 거절됐으면 그 코드를 모은다. */
    private static List<String> together(IntConsumer request) throws Exception {
        CyclicBarrier start = new CyclicBarrier(4);
        try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
            List<Future<String>> outcomes = IntStream.range(0, 4).mapToObj(turn -> threads.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    request.accept(turn);
                    return "SAVED";
                } catch (ApiException ex) {
                    return ex.code().name();
                }
            })).toList();
            List<String> codes = new ArrayList<>();
            for (Future<String> outcome : outcomes) {
                codes.add(outcome.get(30, TimeUnit.SECONDS));
            }
            return codes;
        }
    }


    private static GivenDefinition given(String json) {
        return new GivenDefinition(DefinitionBody.read(json));
    }


    private static GivenDefinition question(String text) {
        return given("{\"turns\":[{\"text\":\"%s\"}],\"tag\":\"갈래\",\"id\":\"q\",\"expect\":{\"includes\":[\"답\"]}}".formatted(text));
    }


    private void forget(String bundle) {
        database.query(jdbc -> jdbc.sql("""
            delete v from eval_definition_version v join eval_definition d on d.id = v.definition_id where d.bundle_key = :bundle
            """).param("bundle", bundle).update());
        database.query(jdbc -> jdbc.sql("delete from eval_definition where bundle_key = :bundle").param("bundle", bundle).update());
    }


    private static void writesAndReads(EvalRunStore store) {
        QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), NOW);
        run.recordEval(run.evalResult().withItem(item(EvalItemStatus.RUNNING)));
        run.occupySlot();
        store.save(run);
        run.recordEval(run.evalResult().withItem(item(EvalItemStatus.PASSED)));
        run.finish(QualityRunStatus.PASSED, NOW.plusSeconds(3));
        run.releaseSlot();
        store.save(run);

        assertThat(store.findByPublicId(run.publicId()).orElseThrow()).usingRecursiveComparison().isEqualTo(run);
        assertThat(store.firstStartedAt()).isPresent();
        assertThat(store.countRunning()).isZero();
    }


    private static ItemResult item(EvalItemStatus status) {
        return new ItemResult("b", "q", status, null, List.of(), 0, NOW, null, null, List.of(), false);
    }
}
