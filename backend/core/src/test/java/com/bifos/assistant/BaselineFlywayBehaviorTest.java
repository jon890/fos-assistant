package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 운영 이력을 새로 시작하는 기준 스냅샷 방식(backend/docs/adr/ADR-20261216-migration-baseline.md)이 기대는 Flyway 동작을 작은 마이그레이션으로 확인한다.
 *
 * <p>옛 사슬은 V1, V2 이고 기준 스냅샷은 스키마 V3 와 데이터 V4 이며 기준 버전은 4 다. 스냅샷 뒤의 새 마이그레이션은 V5 다. 실제 스냅샷과 운영 흉내는
 * {@code BaselineSnapshotMysqlTest} 가 실제 MySQL 에서 본다. 여기서는 Flyway 판정만 빠르게 본다.
 */
class BaselineFlywayBehaviorTest {

    private static final String LEGACY_HISTORY = "flyway_schema_history_legacy";
    private static final String BASELINE_VERSION = "4";

    @TempDir
    private Path directory;

    private Path legacy;
    private Path snapshot;
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;


    @BeforeEach
    void setUp() throws IOException {
        legacy = Files.createDirectories(directory.resolve("legacy"));
        snapshot = Files.createDirectories(directory.resolve("snapshot"));
        Files.writeString(legacy.resolve("V1__first.sql"), "CREATE TABLE first_table (id BIGINT PRIMARY KEY);\n");
        Files.writeString(legacy.resolve("V2__second.sql"), """
            CREATE TABLE second_table (id BIGINT PRIMARY KEY, name VARCHAR(20));
            INSERT INTO second_table (id, name) SELECT 1, 'seed' FROM first_table WHERE 1 = 0;
            """);
        Files.writeString(snapshot.resolve("V3__baseline_schema.sql"), """
            CREATE TABLE first_table (id BIGINT PRIMARY KEY);
            CREATE TABLE second_table (id BIGINT PRIMARY KEY, name VARCHAR(20));
            """);
        Files.writeString(snapshot.resolve("V4__baseline_data.sql"), "INSERT INTO second_table (id, name) VALUES (1, 'seed');\n");
        Files.writeString(snapshot.resolve("V5__after.sql"), "CREATE TABLE after_table (id BIGINT PRIMARY KEY);\n");
        String url = "jdbc:h2:mem:baseline_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
        source = new DriverManagerDataSource(url, "sa", "");
        jdbc = new JdbcTemplate(source);
    }


    @AfterEach
    void tearDown() {
        jdbc.execute("SHUTDOWN");
    }


    @Test
    @DisplayName("빈 DB 에서는 기준 버전 설정이 있어도 스냅샷 두 파일과 뒤 버전을 모두 돌린다")
    void runsSnapshotOnEmptyDatabase() {
        Flyway flyway = afterBaseline(snapshot);

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(3);
        assertThat(states(flyway)).containsExactly("3 SUCCESS", "4 SUCCESS", "5 SUCCESS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM second_table", Integer.class)).isOne();
    }


    @Test
    @DisplayName("이력 테이블 이름을 바꾼 운영 DB 는 기준 줄을 새로 만들고 스냅샷을 건너뛰어 뒤 버전만 돌린다")
    void baselinesRenamedHistory() {
        legacyImage(true).migrate();
        renameHistory();

        Flyway flyway = afterBaseline(snapshot);

        assertThat(flyway.migrate().migrationsExecuted).isOne();
        // 기준 버전과 같은 데이터 파일은 기준 줄이 대신하므로 BASELINE_IGNORED 로 남고 검증을 막지 않는다.
        assertThat(states(flyway)).containsExactly("3 BELOW_BASELINE", "4 BASELINE_IGNORED", "4 BASELINE", "5 SUCCESS");
        flyway.validate();
        // 스냅샷의 데이터 파일이 돌지 않았으므로 옛 사슬이 남긴 줄 수 그대로다.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM second_table", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT version FROM " + LEGACY_HISTORY + " WHERE version IS NOT NULL ORDER BY installed_rank", String.class))
            .containsExactly("1", "2");
    }


    @Test
    @DisplayName("새 이력이 생긴 뒤 앞 이미지로 되돌려도 옛 파일은 기준 아래라 다시 돌지 않는다")
    void ignoresLegacyFilesBelowNewBaseline() throws IOException {
        legacyImage(true).migrate();
        renameHistory();
        afterBaseline(snapshot).migrate();
        // 앞 이미지는 옛 파일과 함께 이미 적용된 뒤 버전 파일을 가질 수도 있다.
        Files.copy(snapshot.resolve("V5__after.sql"), legacy.resolve("V5__after.sql"));

        Flyway previous = legacyImage(applicationBaselineOnMigrate());

        assertThat(previous.migrate().migrationsExecuted).isZero();
        previous.validate();
        assertThat(states(previous)).containsExactly("1 BELOW_BASELINE", "2 BELOW_BASELINE", "4 BASELINE", "5 SUCCESS");
    }


    @Test
    @DisplayName("이력 테이블만 옮기고 새 이력이 없을 때 앞 이미지는 옛 사슬을 다시 돌리지 않고 기동을 멈춘다")
    void refusesSchemaWithoutHistory() {
        legacyImage(true).migrate();
        renameHistory();

        Flyway previous = legacyImage(applicationBaselineOnMigrate());

        assertThatThrownBy(previous::migrate).isInstanceOf(FlywayException.class).hasMessageContaining("baseline");
        assertThat(tables()).doesNotContain("flyway_schema_history");
    }


    @Test
    @DisplayName("옛 설정 baseline-on-migrate true 였다면 이력이 없는 DB 에 옛 사슬을 다시 돌리려 한다")
    void oldSettingRerunsLegacyChain() {
        legacyImage(true).migrate();
        renameHistory();

        // 기준 버전 기본값 1 로 기준 줄을 만들고 V2 를 다시 돌리다 이미 있는 테이블에서 실패한다. 위 검사의 설정이 막는 위험이다.
        assertThatThrownBy(legacyImage(true)::migrate).isInstanceOf(FlywayException.class);
        assertThat(jdbc.queryForList("""
            SELECT CONCAT(version, ' ', type, ' ', success) FROM flyway_schema_history
            WHERE version IS NOT NULL ORDER BY installed_rank
            """, String.class)).containsExactly("1 BASELINE TRUE", "2 SQL FALSE");
    }


    @Test
    @DisplayName("운영 설정은 이력이 없는 DB 에 기준 줄을 만들지 않는다")
    void disablesBaselineOnMigrate() {
        assertThat(applicationBaselineOnMigrate()).isFalse();
    }


    /** 지금 운영 설정의 이미지다. 옛 사슬 파일을 갖고 낮은 버전도 늦게 돌린다. */
    private Flyway legacyImage(boolean baselineOnMigrate) {
        return Flyway.configure().dataSource(source).locations("filesystem:" + legacy).outOfOrder(true)
            .baselineOnMigrate(baselineOnMigrate).load();
    }


    /** 옛 파일을 지운 뒤의 이미지다. 스냅샷과 뒤 버전만 갖고 이력이 없는 DB 에 기준 줄을 만든다. */
    private Flyway afterBaseline(Path location) {
        return Flyway.configure().dataSource(source).locations("filesystem:" + location).outOfOrder(true)
            .baselineOnMigrate(true).baselineVersion(BASELINE_VERSION).load();
    }


    private void renameHistory() {
        jdbc.execute("ALTER TABLE flyway_schema_history RENAME TO " + LEGACY_HISTORY);
        // H2 는 제약과 색인 이름이 스키마 전체에서 하나라 함께 옮긴다. MySQL 은 테이블마다 따로라 테이블 이름만 바꾼다.
        jdbc.execute("ALTER TABLE " + LEGACY_HISTORY + " RENAME CONSTRAINT flyway_schema_history_pk TO " + LEGACY_HISTORY + "_pk");
        jdbc.execute("ALTER INDEX flyway_schema_history_s_idx RENAME TO " + LEGACY_HISTORY + "_s_idx");
    }


    private List<String> tables() {
        return jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
    }


    private static List<String> states(Flyway flyway) {
        return Arrays.stream(flyway.info().all()).filter(info -> info.getVersion() != null)
            .map(BaselineFlywayBehaviorTest::state).toList();
    }


    private static String state(MigrationInfo info) {
        MigrationState state = info.getState();
        return info.getVersion().getVersion() + " " + state.name();
    }


    /** 배포하는 application.yml 의 값을 읽는다. 앞 이미지가 될 이 이미지의 설정이 되돌리기의 안전장치다. */
    static boolean applicationBaselineOnMigrate() {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        return Boolean.parseBoolean(yaml.getObject().getProperty("spring.flyway.baseline-on-migrate"));
    }
}
