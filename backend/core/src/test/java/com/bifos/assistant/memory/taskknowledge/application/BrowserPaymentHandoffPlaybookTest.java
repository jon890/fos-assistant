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
 * 브라우저 공통 요령에 결제 넘기기 절이 더해지고, 관리자가 편집한 본문은 그대로인지 실제 Flyway 로 본다
 * (docs/features/connectors/payment-handoff/design.md 의 「확정 단추(REQ5)와 팝업(REQ6)」 과 「내역 대조와 날짜만 보이는 주문」).
 */
@ExtendWith(OutputCaptureExtension.class)
class BrowserPaymentHandoffPlaybookTest {

    private static final String COMMON = PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN);


    @Test
    @DisplayName("배포 그대로인 브라우저 공통 요령에 결제 넘기기 절을 더하고 앞 절은 그대로 두며 앞 본문을 이력에 둔다")
    void replacesShippedCommon() {
        String url = beforeMigration();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        var before = jdbc.queryForMap("SELECT content, revision FROM memory WHERE document_key = ?", COMMON);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142821").load().migrate();

        String after = jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, COMMON);
        assertThat(after).startsWith((String)before.get("CONTENT")).contains("{#payment}", "`payment_handoff`", "`payment_orders_report`",
            "`payment_handoff_open`", "`payment_popup_refused`", "결제 단추를 누르지 않고");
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

        Flyway.configure().dataSource(url, "sa", "").target("20261206142821").load().migrate();

        assertThat(jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, COMMON)).isEqualTo(edited);
        assertThat(jdbc.queryForList("SELECT revision FROM memory_revision WHERE document_key = ? ORDER BY revision", COMMON)).isEqualTo(history);
        assertThat(output.getAll()).contains("편집돼 그대로 둔 작업 지식 파일 수=1");
    }


    private static String beforeMigration() {
        String url = "jdbc:h2:mem:browser-payment-handoff-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("20261206142819").load().migrate();
        return url;
    }
}
