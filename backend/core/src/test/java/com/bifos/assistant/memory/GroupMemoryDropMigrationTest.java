package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 그룹 기억이 있는 DB 에 그룹 기억을 지우는 두 마이그레이션을 돌린다. 값은 합성이다. */
class GroupMemoryDropMigrationTest {

    /** 그룹 기억을 지우는 파일보다 앞선 버전이다. */
    private static final String BEFORE = "20261227115559";

    private static final String NOW = "CURRENT_TIMESTAMP(6)";


    String[] createDatabase() {
        return new String[] {"jdbc:h2:mem:group-memory-drop-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""};
    }


    String inThisDatabase() {
        return "";
    }


    @Test
    @DisplayName("그룹 기억과 그 변경 기록, 그룹 데이터 key 만 지우고 개인 기억과 공용 작업 지식, 사용자 데이터 key 는 남긴다")
    void dropsOnlyGroupMemories() {
        String[] database = createDatabase();
        DriverManagerDataSource source = new DriverManagerDataSource(database[0], database[1], database[2]);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target(BEFORE).load().migrate();
        jdbc.update("DELETE FROM memory_revision");
        jdbc.update("DELETE FROM memory");
        insertMemory(jdbc, 1L, "USER", 7L, null);
        insertMemory(jdbc, 2L, "GROUP", null, 1L);
        insertMemory(jdbc, 3L, "SERVICE", null, null);
        jdbc.update("INSERT INTO user_data_key (user_id, group_id, kek_id, wrapped_key, created_at) VALUES (7, NULL, 'k', 'w', " + NOW + ")");
        jdbc.update("INSERT INTO user_data_key (user_id, group_id, kek_id, wrapped_key, created_at) VALUES (NULL, 1, 'k', 'w', " + NOW + ")");

        Flyway.configure().dataSource(source).load().migrate();

        assertThat(jdbc.queryForList("SELECT id FROM memory ORDER BY id", Long.class)).containsExactly(1L, 3L);
        assertThat(jdbc.queryForList("SELECT memory_id FROM memory_revision ORDER BY memory_id", Long.class)).containsExactly(1L, 3L);
        assertThat(jdbc.queryForList("SELECT user_id FROM user_data_key", Long.class)).containsExactly(7L);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.columns
            WHERE LOWER(table_name) IN ('memory', 'memory_revision', 'user_data_key') AND LOWER(column_name) = 'group_id'
            """ + inThisDatabase(), Integer.class)).isZero();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO user_data_key (user_id, kek_id, wrapped_key, created_at) VALUES (NULL, 'k', 'w', " + NOW + ")"))
            .as("주인 없는 데이터 key").isInstanceOf(DataIntegrityViolationException.class);
    }


    private static void insertMemory(JdbcTemplate jdbc, Long id, String scope, Long owner, Long group) {
        jdbc.update("""
            INSERT INTO memory (id, scope, owner_user_id, group_id, collection, entry_type, title, content, retrieval, always_inject,
                revision, status, created_at, updated_at)
            VALUES (?, ?, ?, ?, 'core', 'MEMORY', '제목', '본문', 'SEARCH', FALSE, 1, 'ACCEPTED', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
            """, id, scope, owner, group);
        jdbc.update("""
            INSERT INTO memory_revision (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type, title,
                content, retrieval, status, changed_at)
            VALUES (?, 1, 'UPDATED', ?, ?, ?, 'core', 'MEMORY', '제목', '본문', 'SEARCH', 'ACCEPTED', CURRENT_TIMESTAMP(6))
            """, id, scope, owner, group);
    }
}
