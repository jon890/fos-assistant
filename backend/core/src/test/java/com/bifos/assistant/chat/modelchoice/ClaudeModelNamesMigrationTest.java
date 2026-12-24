package com.bifos.assistant.chat.modelchoice;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 저장된 Claude 별칭과 5.5 이름을 한 번 고쳐 쓰는 마이그레이션을 본다. 읽을 때 바꾸던 코드가 없어져도 실행 모델이 그대로여야 한다. */
class ClaudeModelNamesMigrationTest {

    private static final String VERSION = "20261224030800";
    private static final String TIERS = "[{\"tier\":\"INSTANT\",\"provider\":null,\"model\":\"haiku\",\"reasoningEffort\":\"low\"},"
        + "{\"tier\":\"MEDIUM\",\"provider\":null,\"model\":\"claude-sonnet-5-5\",\"reasoningEffort\":\"high\"},"
        + "{\"tier\":\"HIGH\",\"provider\":null,\"model\":\"opus\",\"reasoningEffort\":\"max\"},"
        + "{\"tier\":\"EXTRA_HIGH\",\"provider\":null,\"model\":\"claude-fable-5-2\",\"reasoningEffort\":\"max\"},"
        + "{\"tier\":\"PRO\",\"provider\":null,\"model\":null,\"reasoningEffort\":null}]";

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;


    @BeforeEach
    void setUp() {
        source = new DriverManagerDataSource(
            "jdbc:h2:mem:claude_names_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        jdbc = new JdbcTemplate(source);
        // 물음표는 그 버전의 파일이 없어도 그 앞까지 적용한다는 뜻이다
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
            .target((Long.parseLong(VERSION) - 1) + "?").load().migrate();
        // 이 검사는 설정 줄만 본다. 그룹 줄까지 만들지 않는다
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
    }


    @AfterEach
    void tearDown() {
        jdbc.execute("SHUTDOWN");
    }


    @Test
    @DisplayName("Claude 구독 범주의 별칭과 5.5 이름만 지금 이름으로 바뀌고, 다른 범주와 공용 단계, 강도와 기본 단계는 그대로다")
    void renamesOnlyClaudeCategory() {
        insert(1, "MODEL", "{\"version\":2,\"defaultTier\":\"MEDIUM\",\"hidden\":[],\"shared\":{\"name\":\"공용\",\"tiers\":" + TIERS
            + "},\"personal\":{\"claude-subscription\":{\"enabled\":true,\"tiers\":" + TIERS
            + "},\"other\":{\"enabled\":true,\"tiers\":" + TIERS + "}}}");

        migrate();

        ModelSetting setting = ModelSettingStore.decode(value(1));
        assertThat(setting.personal().get("claude-subscription").tiers()).extracting(ModelSetting.Stop::model)
            .containsExactly("claude-haiku-5-5", "claude-sonnet-5-6", "claude-opus-5-6", "claude-fable-5-2", null);
        assertThat(setting.personal().get("claude-subscription").tiers()).extracting(ModelSetting.Stop::reasoningEffort)
            .containsExactly("low", "high", "max", "max", null);
        assertThat(setting.personal().get("claude-subscription").enabled()).isTrue();
        assertThat(setting.personal().get("other").tiers().getFirst().model()).isEqualTo("haiku");
        assertThat(setting.tiers().getFirst().model()).isEqualTo("haiku");
        assertThat(setting.sharedName()).isEqualTo("공용");
        assertThat(setting.defaultTier()).hasToString("MEDIUM");
    }


    @Test
    @DisplayName("Claude 범주가 없는 줄, 읽지 못하는 줄, 다른 종류의 설정 줄은 글자 하나 바꾸지 않고 마이그레이션이 끝난다")
    void leavesOtherRowsUntouched() {
        String legacy = "{ \"version\":1, \"tiers\":" + TIERS + ",\"defaultTier\":null,\"hidden\":[]}";
        insert(1, "MODEL", legacy);
        insert(2, "MODEL", "{broken");
        insert(3, "OTHER", "{\"personal\":{\"claude-subscription\":{\"tiers\":" + TIERS + "}}}");
        String other = value(3);

        migrate();

        assertThat(value(1)).isEqualTo(legacy);
        assertThat(value(2)).isEqualTo("{broken");
        assertThat(value(3)).isEqualTo(other);
    }


    private void migrate() {
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion(VERSION)).load().migrate();
    }


    private void insert(long groupId, String key, String value) {
        jdbc.update("INSERT INTO group_setting (group_id, setting_key, setting_value) VALUES (?, ?, ?)", groupId, key, value);
    }


    private String value(long groupId) {
        return jdbc.queryForObject("SELECT setting_value FROM group_setting WHERE group_id = ?", String.class, groupId);
    }
}
