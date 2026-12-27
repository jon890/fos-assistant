package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** DB 로 옮긴 절의 그룹 설정 줄만 지우는지 본다. H2 와 MySQL 검사가 같은 줄로 부른다. */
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

    /** 실제 그룹 번호와 겹치지 않는 값이다. */
    private static final long GROUP = 7_713_000_001L;


    static void verify(JdbcTemplate jdbc) {
        for (String key : Stream.concat(MOVED.stream(), KEPT.stream()).toList()) {
            jdbc.update("INSERT INTO group_setting (group_id, setting_key, setting_value, updated_at) VALUES (?, ?, '{}', CURRENT_TIMESTAMP)", GROUP, key);
        }
        try {
            FILES.forEach(file -> new ResourceDatabasePopulator(new ClassPathResource(file)).execute(jdbc.getDataSource()));

            assertThat(jdbc.queryForList("SELECT setting_key FROM group_setting WHERE group_id = ?", String.class, GROUP))
                .containsExactlyInAnyOrderElementsOf(KEPT);
        } finally {
            jdbc.update("DELETE FROM group_setting WHERE group_id = ?", GROUP);
        }
    }
}
