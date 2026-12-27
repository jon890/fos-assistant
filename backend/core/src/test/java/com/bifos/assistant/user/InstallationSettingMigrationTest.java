package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 그룹마다 두던 설정 줄을 설치 전체 설정으로 옮기고 옛 표를 지우는 마이그레이션을 본다. 값은 합성이다. */
class InstallationSettingMigrationTest {

    /** 새 표를 만드는 파일보다 앞선 버전이다. */
    private static final String BEFORE = "20261227161631";

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;


    String[] createDatabase() {
        return new String[] {"jdbc:h2:mem:installation-setting-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""};
    }


    String inThisDatabase() {
        return "";
    }


    @BeforeEach
    void setUp() {
        String[] database = createDatabase();
        source = new DriverManagerDataSource(database[0], database[1], database[2]);
        jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target(BEFORE).load().migrate();
        jdbc.update("DELETE FROM group_setting");
    }


    @Test
    @DisplayName("그룹이 하나면 모든 종류의 값과 바꾼 시각을 그대로 옮기고 옛 표를 지운다")
    void movesRowsOfOneGroup() {
        insert(7L, "MODEL", "{\"version\":2,\"이름\":\"가\"}", "2026-12-01 01:02:03.456789");
        insert(7L, "TOOLSET", "{\"version\":1,\"hidden\":[\"web\"]}", "2026-12-02 00:00:00.000000");
        insert(7L, "DEPLOY_CHECK_MODEL", "{\"version\":1}", null);

        migrate();

        assertThat(rows()).containsExactly(
            "DEPLOY_CHECK_MODEL|{\"version\":1}|null",
            "MODEL|{\"version\":2,\"이름\":\"가\"}|2026-12-01T01:02:03.456789",
            "TOOLSET|{\"version\":1,\"hidden\":[\"web\"]}|2026-12-02T00:00");
        assertThat(oldTables()).isZero();
    }


    @Test
    @DisplayName("설정 줄이 없으면 빈 표를 두고 옛 표를 지운다")
    void movesNothingWithoutRows() {
        migrate();

        assertThat(rows()).isEmpty();
        assertThat(oldTables()).isZero();
    }


    @Test
    @DisplayName("두 그룹의 종류가 서로 겹치지 않으면 모두 옮긴다")
    void movesDifferentKeysOfTwoGroups() {
        insert(7L, "MODEL", "{}", null);
        insert(8L, "TOOLSET", "{}", null);

        migrate();

        assertThat(rows()).containsExactly("MODEL|{}|null", "TOOLSET|{}|null");
        assertThat(oldTables()).isZero();
    }


    @Test
    @DisplayName("같은 종류의 줄이 둘이면 고르지 않고 종류와 줄 수를 알리며 멈추고, 값은 오류에 싣지 않고 옛 줄을 남긴다")
    void stopsOnTwoRowsOfTheSameKey() {
        insert(7L, "MODEL", "{\"value\":\"first\"}", null);
        insert(8L, "MODEL", "{\"value\":\"second\"}", null);
        insert(7L, "TOOLSET", "{}", null);

        assertThatThrownBy(this::migrate).isInstanceOf(FlywayException.class)
            .hasStackTraceContaining("more than one row for the same setting_key")
            .hasStackTraceContaining("MODEL=2")
            .satisfies(ex -> assertThat(ex.toString()).doesNotContain("first", "second", "TOOLSET"));

        assertThat(rows()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM group_setting", Integer.class)).isEqualTo(3);
    }


    private void migrate() {
        Flyway.configure().dataSource(source).load().migrate();
    }


    private void insert(long groupId, String key, String value, String updatedAt) {
        jdbc.update("INSERT INTO group_setting (group_id, setting_key, setting_value, updated_at) VALUES (?, ?, ?, ?)", groupId, key, value, updatedAt);
    }


    private List<String> rows() {
        return jdbc.query("SELECT setting_key, setting_value, updated_at FROM installation_setting ORDER BY setting_key",
            (row, number) -> row.getString(1) + "|" + row.getString(2) + "|" + row.getObject(3, LocalDateTime.class));
    }


    private Integer oldTables() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) = 'group_setting'" + inThisDatabase(), Integer.class);
    }
}
