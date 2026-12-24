package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.TestPlaybookData;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** 옛 개인 사이트 요령을 지우는 마이그레이션이 남길 것을 남기는지 본다. H2 와 MySQL 검사가 같은 줄로 부른다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SiteTaskKnowledgeDropCheck {
    private static final String FILE = "db/migration/V20261224115652__drop_site_task_knowledge.sql";


    static void verify(JdbcTemplate jdbc) {
        TestPlaybookData.seed(jdbc);
        String mark = UUID.randomUUID().toString().substring(0, 8);
        // 실제 사용자 번호와 겹치지 않는 값이다
        long owner = -Math.abs((long)mark.hashCode()) - 1;
        List<Long> dropped = List.of(insert(jdbc, "USER", owner, "task-knowledge", "site-" + mark + "--access", "SEARCH", "ACCEPTED"),
            insert(jdbc, "USER", owner, "task-knowledge", "site-" + mark + "--flow", "ARCHIVE", "ACCEPTED"),
            insert(jdbc, "USER", owner, "task-knowledge", "site-" + mark + "--gone", "SEARCH", "FORGOTTEN"));
        List<Long> kept = List.of(insert(jdbc, "USER", owner, "task-knowledge", "topic-" + mark, "SEARCH", "ACCEPTED"),
            insert(jdbc, "USER", owner, "knowledge", "note-" + mark + "--draft", "SEARCH", "ACCEPTED"),
            insert(jdbc, "SERVICE", null, "task-knowledge", null, "SEARCH", "PROPOSED"));
        // 화면에서 이미 지운 요령은 memory 줄 없이 이력과 저장 기록만 남아 있다
        Long droppedHistory = forgotten(jdbc, insert(jdbc, "USER", owner, "task-knowledge", "site-" + mark + "--deleted", "SEARCH", "ACCEPTED"));
        Long keptHistory = forgotten(jdbc, insert(jdbc, "USER", owner, "task-knowledge", "topic-gone-" + mark, "SEARCH", "ACCEPTED"));
        long files = publicFiles(jdbc);
        try {
            new ResourceDatabasePopulator(new ClassPathResource(FILE)).execute(jdbc.getDataSource());

            assertThat(dropped).allSatisfy(id -> assertThat(counts(jdbc, id)).containsExactly(0L, 0L, 0L));
            assertThat(kept).allSatisfy(id -> assertThat(counts(jdbc, id)).containsExactly(1L, 1L, 1L));
            assertThat(files).isPositive();
            assertThat(publicFiles(jdbc)).isEqualTo(files);
            assertThat(counts(jdbc, droppedHistory)).as("이미 지운 사이트 요령의 이력").containsExactly(0L, 0L, 0L);
            assertThat(counts(jdbc, keptHistory)).as("이미 지운 주제 요령의 이력").containsExactly(0L, 1L, 1L);
        } finally {
            for (Long id : List.of(dropped, kept, List.of(droppedHistory, keptHistory)).stream().flatMap(List::stream).toList()) {
                jdbc.update("DELETE FROM memory_capture WHERE memory_id = ?", id);
                jdbc.update("DELETE FROM memory_revision WHERE memory_id = ?", id);
                jdbc.update("DELETE FROM memory WHERE id = ?", id);
            }
        }
    }


    private static Long forgotten(JdbcTemplate jdbc, Long id) {
        jdbc.update("UPDATE memory_revision SET change_type = 'DELETED' WHERE memory_id = ?", id);
        jdbc.update("DELETE FROM memory WHERE id = ?", id);
        return id;
    }


    private static Long insert(JdbcTemplate jdbc, String scope, Long owner, String collection, String key, String retrieval, String status) {
        String title = "drop-check-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO memory (scope, owner_user_id, collection, entry_type, document_key, title, content, summary, retrieval, always_inject, revision,
                                status, accepted_at, created_at, updated_at)
            VALUES (?, ?, ?, 'DOCUMENT', ?, ?, '본문', '', ?, FALSE, 1, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, scope, owner, collection, key, title, retrieval, status);
        Long id = jdbc.queryForObject("SELECT id FROM memory WHERE title = ?", Long.class, title);
        jdbc.update("""
            INSERT INTO memory_revision (memory_id, revision, change_type, scope, owner_user_id, collection, entry_type, document_key, status, title,
                                         content, retrieval, changed_at)
            VALUES (?, 1, 'UPDATED', ?, ?, ?, 'DOCUMENT', ?, 'ACCEPTED', '제목', '옛 본문', 'SEARCH', CURRENT_TIMESTAMP)
            """, id, scope, owner, collection, key);
        jdbc.update("""
            INSERT INTO memory_capture (memory_id, user_id, execution_id, kind, external_read, created_at)
            VALUES (?, ?, -1, 'CREATED', FALSE, CURRENT_TIMESTAMP)
            """, id, owner == null ? -1L : owner);
        return id;
    }


    private static List<Long> counts(JdbcTemplate jdbc, Long id) {
        return List.of(jdbc.queryForObject("SELECT COUNT(*) FROM memory WHERE id = ?", Long.class, id),
            jdbc.queryForObject("SELECT COUNT(*) FROM memory_revision WHERE memory_id = ?", Long.class, id),
            jdbc.queryForObject("SELECT COUNT(*) FROM memory_capture WHERE memory_id = ?", Long.class, id));
    }


    private static long publicFiles(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM memory WHERE scope = 'SERVICE' AND document_key LIKE '%--file--%'", Long.class);
    }
}
