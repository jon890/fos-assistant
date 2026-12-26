package com.bifos.assistant.quality.store.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.store.config.EvalDbProperties;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.testsupport.MysqlTestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 실제 MySQL 에 비서 DB 와 평가 DB 를 함께 띄워 표가 섞이지 않는지 본다. */
@BackendIntegrationTest
@MysqlIntegrationTest
class EvalDbMysqlTest {

    private static final String TABLES = "select table_name from information_schema.tables where table_schema = database()";

    @Autowired
    EvalDatabase database;

    @Autowired
    JdbcTemplate assistant;


    @Test
    @DisplayName("비서 DB 와 평가 DB 를 함께 띄우면 평가 표는 평가 DB 에만 있다")
    void keepsEvalInItsOwnDatabase() {
        List<String> evalTables = database.query(jdbc -> jdbc.sql(TABLES).query(String.class).list());
        assertThat(evalTables).contains("eval_run", "eval_item").doesNotContain("app_user", "quality_model_call");
        assertThat(assistant.queryForList(TABLES, String.class)).contains("app_user", "quality_model_call")
            .doesNotContain("eval_run", "eval_item");
    }


    @Test
    @DisplayName("DROP 권한이 없는 계정으로도 평가 DB 의 마이그레이션이 돈다")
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
            assertThat(restricted.<Integer>query(jdbc -> jdbc.sql("select count(*) from eval_run").query(Integer.class).single())).isZero();
        } finally {
            restricted.destroy();
        }
    }
}
