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
 * 쿠팡 작업 지식의 접근 절이 로그인 주소와 "화면을 열기 전에 로그인 알림 도구를 부른다" 는 차례로 바뀌고, 관리자가 편집한 본문은 그대로인지 실제 Flyway 로
 * 본다(docs/features/browser/in-chat-login/design.md 의 「PR10 저장한 로그인 먼저」).
 */
@ExtendWith(OutputCaptureExtension.class)
class CoupangLoginPlaybookTest {

    private static final String ACCESS = PlaybookFormat.documentKey("coupang", "references/access.md");


    @Test
    @DisplayName("배포 그대로인 쿠팡 접근 절은 로그인 주소와 먼저 알리는 차례로 바꾸고, 넘기기를 막던 문장을 지우며 앞 본문을 이력에 둔다")
    void replacesShippedAccess() {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        var before = jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", ACCESS);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142813").load().migrate();

        assertThat(jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, ACCESS))
            .contains("https://login.coupang.com/login/login.pang", "browser_login_needed", "`url`", "열기 전에", "not_login", "{#access}")
            .doesNotContain("로그인 화면이 보이면 에이전트 브라우저 도구가");
        assertThat(jdbc.queryForObject("SELECT revision FROM memory WHERE document_key = ?", Integer.class, ACCESS))
            .isEqualTo((Integer)before.get("REVISION") + 1);
        assertThat(jdbc.queryForObject("SELECT content FROM memory_revision WHERE document_key = ? AND revision = ?", String.class, ACCESS,
            before.get("REVISION"))).isEqualTo(before.get("CONTENT"));
    }


    @Test
    @DisplayName("관리자가 편집한 쿠팡 접근 절은 본문과 이력을 그대로 두고 수만 경고한다")
    void keepsEditedAccess(CapturedOutput output) {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String edited = jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, ACCESS) + "\n관리자 안내 한 줄\n";
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", edited, ACCESS);
        var history = jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", ACCESS);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142813").load().migrate();

        assertThat(jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, ACCESS)).isEqualTo(edited);
        assertThat(jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", ACCESS)).isEqualTo(history);
        assertThat(output.getAll()).contains("편집돼 그대로 둔 작업 지식 파일 수=1");
    }


    private static String beforeMigration() {
        String url = "jdbc:h2:mem:coupang-login-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142810").load().migrate();
        return url;
    }
}
