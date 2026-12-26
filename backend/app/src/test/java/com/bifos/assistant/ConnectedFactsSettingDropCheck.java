package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** DB 로 옮긴 절의 그룹 설정 줄만 지우는지 본다. H2 와 MySQL 검사가 같은 줄로 부른다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectedFactsSettingDropCheck {

    private static final String FILE = "db/migration/V20261226052000__drop_connected_facts_group_setting.sql";

    /** 실제 그룹 번호와 겹치지 않는 값이다. */
    private static final long GROUP = 7_713_000_001L;


    static void verify(JdbcTemplate jdbc) {
        for (String key : List.of("INSTRUCTION.CONNECTED_FACTS", "INSTRUCTION.SEARCH", "OTHER.CONNECTED_FACTS")) {
            jdbc.update("INSERT INTO group_setting (group_id, setting_key, setting_value, updated_at) VALUES (?, ?, '{}', CURRENT_TIMESTAMP)", GROUP, key);
        }
        try {
            new ResourceDatabasePopulator(new ClassPathResource(FILE)).execute(jdbc.getDataSource());

            assertThat(jdbc.queryForList("SELECT setting_key FROM group_setting WHERE group_id = ?", String.class, GROUP))
                .containsExactlyInAnyOrder("INSTRUCTION.SEARCH", "OTHER.CONNECTED_FACTS");
        } finally {
            jdbc.update("DELETE FROM group_setting WHERE group_id = ?", GROUP);
        }
    }
}
