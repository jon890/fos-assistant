package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionChanges;
import com.bifos.assistant.instruction.application.InstructionCheck;
import com.bifos.assistant.instruction.application.InstructionCopies;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.config.InstructionConfig;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.infra.InstructionColumns;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.server.WebServer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.TaskScheduler;

/** 지시문만 확인하고 끝나는 실행을 서버와 같은 DB 에 실제로 띄워 종료 코드와 뜬 빈, DB 를 본다. */
@BackendIntegrationTest
class InstructionCheckApplicationTest {

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;


    @Test
    @MysqlCase(MysqlCase.Reason.QUERY_OUTSIDE_REPOSITORY)
    @DisplayName("맞는 글이 있으면 0, 글이 빠졌으면 2 로 끝나고 DB 의 줄은 그대로다")
    void reportsResultAsExitCode() throws SQLException {
        String before = rows();

        assertThat(check()).isEqualTo(InstructionCheckApplication.PASSED);
        assertThat(rows()).isEqualTo(before);

        jdbc.update("DELETE FROM memory WHERE document_key = ?", InstructionCatalog.CONNECTED_FACTS.id().documentKey());
        before = rows();

        assertThat(check()).isEqualTo(InstructionCheckApplication.FAILED);
        assertThat(rows()).isEqualTo(before);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.QUERY_OUTSIDE_REPOSITORY)
    @DisplayName("지시문이 한 줄도 없으면 사본으로 채울 수 있는지만 보고 0 으로 끝나며 채우지 않는다")
    void doesNotSeed() throws SQLException {
        InstructionTestSupport.clear(jdbc);

        assertThat(check()).isEqualTo(InstructionCheckApplication.PASSED);

        assertThat(rows()).isEmpty();
    }


    @Test
    @DisplayName("표나 칸이 아직 없는 DB 는 0 으로 끝나고 마이그레이션이 돌지 않아 표가 생기지 않는다")
    void passesBeforeFirstMigration() {
        String url = "jdbc:h2:mem:instruction-check-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        JdbcTemplate empty = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String tables = "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = SCHEMA()";

        assertThat(check(url, "sa", "")).isEqualTo(InstructionCheckApplication.PASSED);
        assertThat(empty.queryForObject(tables, Integer.class)).isZero();

        empty.execute("CREATE TABLE memory (id BIGINT, document_key VARCHAR(128), revision INT, content TEXT)");
        assertThat(check(url, "sa", "")).isEqualTo(InstructionCheckApplication.PASSED);
        assertThat(empty.queryForObject(tables, Integer.class)).isEqualTo(1);
    }


    @Test
    @DisplayName("DB 에 붙지 못하면 확인에 걸린 것과 다른 1 로 끝난다")
    void separatesUnreachableDatabase() {
        assertThat(check("jdbc:h2:mem:absent-" + UUID.randomUUID() + ";IFEXISTS=TRUE", "sa", "")).isEqualTo(InstructionCheckApplication.NOT_CHECKED);
    }


    @Test
    @DisplayName("확인에 쓰는 빈만 뜨고 웹 서버, 마이그레이션, 예약 작업은 없으며 연결은 읽기 전용이다")
    void startsNothingElse() throws SQLException {
        HikariDataSource shared = dataSource.unwrap(HikariDataSource.class);
        try (ConfigurableApplicationContext context = InstructionCheckApplication.start(args(shared.getJdbcUrl(), shared.getUsername(), shared.getPassword()))) {
            Set<Class<?>> ours = Arrays.stream(context.getBeanDefinitionNames())
                .map(context::getType)
                .filter(type -> type != null && type.getName().startsWith("com.bifos.assistant."))
                .map(type -> type.getName().contains("$$") ? type.getSuperclass() : type)
                .collect(Collectors.toSet());

            assertThat(ours).containsExactlyInAnyOrder(InstructionCheckApplication.class, InstructionConfig.class, InstructionCatalog.class, InstructionCopies.class,
                InstructionChanges.class, InstructionColumns.class, InstructionRepository.class, InstructionCheck.class);
            assertThat(context.getBeansOfType(WebServer.class)).isEmpty();
            assertThat(context.getBeansOfType(Flyway.class)).isEmpty();
            assertThat(context.getBeansOfType(TaskScheduler.class)).isEmpty();
            assertThat(context.getBean(HikariDataSource.class).isReadOnly()).isTrue();
            assertThat(context.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("none");
        }
    }


    @Test
    @DisplayName("정한 인자가 있을 때만 서버 대신 확인한다")
    void requiresOption() {
        assertThat(InstructionCheckApplication.requested()).isFalse();
        assertThat(InstructionCheckApplication.requested("--server.port=0")).isFalse();
        assertThat(InstructionCheckApplication.requested("--check-instructions")).isTrue();
    }


    private int check() throws SQLException {
        HikariDataSource shared = dataSource.unwrap(HikariDataSource.class);
        return check(shared.getJdbcUrl(), shared.getUsername(), shared.getPassword());
    }


    private static int check(String url, String username, String password) {
        return InstructionCheckApplication.run(args(url, username, password));
    }


    private static String[] args(String url, String username, String password) {
        return new String[] {InstructionCheckApplication.OPTION, "--spring.profiles.active=test", "--spring.datasource.url=" + url,
            "--spring.datasource.username=" + username, "--spring.datasource.password=" + password, "--spring.datasource.driver-class-name=" + driver(url)};
    }


    private static String driver(String url) {
        return url.startsWith("jdbc:h2:") ? "org.h2.Driver" : "com.mysql.cj.jdbc.Driver";
    }


    /** 지시문의 줄과 이력 전부다. */
    private String rows() {
        return String.join("\n", jdbc.queryForList("SELECT CONCAT(document_key, ' ', revision, ' ', updated_at, ' ', content) FROM memory WHERE collection = 'instructions' ORDER BY id", String.class))
            + String.join("\n", jdbc.queryForList("SELECT CONCAT(memory_id, ' ', revision) FROM memory_revision WHERE collection = 'instructions' ORDER BY memory_id, revision", String.class));
    }
}
