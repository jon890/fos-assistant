package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import db.migration.V20261206142809__browser_single_screen_playbooks;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 화면 도구 안내가 관리자 편집 내용과 변경 이력을 보존하는지 실제 Flyway로 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class SingleScreenPlaybooksTest {

    @Test
    @DisplayName("배포한 공통 안내는 새 본문으로 바꾸고 편집한 사이트 안내는 이동 도구 이름만 바꿔 이전 본문을 보관한다")
    void updatesSeedAndPreservesCustomText() {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String common = PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN);
        String custom = PlaybookFormat.documentKey("naver-shopping", "references/blocks.md");
        String before = jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, custom)
            + "\n관리자 안내: browser_tabs, browser_tab_open, browser_tab_close\n";
        jdbc.update("UPDATE memory SET content = ?, revision = 7 WHERE document_key = ?", before, custom);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142809").load().migrate();

        assertThat(jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, common))
            .contains("browser_page_open").doesNotContain("tab_id", "새 탭으로", "그 탭을 닫는다");
        assertThat(jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, custom))
            .isEqualTo(before.replace("browser_tab_open", "browser_page_open"));
        assertThat(jdbc.queryForObject("SELECT content FROM memory_revision WHERE document_key = ? AND revision = 7", String.class, custom))
            .isEqualTo(before);
    }


    @Test
    @DisplayName("이미 형식이 깨진 사이트는 본문과 이력을 그대로 두고 사이트 수만 경고한다")
    void preservesInvalidSite(CapturedOutput output) {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String blocks = PlaybookFormat.documentKey("naver-shopping", "references/blocks.md");
        String access = PlaybookFormat.documentKey("naver-shopping", "references/access.md");
        jdbc.update("DELETE FROM memory WHERE document_key = ?", access);
        var before = jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", blocks);
        var history = jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", blocks);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142809").load().migrate();

        assertThat(jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", blocks)).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", blocks)).isEqualTo(history);
        assertThat(output.getAll()).contains("기존 형식 오류로 보존한 작업 지식 사이트 수=1");
    }


    @Test
    @DisplayName("새 본문 때문에 형식이 깨지면 변경을 중단하고 앞 본문과 이력을 그대로 둔다")
    void rejectsNewInvalidContent() throws Exception {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String key = PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN);
        var before = jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", key);
        var history = jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", key);

        try (var connection = DriverManager.getConnection(url, "sa", "")) {
            assertThatThrownBy(() -> V20261206142809__browser_single_screen_playbooks.apply(connection, Map.of(key, "제목이 없는 본문")))
                .isInstanceOf(IllegalArgumentException.class);
        }

        assertThat(jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", key)).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", key)).isEqualTo(history);
    }


    private static String beforeMigration() {
        String url = "jdbc:h2:mem:screen-guide-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142808").load().migrate();
        return url;
    }
}
