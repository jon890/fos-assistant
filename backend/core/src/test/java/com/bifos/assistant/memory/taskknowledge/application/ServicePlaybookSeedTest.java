package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import db.migration.V20261206142728__SeedServicePlaybooks;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 적용된 스키마에 초기 원문을 채우는 실제 Flyway 경로를 확인한다. */
class ServicePlaybookSeedTest {

    @Test
    @DisplayName("초기화는 비어 있는 파일만 채우고 원문 수정과 보관 상태 및 이력을 보존한다")
    void seedsWithoutReplacingExistingFiles() throws Exception {
        String url = "jdbc:h2:mem:playbooks-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142727").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        try (var connection = DriverManager.getConnection(url, "sa", "")) {
            V20261206142728__SeedServicePlaybooks.seed(connection);
        }
        String main = PlaybookFormat.documentKey("naver-shopping", PlaybookFormat.MAIN);
        var original = jdbc.queryForMap("select id, content from memory where document_key = ?", main);
        Long id = ((Number)original.get("id")).longValue();
        String content = (String)original.get("content");
        jdbc.update("""
                insert into memory_revision
                    (memory_id, revision, scope, collection, entry_type, document_key, status, title, content, retrieval, change_type, changed_at)
                select id, revision, scope, collection, entry_type, document_key, status, title, content, retrieval, 'UPDATED', CURRENT_TIMESTAMP
                from memory where id = ?
                """, id);
        String changed = content + "\n추가로 확인한 절차를 남긴다.\n";
        jdbc.update("update memory set content = ?, revision = 2, retrieval = 'ARCHIVE' where id = ?", changed, id);
        String access = PlaybookFormat.documentKey("naver-shopping", "references/access.md");
        String accessContent = jdbc.queryForObject("select content from memory where document_key = ?", String.class, access);
        jdbc.update("delete from memory where document_key = ?", access);

        // 뒤 버전의 브라우저 공통 요령 마이그레이션은 고치지 않은 사이트 파일을 정리한다. 이 테스트는 전환 마이그레이션만 본다
        var flyway = Flyway.configure().dataSource(url, "sa", "").target("20261206142747").load();
        flyway.migrate();
        flyway.migrate();

        assertThat(jdbc.queryForMap("select id, content, revision, retrieval from memory where document_key = ?", main))
            .containsEntry("ID", id).containsEntry("CONTENT", changed).containsEntry("REVISION", 2).containsEntry("RETRIEVAL", "ARCHIVE");
        assertThat(jdbc.queryForObject("select content from memory_revision where memory_id = ?", String.class, id)).isEqualTo(content);
        assertThat(jdbc.queryForObject("select content from memory where document_key = ?", String.class, access)).isEqualTo(accessContent);
        assertThat(jdbc.queryForList("select distinct collection from memory where scope = 'SERVICE'", String.class)).isEqualTo(List.of("task-knowledge"));
        assertThatThrownBy(() -> jdbc.update("update memory set document_key = ? where document_key = ?", main, access))
            .isInstanceOf(DuplicateKeyException.class);
    }
}
