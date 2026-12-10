package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 브라우저 공통 요령의 「먼저 화면 읽기」 절이 "주소를 받았으면 그 주소부터 연다" 는 차례로 바뀌고, 관리자가 편집한 본문은 그대로인지 실제 Flyway 로
 * 본다(docs/features/browser/agent-browser/design.md 의 「빈 화면」).
 */
@ExtendWith(OutputCaptureExtension.class)
class BrowserOpenFirstPlaybookTest {

    private static final String COMMON = PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN);


    @Test
    @DisplayName("배포 그대로인 브라우저 공통 요령은 주소를 받으면 읽기 전에 먼저 열라는 차례로 바꾸고 앞 본문을 이력에 둔다")
    void replacesShippedCommon() {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        var before = jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", COMMON);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142814").load().migrate();

        String after = jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, COMMON);
        assertThat(after).contains("{#read-first}", "지금 화면을 먼저 읽지 않고 `browser_page_open` 으로 그 주소부터 연 뒤", "`no_page_open`",
            "열어 달라고 하지 않는다");
        assertThat(after.indexOf("`browser_page_open` 으로 그 주소부터")).isLessThan(after.indexOf("이미 열린 화면에서 이어 갈 때는"));
        assertThat(jdbc.queryForObject("SELECT revision FROM memory WHERE document_key = ?", Integer.class, COMMON))
            .isEqualTo((Integer)before.get("REVISION") + 1);
        assertThat(jdbc.queryForObject("SELECT content FROM memory_revision WHERE document_key = ? AND revision = ?", String.class, COMMON,
            before.get("REVISION"))).isEqualTo(before.get("CONTENT"));
    }


    @Test
    @DisplayName("관리자가 편집한 브라우저 공통 요령은 본문과 이력을 그대로 두고 수만 경고한다")
    void keepsEditedCommon(CapturedOutput output) {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String edited = jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, COMMON) + "\n관리자 안내 한 줄\n";
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", edited, COMMON);
        var history = jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", COMMON);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142814").load().migrate();

        assertThat(jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, COMMON)).isEqualTo(edited);
        assertThat(jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", COMMON)).isEqualTo(history);
        assertThat(output.getAll()).contains("편집돼 그대로 둔 작업 지식 파일 수=1");
    }


    private static String beforeMigration() {
        String url = "jdbc:h2:mem:browser-open-first-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142813").load().migrate();
        return url;
    }
}
