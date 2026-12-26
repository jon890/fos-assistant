// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// migration-test-prune: keep 지금 스키마와 운영 MySQL 설정의 차이를 본다. 버전은 늦게 들어온 낮은 버전을 흉내 내는 값이다
package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.testsupport.MysqlTestDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 운영과 같은 순서로 실제 MySQL 에서 기동한다. Flyway 가 처음부터 끝까지 마이그레이션하고 Hibernate 가 그 스키마를 검증한다.
 *
 * <p>다른 검사는 H2 에서 엔티티로 스키마를 만들어 이 길을 지나지 않는다. 문맥이 뜨면 두 단계가 모두 통과한 것이다.
 *
 * <p>공유 MySQL 컨텍스트도 JVM 마다 빈 DB 에서 Flyway 와 스키마 검증을 거쳐 뜨므로 같은 컨텍스트를 쓴다. 따로 띄우면 기동이 한 번
 * (CI 에서 35~88초) 더 든다. 이 클래스의 검사는 스키마만 보고 줄에 기대지 않으며, 빈 DB 가 필요한 검사는 DB 를 직접 만든다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
class MysqlMigrationTest {

    private static final String DEFAULT_COLLATION = "utf8mb4_0900_ai_ci";
    private static final String SERVER_COLLATION = "utf8mb4_unicode_ci";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Flyway flyway;


    @Test
    @DisplayName("모든 마이그레이션이 적용되고 남은 것이 없다")
    void appliesEveryMigration() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).isNotEmpty();
    }


    @Test
    @DisplayName("모든 애플리케이션 테이블과 컬럼에 COMMENT가 있다")
    void requiresCommentsOnEveryTableAndColumn() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history' AND TRIM(table_comment) = ''
                ORDER BY table_name
                """, String.class);
        List<String> columns = jdbc.queryForList("""
                SELECT CONCAT(table_name, '.', column_name) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'
                  AND TRIM(column_comment) = ''
                ORDER BY table_name, ordinal_position
                """, String.class);
        assertThat(tables).as("테이블 COMMENT 누락: 새 마이그레이션에서 COMMENT 를 달라").isEmpty();
        assertThat(columns).as("컬럼 COMMENT 누락: 새 마이그레이션에서 COMMENT 를 달라").isEmpty();
    }


    @Test
    @DisplayName("에이전트 표에서 폐기한 Java Flow 컬럼을 제거한다")
    void removesRetiredAgentFlowColumn() {
        // Hibernate validate는 남은 여분 컬럼을 거절하지 않으므로 DROP 결과를 직접 확인한다.
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'agent' AND column_name = 'flow'
                """, Long.class)).isZero();
    }


    @Test
    @DisplayName("예약 작업 표에서 작업마다 두던 시간대 컬럼을 제거한다")
    void removesTaskTimeZoneColumn() {
        // Hibernate validate는 남은 여분 컬럼을 거절하지 않으므로 DROP 결과를 직접 확인한다.
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'task' AND column_name = 'time_zone'
                """, Long.class)).isZero();
    }


    @Test
    @DisplayName("옛 커넥터 에이전트 컬럼과 연결의 제약을 제거하고 바인딩 제약은 유지한다")
    void removesLegacyConnectorColumnsAndConstraints() {
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(table_name, '.', column_name) FROM information_schema.columns
                WHERE table_schema = DATABASE()
                  AND ((table_name = 'agent' AND column_name IN ('connector_managed', 'connector_attachments'))
                    OR (table_name = 'connector_connection' AND column_name IN ('agent_id', 'restart_required', 'desired_enabled')))
                """, String.class)).isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT constraint_name FROM information_schema.table_constraints
                WHERE constraint_schema = DATABASE() AND table_name = 'connector_connection'
                  AND constraint_name IN ('fk_connector_connection_agent', 'uk_connector_connection_agent')
                """, String.class)).isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT constraint_name FROM information_schema.table_constraints
                WHERE constraint_schema = DATABASE() AND table_name = 'agent_connector_binding'
                  AND constraint_type = 'FOREIGN KEY'
                """, String.class)).containsExactlyInAnyOrder(
            "fk_agent_connector_binding_agent", "fk_agent_connector_binding_connection");
    }


    @Test
    @DisplayName("폐기한 서비스 토큰 표 둘과 에이전트마다 고른 기억 영역 표 둘, 하루 정리의 영역 칸을 제거하고 기억과 에이전트 토큰 표는 보존한다")
    void removesServiceTokenAndAgentMemoryTablesAndKeepsMemoryAndAgentTokens() {
        assertThat(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE()
                  AND table_name IN ('service_token', 'service_token_collection', 'agent_memory_collection', 'agent_memory_collection_change')
                """, String.class)).isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE()
                  AND table_name IN ('memory', 'memory_collection', 'agent_token')
                """, String.class)).containsExactlyInAnyOrder("memory", "agent_token");
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'proactive_check'
                  AND column_name IN ('target_collection', 'target_collections')
                """, String.class)).containsExactly("target_collections");
    }


    @Test
    @DisplayName("높은 시각 버전 적용 뒤 늦게 들어온 낮은 시각 버전도 실제 MySQL 에 적용한다")
    void appliesLateTimestampMigration(@TempDir Path directory) throws IOException, SQLException {
        assertThat(flyway.getConfiguration().isOutOfOrder()).isTrue();
        MysqlTestDatabase database = MysqlTestDatabase.create();
        Path later = directory.resolve("V20261007000002__later.sql");
        Path earlier = directory.resolve("V20261007000001__earlier.sql");
        try {
            Files.writeString(later, """
                    CREATE TABLE timestamp_later (id INT PRIMARY KEY)
                    ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
                    """);
            Flyway probe = Flyway.configure()
                .configuration(flyway.getConfiguration())
                .dataSource(database.url(), database.username(), database.password())
                // 기존 스키마 검사는 위의 실제 기동이 맡는다. 임시 버전은 미래의 main 버전과도 독립이다.
                .locations("filesystem:" + directory)
                .load();
            probe.migrate();
            assertThat(probe.info().current().getVersion().getVersion()).isEqualTo("20261007000002");

            // SQL 은 서로 독립이다. 두 번째 호출 때 낮은 버전이 처음 보이게 한다.
            Files.writeString(earlier, """
                    CREATE TABLE timestamp_earlier (id INT PRIMARY KEY)
                    ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
                    """);
            assertThat(probe.migrate().migrationsExecuted).isEqualTo(1);
            probe.validate();
            assertThat(probe.info().pending()).isEmpty();
            try (var connection = DriverManager.getConnection(database.url(), database.username(), database.password());
                var statement = connection.createStatement();
                var rows = statement.executeQuery("SELECT COUNT(*) FROM timestamp_earlier")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isZero();
            }
        } finally {
            Files.deleteIfExists(earlier);
            Files.deleteIfExists(later);
        }
    }


    @Test
    @DisplayName("옛 개인 사이트 요령을 지우는 파일이 실제 MySQL 에서도 주제 요령, 공용 파일, 제안, 다른 영역의 기억을 남긴다")
    void dropsOnlySiteTaskKnowledge() {
        SiteTaskKnowledgeDropCheck.verify(jdbc);
    }


    @Test
    @DisplayName("사이트마다 저장한 본인 정보를 지우는 파일이 실제 MySQL 에서도 로그인 줄과 끈 스위치를 남긴다")
    void dropsOnlySiteIdentities() {
        IdentityPerPersonCheck.verify(jdbc);
    }


    @Test
    @DisplayName("DB 로 옮긴 절의 그룹 설정 줄을 지우는 파일이 실제 MySQL 에서도 다른 줄을 남긴다")
    void dropsOnlyMovedInstructionSetting() {
        MovedInstructionSettingDropCheck.verify(jdbc);
    }


    @Test
    @DisplayName("모든 표와 문자열 칸의 정렬 규칙이 하나다")
    void keepsSingleCollation() {
        assertThat(jdbc.queryForObject("SELECT @@collation_server", String.class))
            .as("서버 기본 정렬 규칙이 운영과 다르면 이 검사가 마이그레이션을 확인하지 못한다")
            .isEqualTo(SERVER_COLLATION);

        List<String> columns = jdbc.queryForList("""
                SELECT CONCAT(table_name, '.', column_name) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND collation_name IS NOT NULL
                  AND table_name <> 'flyway_schema_history' AND collation_name <> ?
                ORDER BY table_name, ordinal_position
                """, String.class, DEFAULT_COLLATION);
        assertThat(columns).as("정렬 규칙이 %s 가 아닌 문자열 칸", DEFAULT_COLLATION).isEmpty();

        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history' AND table_collation <> ?
                ORDER BY table_name
                """, String.class, DEFAULT_COLLATION);
        assertThat(tables).as("정렬 규칙이 %s 가 아닌 표", DEFAULT_COLLATION).isEmpty();
    }
}
