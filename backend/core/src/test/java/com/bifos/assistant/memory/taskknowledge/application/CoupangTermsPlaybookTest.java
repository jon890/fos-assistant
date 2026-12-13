package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 쿠팡 공용 playbook 에 약관 절을 덧붙이는 마이그레이션을 실제 Flyway 경로로 본다(docs/features/browser/login-keep/design.md 「약관 안내」). */
class CoupangTermsPlaybookTest {
    /** 이 마이그레이션 바로 앞 버전이다. */
    private static final String BEFORE = "20261206142818";
    private static final String MAIN = PlaybookFormat.documentKey("coupang", PlaybookFormat.MAIN);


    @Test
    @DisplayName("쿠팡 본 파일에 약관 절을 한 번 덧붙이고, 절 본문 첫 줄이 사용자에게 보일 안내 문장으로 읽힌다")
    void appendsTermsSectionOnce() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        var before = jdbc.queryForMap("select id, content, revision from memory where document_key = ?", MAIN);

        Flyway.configure().dataSource(url, "sa", "").load().migrate();
        Flyway.configure().dataSource(url, "sa", "").load().migrate();

        var after = jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN);
        String content = (String)after.get("CONTENT");
        assertThat(content).startsWith(((String)before.get("CONTENT")).stripTrailing()).contains("## 약관 {#terms}");
        assertThat(content.split("\\{#terms\\}", -1)).as("한 번만 덧붙인다").hasSize(2);
        assertThat(after.get("REVISION")).isEqualTo((Integer)before.get("REVISION") + 1);
        assertThat(jdbc.queryForObject("select content from memory_revision where memory_id = ? and revision = ?", String.class,
            before.get("ID"), before.get("REVISION"))).as("덧붙이기 전 본문을 버전 기록에 남긴다").isEqualTo(before.get("CONTENT"));

        Map<String, String> files = new LinkedHashMap<>();
        for (String file : PlaybookFormat.FILES) {
            files.put(file, jdbc.queryForObject("select content from memory where document_key = ?", String.class,
                PlaybookFormat.documentKey("coupang", file)));
        }
        Playbook playbook = PlaybookFormat.parse("coupang", files);
        assertThat(playbook.sections()).filteredOn(section -> PlaybookFormat.TERMS.equals(section.key()))
            .singleElement().satisfies(section -> assertThat(section.body().lines().findFirst())
                .contains("쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요"));
    }


    @Test
    @DisplayName("관리자가 약관 절을 참고 파일에 먼저 넣었으면 본 파일의 본문과 버전을 바꾸지 않는다")
    void keepsSectionAlreadyInAnyFile() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        String access = PlaybookFormat.documentKey("coupang", "references/access.md");
        String edited = jdbc.queryForObject("select content from memory where document_key = ?", String.class, access)
            + "\n## 약관 {#terms}\n\n관리자가 먼저 적은 절이다.\n";
        jdbc.update("update memory set content = ? where document_key = ?", edited, access);
        var before = jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN);

        Flyway.configure().dataSource(url, "sa", "").load().migrate();

        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN)).isEqualTo(before);
    }


    @Test
    @DisplayName("관리자가 보관한 쿠팡 본 파일에는 약관 절을 덧붙이지 않는다")
    void skipsArchivedMain() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        jdbc.update("update memory set retrieval = 'ARCHIVE' where document_key = ?", MAIN);
        var before = jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN);

        Flyway.configure().dataSource(url, "sa", "").load().migrate();

        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN)).isEqualTo(before);
    }


    @Test
    @DisplayName("덧붙인 결과가 작업 지식 형식에 맞지 않으면 기동을 멈추지 않고 쿠팡 본문을 그대로 둔다")
    void skipsWhenPlaybookWouldBreak() {
        String url = database();
        var jdbc = jdbc(url);
        Flyway.configure().dataSource(url, "sa", "").target(BEFORE).load().migrate();
        // 참고 파일 하나가 빠진 사이트는 파일 묶음 검사를 통과하지 못한다
        jdbc.update("delete from memory where document_key = ?", PlaybookFormat.documentKey("coupang", "references/access.md"));
        var before = jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN);

        Flyway.configure().dataSource(url, "sa", "").load().migrate();

        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", MAIN)).isEqualTo(before);
    }


    private static String database() {
        return "jdbc:h2:mem:coupang-terms-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    }


    private static JdbcTemplate jdbc(String url) {
        return new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    }
}
