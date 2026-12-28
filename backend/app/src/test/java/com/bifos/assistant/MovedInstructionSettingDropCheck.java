package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** DB 로 옮긴 절의 옛 설정 줄만 지우는지 본다. H2 와 MySQL 검사가 같은 줄로 부른다. 그 표는 뒤 마이그레이션이 지웠으므로 보는 동안만 다시 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MovedInstructionSettingDropCheck {

    private static final List<String> FILES = List.of(
        "db/migration/V20261226052000__drop_connected_facts_group_setting.sql",
        "db/migration/V20261226204721__drop_moved_instruction_group_settings.sql",
        "db/migration/V20261226234000__drop_answer_instruction_group_settings.sql",
        "db/migration/V20261227012500__drop_memory_instruction_group_settings.sql");

    private static final List<String> MOVED = List.of(
        "INSTRUCTION.CONNECTED_FACTS",
        "INSTRUCTION.TOOL_CALL",
        "INSTRUCTION.TOOL_FAILURE",
        "INSTRUCTION.APPROVAL_CARD",
        "INSTRUCTION.RELOGIN",
        "INSTRUCTION.CONNECTION_CARD",
        "INSTRUCTION.TASK_KNOWLEDGE",
        "INSTRUCTION.ANSWER_FORMAT",
        "INSTRUCTION.RESULT_BLOCK",
        "INSTRUCTION.SERVICE_CONCEPTS",
        "INSTRUCTION.SEARCH",
        "INSTRUCTION.VERIFY",
        "INSTRUCTION.REPORTED_PROBLEM",
        "INSTRUCTION.CALENDAR",
        "INSTRUCTION.MEMORY",
        "INSTRUCTION.PERSONAL_KNOWLEDGE",
        "INSTRUCTION.LINKED_RECORDS",
        "INSTRUCTION.NEXT_STEP_HABIT",
        "INSTRUCTION.WORK_WRAPUP");

    private static final List<String> KEPT = List.of("OTHER.MEMORY", "OTHER.CONNECTED_FACTS", "OTHER.TOOL_CALL");


    static void verify(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE group_setting (setting_key VARCHAR(64) PRIMARY KEY, setting_value TEXT NOT NULL)");
        for (String key : Stream.concat(MOVED.stream(), KEPT.stream()).toList()) {
            jdbc.update("INSERT INTO group_setting (setting_key, setting_value) VALUES (?, '{}')", key);
        }
        try {
            FILES.forEach(file -> new ResourceDatabasePopulator(new ClassPathResource(file)).execute(jdbc.getDataSource()));

            assertThat(jdbc.queryForList("SELECT setting_key FROM group_setting", String.class))
                .containsExactlyInAnyOrderElementsOf(KEPT);
        } finally {
            jdbc.execute("DROP TABLE group_setting");
        }
    }
}
