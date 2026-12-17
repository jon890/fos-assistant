package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.PlaybookRoutes;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 기준 스냅샷으로 시작하는 마이그레이션이 새 설치와 운영 이력을 새로 시작하는 배포에서 도는지 본다(backend/docs/adr/ADR-20261216-migration-baseline.md).
 *
 * <p>Flyway 설정은 배포하는 application.yml 의 값을 쓴다. H2 MySQL 모드에서 돌고, {@code BaselineSnapshotMysqlTest} 가 같은 검사를 실제
 * MySQL 에서 돌린다.
 */
class BaselineSnapshotTest {

    static final String HISTORY = "flyway_schema_history";
    private static final String LEGACY_HISTORY = "flyway_schema_history_legacy";
    private static final List<String> DATA_TABLES = List.of("memory", "memory_revision");

    private DriverManagerDataSource source;
    protected JdbcTemplate jdbc;


    @BeforeEach
    void setUp() {
        String[] database = createDatabase();
        source = new DriverManagerDataSource(database[0], database[1], database[2]);
        jdbc = new JdbcTemplate(source);
    }


    @AfterEach
    void tearDown() {
        shutdown();
    }


    /** url, 계정, 비밀번호 순서다. */
    String[] createDatabase() {
        return new String[] {"jdbc:h2:mem:baseline_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""};
    }


    void shutdown() {
        jdbc.execute("SHUTDOWN");
    }


    /** H2 는 제약과 색인 이름이 스키마 전체에서 하나라 함께 옮긴다. MySQL 은 테이블 이름만 바꾼다. */
    void renameHistory() {
        jdbc.execute("ALTER TABLE " + HISTORY + " RENAME TO " + LEGACY_HISTORY);
        jdbc.execute("ALTER TABLE " + LEGACY_HISTORY + " RENAME CONSTRAINT " + HISTORY + "_pk TO " + LEGACY_HISTORY + "_pk");
        jdbc.execute("ALTER INDEX " + HISTORY + "_s_idx RENAME TO " + LEGACY_HISTORY + "_s_idx");
    }


    @Test
    @DisplayName("운영 설정의 기준 버전은 스냅샷 데이터 파일 버전 이상이고 있는 마이그레이션의 버전이다")
    void baselineVersionNamesAnExistingMigration() {
        Flyway flyway = deployed().load();
        List<MigrationInfo> snapshot = Arrays.stream(flyway.info().all())
            .filter(info -> info.getScript().contains("__baseline_")).toList();

        assertThat(snapshot).as("스냅샷은 스키마와 공용 playbook 두 파일이다").hasSize(2);
        assertThat(baselineVersion()).isGreaterThanOrEqualTo(snapshot.getLast().getVersion());
        assertThat(Arrays.stream(flyway.info().all()).map(MigrationInfo::getVersion)).contains(baselineVersion());
    }


    @Test
    @DisplayName("빈 DB 는 스냅샷 두 파일과 뒤 버전을 모두 돌리고, 공용 playbook 만 들어 있으며 그 본문이 형식에 맞다")
    void installsFromSnapshot() {
        Flyway flyway = deployed().load();

        int total = flyway.info().all().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(total);
        assertThat(flyway.info().applied()).noneMatch(info -> info.getState() == MigrationState.BASELINE);
        assertThat(filledTables()).containsExactlyInAnyOrderElementsOf(DATA_TABLES);
        assertPlaybooksParse();
        // 스냅샷이 자동 번호를 적지 않았으므로 관리자 기능이 더하는 새 문서가 기존 번호와 겹치지 않는다.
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


    @Test
    @DisplayName("새 설치에서 네이버 쇼핑 검색과 구매 내역은 범용 브라우저 요령으로 읽는다")
    void installsShoppingPlaybookRules() {
        deployed().load().migrate();

        assertBrowserShoppingPlaybook();
    }


    @Test
    @DisplayName("기준 버전까지 올라간 운영 DB 의 이력 테이블을 옮기고 기동하면 기준 줄을 만들고 기준보다 큰 마이그레이션만 돌린다")
    void restartsProductionHistory() {
        // 운영 흉내: 기준 버전까지 적용된 DB 다. 옛 사슬의 결과는 스냅샷과 같다는 것을 옛 파일을 지우기 전에 CI 가 확인했다.
        deployed().baselineOnMigrate(false).target(baselineVersion()).load().migrate();
        long later = Arrays.stream(deployed().load().info().all())
            .filter(info -> info.getVersion().compareTo(baselineVersion()) > 0).count();
        renameHistory();

        Flyway restarted = deployed().load();

        assertThat(restarted.migrate().migrationsExecuted).isEqualTo((int)later);
        restarted.validate();
        assertThat(jdbc.queryForList(
            "SELECT CONCAT(version, ' ', type) FROM " + HISTORY + " WHERE version IS NOT NULL ORDER BY installed_rank LIMIT 1", String.class))
                .containsExactly(baselineVersion().getVersion() + " BASELINE");
        assertThat(Arrays.stream(restarted.info().all()).filter(info -> info.getScript().contains("__baseline_")))
            .allMatch(info -> info.getState() == MigrationState.BELOW_BASELINE || info.getState() == MigrationState.BASELINE_IGNORED);
        // 다음 기동은 아무것도 돌리지 않는다.
        assertThat(deployed().load().migrate().migrationsExecuted).isZero();
        assertBrowserShoppingPlaybook();
    }


    /** 배포하는 application.yml 의 Flyway 설정이다. */
    private FluentConfiguration deployed() {
        return Flyway.configure().dataSource(source).locations("classpath:db/migration")
            .outOfOrder(Boolean.parseBoolean(applicationProperty("spring.flyway.out-of-order")))
            .baselineOnMigrate(Boolean.parseBoolean(applicationProperty("spring.flyway.baseline-on-migrate")))
            .baselineVersion(baselineVersion());
    }


    private static MigrationVersion baselineVersion() {
        return MigrationVersion.fromVersion(applicationProperty("spring.flyway.baseline-version"));
    }


    static String applicationProperty(String name) {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        return yaml.getObject().getProperty(name);
    }


    private List<String> filledTables() {
        return jdbc.queryForList("""
            SELECT table_name FROM information_schema.tables
            WHERE table_schema = SCHEMA() AND table_type IN ('BASE TABLE', 'TABLE') AND table_name NOT LIKE 'flyway\\_schema\\_history%'
            ORDER BY table_name
            """, String.class).stream()
            .filter(table -> jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class) > 0).toList();
    }


    private void assertBrowserShoppingPlaybook() {
        var site = "naver-shopping";
        Map<String, String> contents = new LinkedHashMap<>();
        Map<String, PlaybookFile> files = new LinkedHashMap<>();
        jdbc.query("""
            SELECT id, document_key, content, revision FROM memory
            WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key LIKE 'naver-shopping--file--%'
            """, (ResultSet row) -> {
                String file = PlaybookFormat.pathOf(row.getString("document_key"));
                String text = row.getString("content");
                contents.put(file, text);
                files.put(file, new PlaybookFile(row.getLong("id"), file, text, row.getInt("revision"), null));
            });
        var selected = PlaybookRoutes.ordinary(new PlaybookSite(PlaybookFormat.parse(site, contents), files));
        assertThat(selected.playbook().sections()).extracting(Playbook.Section::key)
            .contains("browser-search", "browser-product", "browser-history").doesNotContain("past-purchases");
    }


    private void assertPlaybooksParse() {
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
}
