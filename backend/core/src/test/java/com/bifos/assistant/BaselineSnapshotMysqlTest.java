package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.testsupport.MysqlTestDatabase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * 기준 스냅샷이 옛 마이그레이션 사슬과 같은 스키마와 공용 playbook 을 만들고, 운영 이력을 새로 시작하는 순서가 실제 MySQL 에서 도는지 본다.
 *
 * <p>DB 둘을 만든다. 운영 흉내 DB 는 옛 사슬을 기준 버전까지 돌린 뒤 이력 테이블 이름을 바꾸고, 옛 파일을 지운 뒤의 설정으로 다시 기동한다. 새 설치 DB 는
 * 스냅샷과 뒤 버전만으로 만든다. 두 DB 의 스키마 지문과 줄이 같아야 한다. 옛 사슬을 한 번만 돌려 CI 의 MySQL 검사 시간을 아낀다.
 *
 * <p>환경 변수 {@code BASELINE_SNAPSHOT_WRITE=1} 을 주면 스냅샷 파일을 다시 쓰고 나머지 비교를 이어 간다. 방법은
 * backend/docs/adr/ADR-20261216-migration-baseline.md 의 「스냅샷을 다시 만들기」 가 갖는다.
 */
@Tag("mysql")
class BaselineSnapshotMysqlTest {

    private static final String LEGACY_HISTORY = "flyway_schema_history_legacy";

    @TempDir
    private Path directory;


    @Test
    @DisplayName("옛 사슬로 올린 운영 흉내 DB 와 스냅샷으로 만든 새 설치 DB 의 스키마와 공용 playbook 이 같고 이력을 새로 시작할 수 있다")
    void matchesLegacyChainAndRestartsHistory() throws Exception {
        assertThat(BaselineSnapshot.laterJavaMigrations())
            .as("기준 버전보다 큰 Java 마이그레이션은 스냅샷 경로가 옮기지 못한다. SQL 로 쓰거나 스냅샷을 다시 만든다").isEmpty();
        String baseline = BaselineSnapshot.baselineVersion().getVersion();
        int later = BaselineSnapshot.laterMigrations().size();

        MysqlTestDatabase production = MysqlTestDatabase.create();
        try (Connection connection = connect(production)) {
            legacyChain(production).target(BaselineSnapshot.legacyTarget()).load().migrate();
            compareOrWriteSnapshot(connection);
            Path pinned = BaselineSnapshot.pinnedLocation(Files.createDirectory(directory.resolve("pinned")));

            renameHistory(connection);
            // 앞 이미지의 설정은 이력이 없는 DB 에서 옛 사슬을 다시 돌리지 않고 멈춘다.
            Flyway previous = legacyChain(production).baselineOnMigrate(BaselineFlywayBehaviorTest.applicationBaselineOnMigrate()).load();
            assertThatThrownBy(previous::migrate).isInstanceOf(FlywayException.class);
            assertThat(BaselineSnapshot.tables(connection)).doesNotContain(BaselineSnapshot.HISTORY);

            Flyway restarted = afterBaseline(production, pinned, baseline);
            assertThat(restarted.migrate().migrationsExecuted).isEqualTo(later);
            restarted.validate();
            assertThat(restarted.info().current().getVersion().getVersion())
                .isEqualTo(later == 0 ? baseline : BaselineSnapshot.version(BaselineSnapshot.laterMigrations().getLast()).getVersion());
            assertThat(new JdbcTemplate(new SingleConnectionDataSource(connection, true)).queryForList(
                "SELECT CONCAT(version, ' ', type) FROM " + BaselineSnapshot.HISTORY + " ORDER BY installed_rank LIMIT 1",
                String.class)).containsExactly(baseline + " BASELINE");

            // 새 이력이 생긴 뒤 앞 이미지로 되돌려도 옛 파일은 기준 아래라 돌지 않는다.
            assertThat(previous.migrate().migrationsExecuted).isZero();
            previous.validate();
            assertThat(previous.info().pending()).isEmpty();

            MysqlTestDatabase fresh = MysqlTestDatabase.create();
            try (Connection freshConnection = connect(fresh)) {
                Flyway installed = afterBaseline(fresh, pinned, baseline);
                assertThat(installed.migrate().migrationsExecuted).isEqualTo(2 + later);
                assertThat(installed.info().applied()).noneMatch(info -> info.getState() == MigrationState.BASELINE);

                assertSame("스키마 지문", BaselineSnapshot.fingerprint(freshConnection), BaselineSnapshot.fingerprint(connection));
                assertSame("기록 테이블을 뺀 줄", BaselineSnapshot.rows(freshConnection), BaselineSnapshot.rows(connection));
                assertThat(BaselineSnapshot.filledTables(freshConnection)).containsExactlyInAnyOrderElementsOf(BaselineSnapshot.DATA_TABLES);
                assertPlaybooksParse(freshConnection);
                // 스냅샷이 자동 번호를 적지 않았으므로 관리자 기능이 더하는 새 문서가 기존 번호와 겹치지 않는다.
                insertsAnotherMemory(freshConnection);
            }
        }
    }


    /** 옛 사슬을 기준 버전까지 돌린 DB 에서 스냅샷을 다시 그려 파일과 바이트까지 같은지 본다. 쓰기 모드면 파일을 고쳐 쓴다. */
    private static void compareOrWriteSnapshot(Connection connection) throws Exception {
        List<Path> files = BaselineSnapshot.snapshotFiles();
        String schema = BaselineSnapshot.renderSchema(connection);
        String data = BaselineSnapshot.renderData(connection);
        if ("1".equals(System.getenv("BASELINE_SNAPSHOT_WRITE"))) {
            BaselineSnapshot.write(files.get(0), schema);
            BaselineSnapshot.write(files.get(1), data);
        }
        assertThat(Files.readString(files.get(0), StandardCharsets.UTF_8))
            .as("스키마 스냅샷이 옛 사슬과 다르다. 옛 사슬을 고쳤다면 ADR 의 방법으로 다시 만든다").isEqualTo(schema);
        assertThat(Files.readString(files.get(1), StandardCharsets.UTF_8))
            .as("공용 playbook 스냅샷이 옛 사슬과 다르다. 옛 사슬을 고쳤다면 ADR 의 방법으로 다시 만든다").isEqualTo(data);
    }


    /** 다른 줄만 보여 준다. 지문 전체를 출력하면 차이를 찾기 어렵다. */
    private static void assertSame(String subject, List<String> fresh, List<String> production) {
        List<String> onlyFresh = fresh.stream().filter(line -> !production.contains(line)).toList();
        List<String> onlyProduction = production.stream().filter(line -> !fresh.contains(line)).toList();
        assertThat(onlyFresh).as(subject + ": 새 설치에만 있다").isEmpty();
        assertThat(onlyProduction).as(subject + ": 운영 흉내에만 있다").isEmpty();
        assertThat(fresh).as(subject + ": 순서").containsExactlyElementsOf(production);
    }


    private static void assertPlaybooksParse(Connection connection) {
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        Map<String, Map<String, String>> sites = new TreeMap<>();
        jdbc.query("""
            SELECT document_key, content FROM memory WHERE scope = 'SERVICE' AND collection = 'task-knowledge'
              AND status = 'ACCEPTED'
            """, (ResultSet row) -> {
            String key = row.getString(1);
            String content = row.getString(2);
            PlaybookFormat.validateContent(key, content);
            sites.computeIfAbsent(PlaybookFormat.siteOf(key), site -> new LinkedHashMap<>()).put(PlaybookFormat.pathOf(key), content);
        });
        assertThat(sites).isNotEmpty();
        sites.forEach(PlaybookFormat::parse);
    }


    private static void insertsAnotherMemory(Connection connection) throws SQLException {
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        long before = jdbc.queryForObject("SELECT MAX(id) FROM memory", Long.class);
        jdbc.update("""
            INSERT INTO memory (scope, collection, entry_type, document_key, status, title, content, retrieval, revision,
                created_at, updated_at)
            SELECT scope, collection, entry_type, 'baseline-probe--file--main', status, title, content, retrieval, 1,
                created_at, updated_at
            FROM memory WHERE id = ?
            """, before);
        assertThat(jdbc.queryForObject("SELECT MAX(id) FROM memory", Long.class)).isGreaterThan(before);
    }


    /** 지금 운영의 Flyway 위치와 설정이다. 옛 파일과 Java 마이그레이션을 모두 갖는다. */
    private static FluentConfiguration legacyChain(MysqlTestDatabase database) {
        return Flyway.configure().dataSource(database.url(), database.username(), database.password())
            .locations("classpath:db/migration").outOfOrder(true);
    }


    /** 옛 파일을 지운 뒤의 설정이다. 스냅샷과 기준 버전보다 큰 SQL 만 보고, 이력이 없는 DB 에 기준 줄을 만든다. */
    private static Flyway afterBaseline(MysqlTestDatabase database, Path location, String baseline) {
        return Flyway.configure().dataSource(database.url(), database.username(), database.password())
            .locations("filesystem:" + location).outOfOrder(true).baselineOnMigrate(true).baselineVersion(baseline).load();
    }


    private static void renameHistory(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("RENAME TABLE " + BaselineSnapshot.HISTORY + " TO " + LEGACY_HISTORY);
        }
    }


    private static Connection connect(MysqlTestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.url(), database.username(), database.password());
    }
}
