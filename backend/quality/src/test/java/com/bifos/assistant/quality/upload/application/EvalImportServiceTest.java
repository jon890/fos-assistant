package com.bifos.assistant.quality.upload.application;

import static com.bifos.assistant.quality.upload.application.EvalImportSamples.NOW;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.READER;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.at;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.body;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.bytes;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.overview.application.EvalQuestionHistory;
import com.bifos.assistant.quality.overview.application.dto.EvalPreviousResult;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.synthetic.application.SyntheticOrders;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.quality.upload.application.dto.ImportedEval;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class EvalImportServiceTest {

    private static final Long GROUP = 1L;

    private final EvalDatabase database = EvalTestDatabase.connected();
    private final EvalRunStore store = new EvalRunStore(database, Clock.systemUTC());
    private final EvalDefinitionStore definitions = new EvalDefinitionStore(database, Clock.systemUTC());
    private final EvalImportService service = new EvalImportService(store, definitions);
    private final UUID key = UUID.randomUUID();


    @AfterEach
    void close() {
        database.destroy();
    }


    @Test
    @DisplayName("받은 결과는 LOCAL 로 남고 같은 문항의 회차가 1, 2 로 적힌다")
    void storesAsLocal() {
        ImportedEval imported = service.receive(GROUP, read(body(key)));

        QualityRun run = store.findByPublicId(imported.publicId()).orElseThrow();
        assertThat(imported.created()).isTrue();
        assertThat(run.source()).isEqualTo(EvalRunSource.LOCAL);
        assertThat(run.externalKey()).isEqualTo(key).isNotEqualTo(run.publicId());
        assertThat(run.commitSha()).isEqualTo("0123456789abcdef0123456789abcdef01234567");
        assertThat(run.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(run.evalResult().items()).hasSize(2);
        List<Integer> attempts = database.query(jdbc -> jdbc.sql("select attempt from eval_item order by id").query(Integer.class).list());
        assertThat(attempts).containsExactly(1, 2);
    }


    @Test
    @DisplayName("같은 결과를 다시 올리면 새 줄을 만들지 않고 앞 줄을 준다")
    void sameResultTwice() {
        ImportedEval first = service.receive(GROUP, read(body(key)));

        assertThat(service.receive(GROUP, read(body(key)))).isEqualTo(new ImportedEval(first.publicId(), false));
        assertThat(store.findRecent(GROUP, QualityRunKind.EVAL, 10)).hasSize(1);
    }


    @Test
    @DisplayName("돌린 글의 해시로 같은 묶음의 버전을 찾아 적고, 없는 글과 다른 묶음의 글은 비워 둔다")
    void findsDefinitionVersion() {
        BundleFile.Entry first = entry("a", 1, "처음");
        BundleFile.Entry second = entry("a", 2, "고침");
        deploy("demo", first, second);
        deploy("other", entry("b", 1, "다른 묶음"));

        assertThat(versions(first, second)).containsExactly(1, 2);
        assertThat(versions(entry("a", 3, "고치는 중"), entry("b", 1, "다른 묶음"))).containsExactly(null, null);
    }


    @Test
    @DisplayName("같은 묶음의 글이어도 다른 문항의 것이면 버전을 비워 둔다")
    void rejectsHashOfOtherQuestion() {
        BundleFile.Entry own = entry("a", 1, "처음");
        BundleFile.Entry other = entry("b", 1, "다른 문항");
        deploy("demo", own);
        deploy("demo", other);

        assertThat(versions(own, other)).containsExactly(1, null);
    }


    @Test
    @DisplayName("판매처마다 펼친 문항은 펼치기 전 글의 버전을 적고, 그 글에서 나오지 않는 문항은 비워 둔다")
    void findsVersionOfExpandedQuestion() {
        BundleFile.Entry template = new BundleFile.Entry("{store}", 1,
            DefinitionBody.read("{\"id\": \"{store}\", \"setup\": {\"syntheticStore\": \"{store}\"}}"));
        deploy("demo", template);
        String expanded = SyntheticOrders.fixtures().getFirst().get("{store}");
        ObjectNode body = withDefinitions(body(key), template, template);
        item(body, 0).put("question", expanded);
        item(body, 1).put("attempt", 1);

        UUID publicId = service.receive(GROUP, read(body)).publicId();

        assertThat(store.findByPublicId(publicId).orElseThrow().evalResult().items()).extracting(ItemResult::definitionVersion).containsExactly(1, null);
    }


    @Test
    @DisplayName("같은 글로 되돌린 문항은 나중 버전으로 적는다")
    void prefersLatestVersion() {
        BundleFile.Entry first = entry("a", 1, "처음");
        deploy("demo", first, entry("a", 2, "고침"), entry("a", 3, "처음"));

        assertThat(versions(first, first)).containsExactly(3, 3);
    }


    @Test
    @DisplayName("버전을 모르던 글이 나중에 배포돼도 다시 올린 결과는 같은 결과이고 지난 줄의 버전은 비어 있다")
    void sameResultAfterDeploy() {
        BundleFile.Entry draft = entry("a", 1, "고치는 중");
        ObjectNode body = withDefinitions(body(key), draft, draft);
        ImportedEval first = service.receive(GROUP, read(body));
        deploy("demo", draft);

        assertThat(service.receive(GROUP, read(body))).isEqualTo(new ImportedEval(first.publicId(), false));
        assertThat(store.findByPublicId(first.publicId()).orElseThrow().evalResult().items()).extracting(ItemResult::definitionVersion).containsOnlyNulls();
    }


    @Test
    @DisplayName("같은 번호로 내용이 다르거나 다른 그룹이 올린 결과는 409 이고 앞 줄이 그대로다")
    void sameKeyOtherContent() {
        ImportedEval first = service.receive(GROUP, read(body(key)));
        ObjectNode other = body(key);
        item(other, 0).put("elapsedMs", 999);

        assertConflict(GROUP, read(other));
        assertConflict(2L, read(body(key)));

        assertThat(store.findByKey(EvalRunSource.LOCAL, key).orElseThrow().publicId()).isEqualTo(first.publicId());
        assertThat(store.findRecent(2L, QualityRunKind.EVAL, 10)).isEmpty();
    }


    @Test
    @DisplayName("비우기와 응답 시간, 첫 실행의 시각을 찾는 읽기에는 올린 결과가 나오지 않는다")
    void operationsReadsSkipLocal() {
        service.receive(GROUP, read(body(key)));

        assertThat(store.findEnded(QualityRunKind.EVAL)).isEmpty();
        assertThat(store.findStartedBefore(QualityRunKind.EVAL, QualityRunStatus.FAILED, EvalImportSamples.NOW)).isEmpty();
        assertThat(store.findRecentOperations(GROUP, QualityRunKind.EVAL, 10)).isEmpty();
        assertThat(store.firstStartedAt()).isEmpty();
    }


    @Test
    @DisplayName("지난번 결과는 올린 순서가 아니라 시작한 순서로 찾고, 운영 결과와는 견주지 않는다")
    void comparesInStartedOrder() {
        Instant first = NOW.minusSeconds(3600);
        QualityRun operations = QualityRun.startEval(GROUP, QualityRunTrigger.ADMIN, 2, read(body(key)).result(), first.plusSeconds(900));
        operations.finish(QualityRunStatus.FAILED, first.plusSeconds(960));
        store.save(operations);
        UUID b = service.receive(GROUP, read(at(first.plusSeconds(600)))).publicId();
        UUID a = service.receive(GROUP, read(at(first))).publicId();
        UUID c = service.receive(GROUP, read(at(first.plusSeconds(1200)))).publicId();

        assertThat(previous(a)).isNull();
        assertThat(previous(b)).isEqualTo(a);
        assertThat(previous(c)).isEqualTo(b);
        assertThat(previous(operations.publicId())).isNull();
    }


    /** 두 문항이 이 글로 돌았다고 올린 결과에 적힌 버전이다. */
    private List<Integer> versions(BundleFile.Entry first, BundleFile.Entry second) {
        UUID publicId = service.receive(GROUP, read(withDefinitions(body(UUID.randomUUID()), first, second))).publicId();
        return store.findByPublicId(publicId).orElseThrow().evalResult().items().stream().map(ItemResult::definitionVersion).toList();
    }


    private static ObjectNode withDefinitions(ObjectNode body, BundleFile.Entry... entries) {
        for (int index = 0; index < entries.length; index++) {
            item(body, index).putObject("definition").put("rev", entries[index].rev()).put("hash", entries[index].body().hash());
        }
        return body;
    }


    /** 한 문항의 글을 차례로 배포한다. */
    private void deploy(String bundle, BundleFile.Entry first, BundleFile.Entry... next) {
        definitions.insert(bundle, first, 0, DefinitionReason.SEED);
        for (BundleFile.Entry entry : next) {
            definitions.deploy(definitions.findAll(bundle).getFirst(), entry);
        }
    }


    private static BundleFile.Entry entry(String question, int rev, String text) {
        return new BundleFile.Entry(question, rev, DefinitionBody.read("{\"id\": \"" + question + "\", \"text\": \"" + text + "\"}"));
    }


    private UUID previous(UUID publicId) {
        EvalQuestionHistory history = new EvalQuestionHistory(store, mock(EvalBundles.class), Clock.fixed(NOW, ZoneOffset.UTC));
        EvalPreviousResult found = history.comparison(new CurrentUser(2L, "admin@example.com", "관리자", GROUP, UserRole.ADMIN), publicId)
            .items().getFirst().previous();
        return found == null ? null : found.runPublicId();
    }


    private void assertConflict(Long groupId, EvalImport received) {
        assertThatThrownBy(() -> service.receive(groupId, received))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_EVAL_IMPORT_CONFLICT));
    }


    private static EvalImport read(ObjectNode body) {
        return READER.read(bytes(body));
    }
}
