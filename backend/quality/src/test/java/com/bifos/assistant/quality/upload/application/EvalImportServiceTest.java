package com.bifos.assistant.quality.upload.application;

import static com.bifos.assistant.quality.upload.application.EvalImportSamples.READER;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.body;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.bytes;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.quality.upload.application.dto.ImportedEval;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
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
    private final EvalImportService service = new EvalImportService(store);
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


    private void assertConflict(Long groupId, EvalImport received) {
        assertThatThrownBy(() -> service.receive(groupId, received))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_EVAL_IMPORT_CONFLICT));
    }


    private static EvalImport read(ObjectNode body) {
        return READER.read(bytes(body));
    }
}
