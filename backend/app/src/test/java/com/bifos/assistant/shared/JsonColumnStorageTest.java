package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.crypto.domain.entity.ServerSecret;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 변환기로 남긴 칸(서버 비밀값의 부가 값, 승인 본문, 품질 결과)이 이미 저장된 글을 바꾸지 않고, 같은 값이면 UPDATE 를 내지 않는지 실제 저장으로 확인한다. */
@BackendIntegrationTest
@Transactional
class JsonColumnStorageTest {

    private static final Instant NOW = Instant.parse("2030-01-02T03:04:05Z");
    private static final String ARGS = "{ \"b\" : 1.50,  \"a\":\"안녕\" }";

    @Autowired
    EntityManager entityManager;
    @Autowired
    JdbcTemplate jdbc;

    private Statistics statistics;
    private boolean enabledBefore;
    private JpaAuditingEntityFixtures.Fixture fixture;


    @BeforeEach
    void setUp() {
        statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        enabledBefore = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        fixture = JpaAuditingEntityFixtures.persistAll(entityManager);
        entityManager.flush();
    }


    @AfterEach
    void tearDown() {
        statistics.setStatisticsEnabled(enabledBefore);
    }


    @Test
    @DisplayName("저장된 글을 읽기만 하면 모르는 칸이 있거나 깨졌어도 UPDATE 가 없고 글이 그대로다")
    void readingDoesNotUpdate() {
        String secret = row(ServerSecret.class).name();
        Long quality = row(QualityRun.class).id();
        Long action = row(ConnectorActionExecution.class).actionId();
        for (List<String> texts : List.of(
            List.of("{\"clientId\":\"demo\",\"later\":1}", ARGS),
            List.of("{", "{"))) {
            jdbc.update("UPDATE server_secret SET meta_json = ? WHERE name = ?", texts.get(0), secret);
            jdbc.update("UPDATE connector_action SET args_json = ? WHERE id = ?", texts.get(1), action);
            jdbc.update("UPDATE connector_action_execution SET execution_args_json = ? WHERE action_id = ?", texts.get(1), action);
            entityManager.clear();

            long updates = updatesWhile(() -> {
                entityManager.find(ServerSecret.class, secret);
                entityManager.find(ConnectorAction.class, action);
                entityManager.find(ConnectorActionExecution.class, action);
                entityManager.find(QualityRun.class, quality);
            });

            assertThat(updates).isZero();
            assertThat(text("SELECT meta_json FROM server_secret WHERE name = ?", secret)).isEqualTo(texts.get(0));
            assertThat(text("SELECT args_json FROM connector_action WHERE id = ?", action)).isEqualTo(texts.get(1));
            assertThat(text("SELECT execution_args_json FROM connector_action_execution WHERE action_id = ?", action)).isEqualTo(texts.get(1));
        }
    }


    @Test
    @DisplayName("다른 칸을 고쳐 저장해도 승인 인자와 품질 결과의 저장된 글은 그대로다")
    void otherChangesKeepStoredText() {
        Long action = row(ConnectorActionExecution.class).actionId();
        Long quality = row(QualityRun.class).id();
        jdbc.update("UPDATE connector_action SET args_json = ? WHERE id = ?", ARGS, action);
        jdbc.update("UPDATE quality_run SET result_json = ? FORMAT JSON WHERE id = ?", "[{\"later\":1}]", quality);
        entityManager.clear();

        long updates = updatesWhile(() -> {
            entityManager.find(ConnectorAction.class, action).sealResult("changed", null);
            entityManager.find(QualityRun.class, quality).finish(QualityRunStatus.PASSED, NOW);
        });

        assertThat(updates).isEqualTo(2);
        assertThat(text("SELECT args_json FROM connector_action WHERE id = ?", action)).isEqualTo(ARGS);
        assertThat(text("SELECT result_json FROM quality_run WHERE id = ?", quality)).isEqualTo("[{\"later\":1}]");
    }


    @Test
    @DisplayName("같은 값을 다시 적으면 UPDATE 가 없고 다른 값을 적으면 UPDATE 가 난다")
    void equalValueDoesNotUpdate() {
        String secret = row(ServerSecret.class).name();
        Long action = row(ConnectorActionExecution.class).actionId();
        QualityRun eval = QualityRun.startEval(fixture.user().groupId(), QualityRunTrigger.PIPELINE, fixture.user().id(), 1,
            EvalResult.started("HIGH", List.of("demo")), NOW);
        entityManager.persist(eval);
        entityManager.flush();
        jdbc.update("UPDATE server_secret SET meta_json = ? WHERE name = ?", "{\"appSlug\":\"app\",\"clientId\":\"demo\"}", secret);
        jdbc.update("UPDATE connector_action SET args_json = ? WHERE id = ?", ARGS, action);
        entityManager.clear();

        assertThat(updatesWhile(() -> write(secret, action, eval.id(), "demo", ARGS, "HIGH"))).isZero();
        assertThat(updatesWhile(() -> write(secret, action, eval.id(), "other", ARGS + " ", "MEDIUM"))).isEqualTo(3);
        assertThat(text("SELECT args_json FROM connector_action WHERE id = ?", action)).isEqualTo(ARGS + " ");
    }


    @Test
    @DisplayName("결과를 적지 않은 평가 줄은 빈 결과로 읽는다")
    void readsMissingQualityResult() {
        QualityRun run = QualityRun.start(fixture.user().groupId(), QualityRunKind.EVAL, QualityRunTrigger.PIPELINE, fixture.user().id(), NOW);
        entityManager.persist(run);
        entityManager.flush();
        entityManager.clear();

        assertThat(text("SELECT result_json FROM quality_run WHERE id = ?", run.id())).isNull();
        assertThat(entityManager.find(QualityRun.class, run.id()).evalResult().items()).isEmpty();
    }


    private void write(String secret, Long action, Long eval, String clientId, String args, String tier) {
        ServerSecret row = entityManager.find(ServerSecret.class, secret);
        row.seal(row.kekId(), row.sealedValue(), row.prefix(), Map.of("clientId", clientId, "appSlug", "app"), row.updatedBy());
        entityManager.find(ConnectorAction.class, action).sealArgs(args, null);
        entityManager.find(QualityRun.class, eval).recordEval(EvalResult.started(tier, List.of("demo")));
    }


    private long updatesWhile(Runnable work) {
        long before = statistics.getEntityUpdateCount();
        work.run();
        entityManager.flush();
        return statistics.getEntityUpdateCount() - before;
    }


    private String text(String query, Object id) {
        return jdbc.queryForObject(query, String.class, id);
    }


    private <T> T row(Class<T> type) {
        return fixture.rows().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }
}
