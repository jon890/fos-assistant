package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 읽지 않는 naver-blog 공용 요령을 지우는 마이그레이션을 본다. {@code NaverBlogPlaybookRemovalMysqlMigrationTest} 가 실제 MySQL 에서 같은 검사를 돌린다. */
class NaverBlogPlaybookRemovalMigrationTest {

    private static final String REMOVAL = "20261224031833";
    private static final String BLOG_FILES = "scope = 'SERVICE' AND document_key LIKE 'naver-blog--file--%'";
    private static final String OTHER_FILES = "SELECT CONCAT(document_key, ' ', revision, ' ', content) FROM memory"
        + " WHERE scope = 'SERVICE' AND document_key NOT LIKE 'naver-blog--file--%' ORDER BY document_key";

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;


    /** url, 계정, 비밀번호 순서다. */
    String[] createDatabase() {
        return new String[] {"jdbc:h2:mem:naver_blog_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""};
    }


    @BeforeEach
    void migrateToJustBefore() {
        String[] database = createDatabase();
        source = new DriverManagerDataSource(database[0], database[1], database[2]);
        jdbc = new JdbcTemplate(source);
        flyway("20261215081548").migrate();
    }


    @Test
    @DisplayName("naver-blog 공용 요령 다섯 파일이 지워지고 다른 사이트의 요령은 그대로다")
    void removesOnlyNaverBlogFiles() {
        List<String> others = jdbc.queryForList(OTHER_FILES, String.class);
        assertThat(count("memory", BLOG_FILES)).isEqualTo(5);

        flyway(REMOVAL).migrate();

        assertThat(count("memory", BLOG_FILES)).isZero();
        assertThat(others).isNotEmpty();
        assertThat(jdbc.queryForList(OTHER_FILES, String.class)).isEqualTo(others);
    }


    @Test
    @DisplayName("관리자가 고친 뒤의 마지막 본문이 지운 이력으로 남고 앞 버전의 이력도 남는다")
    void keepsLastContentAsDeletedRevision() {
        jdbc.update("INSERT INTO memory_revision (memory_id, revision, change_type, scope, collection, entry_type, document_key, status, title,"
            + " content, retrieval, changed_at) SELECT id, revision, 'UPDATED', scope, collection, entry_type, document_key, status, title,"
            + " content, retrieval, CURRENT_TIMESTAMP(6) FROM memory WHERE document_key = 'naver-blog--file--main'");
        jdbc.update("UPDATE memory SET revision = 2, content = '고친 본문' WHERE document_key = 'naver-blog--file--main'");

        flyway(REMOVAL).migrate();

        assertThat(count("memory_revision", BLOG_FILES + " AND change_type = 'DELETED'")).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT CONCAT(revision, ' ', change_type) FROM memory_revision"
            + " WHERE document_key = 'naver-blog--file--main' ORDER BY revision", String.class)).containsExactly("1 UPDATED", "2 DELETED");
        assertThat(jdbc.queryForObject("SELECT content FROM memory_revision WHERE document_key = 'naver-blog--file--main' AND revision = 2",
            String.class)).isEqualTo("고친 본문");
    }


    @Test
    @DisplayName("같은 이름의 개인 문서는 지우지 않는다")
    void keepsPersonalDocumentWithSameKey() {
        jdbc.update("INSERT INTO memory (scope, owner_user_id, collection, entry_type, document_key, status, title, content, retrieval, revision,"
            + " created_at, updated_at) SELECT 'USER', 1, collection, entry_type, document_key, status, title, content, retrieval, 1,"
            + " created_at, updated_at FROM memory WHERE document_key = 'naver-blog--file--main'");

        flyway(REMOVAL).migrate();

        assertThat(count("memory", "scope = 'USER' AND document_key = 'naver-blog--file--main'")).isEqualTo(1);
    }


    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(source).locations("classpath:db/migration").target(MigrationVersion.fromVersion(target)).load();
    }


    private int count(String table, String condition) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + condition, Integer.class);
    }
}
