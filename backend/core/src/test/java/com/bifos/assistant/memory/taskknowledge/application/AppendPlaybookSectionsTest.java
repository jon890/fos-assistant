package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 공용 playbook 에 리소스의 절을 덧붙이는 마이그레이션을 실제 Flyway 경로로 본다. 첫 사용처인 쇼핑 구매 단계 절로 본다(docs/features/connectors/purchase-flow/design.md 의
 * 「작업 지식」).
 */
class AppendPlaybookSectionsTest {
    /** 이 마이그레이션 바로 앞 버전이다. */
    private static final String BEFORE = "20261206142756";
    private static final String APPEND = "20261206142758";
    private static final String MAIN = PlaybookFormat.documentKey("naver-shopping", PlaybookFormat.MAIN);


    @Test
    @DisplayName("시드만 있는 본 파일에 구매 단계 절을 한 번 덧붙이고 버전을 올리며 덧붙이기 전 본문을 버전 기록에 남긴다")
    void appendsOnceAndKeepsRevision() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        String seeded = jdbc.queryForObject("select content from memory where document_key = ?", String.class, MAIN);
        Long id = jdbc.queryForObject("select id from memory where document_key = ?", Long.class, MAIN);

        Flyway.configure().dataSource(url, "sa", "").target(APPEND).load().migrate();
        Flyway.configure().dataSource(url, "sa", "").target(APPEND).load().migrate();

        var row = jdbc.queryForMap("select content, revision from memory where id = ?", id);
        assertThat((String)row.get("CONTENT")).startsWith(seeded.stripTrailing()).contains("## 구매 단계 보고 {#purchase-steps}")
            .contains("steps: true").contains("reason: delegated");
        assertThat(((String)row.get("CONTENT")).split("\\{#purchase-steps\\}", -1)).as("한 번만 덧붙인다").hasSize(2);
        assertThat(row.get("REVISION")).isEqualTo(2);
        assertThat(jdbc.queryForObject("select content from memory_revision where memory_id = ? and revision = 1", String.class, id))
            .isEqualTo(seeded);
    }


    @Test
    @DisplayName("관리자가 이미 그 절을 넣었으면 본문과 버전을 바꾸지 않는다")
    void keepsExistingSection() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        String edited = jdbc.queryForObject("select content from memory where document_key = ?", String.class, MAIN)
            + "\n## 구매 단계 보고 {#purchase-steps}\n\n관리자가 먼저 적은 절이다.\n";
        jdbc.update("update memory set content = ?, revision = 3 where document_key = ?", edited, MAIN);

        Flyway.configure().dataSource(url, "sa", "").target(APPEND).load().migrate();

        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN))
            .containsEntry("CONTENT", edited).containsEntry("REVISION", 3);
    }


    @Test
    @DisplayName("관리자가 보관한 본 파일에는 덧붙이지 않는다")
    void skipsArchivedMain() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        String seeded = jdbc.queryForObject("select content from memory where document_key = ?", String.class, MAIN);
        jdbc.update("update memory set retrieval = 'ARCHIVE' where document_key = ?", MAIN);

        Flyway.configure().dataSource(url, "sa", "").target(APPEND).load().migrate();

        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN))
            .containsEntry("CONTENT", seeded).containsEntry("REVISION", 1);
    }


    @Test
    @DisplayName("덧붙인 결과가 작업 지식 형식에 맞지 않으면 기동을 멈추지 않고 본문을 그대로 둔다")
    void skipsWhenPlaybookWouldBreak() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        String seeded = jdbc.queryForObject("select content from memory where document_key = ?", String.class, MAIN);
        // 참고 파일 하나가 빠진 사이트는 파일 묶음 검사를 통과하지 못한다
        jdbc.update("delete from memory where document_key = ?", PlaybookFormat.documentKey("naver-shopping", "references/access.md"));

        Flyway.configure().dataSource(url, "sa", "").target(APPEND).load().migrate();

        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN))
            .containsEntry("CONTENT", seeded).containsEntry("REVISION", 1);
    }


    private static String database() {
        return "jdbc:h2:mem:step-guide-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    }


    private static JdbcTemplate jdbc(String url) {
        return new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    }
}
