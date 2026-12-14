package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class Gov24PlaybookTest {
    private static final String SITE = "gov24";
    private static final String VERSION = "20261206142830";
    private final DriverManagerDataSource database = new DriverManagerDataSource(
        "jdbc:h2:mem:gov24-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    private final JdbcTemplate jdbc = new JdbcTemplate(database);


    @Test
    @DisplayName("일반 대화에서 정부24 첫 화면과 로그인 화면의 발급 요령과 약관 안내를 함께 읽는다")
    void seedsIssuanceGuideAndTerms() {
        var flyway = Flyway.configure().dataSource(database).target(VERSION).load();
        flyway.migrate();
        flyway.migrate();

        Map<String, String> files = new LinkedHashMap<>();
        for (String path : PlaybookFormat.FILES) {
            files.put(path, jdbc.queryForObject("""
                SELECT content FROM memory WHERE scope = 'SERVICE' AND collection = 'task-knowledge'
                  AND entry_type = 'DOCUMENT' AND status = 'ACCEPTED' AND retrieval = 'SEARCH'
                  AND document_key = ? AND title = ? AND revision = 1
                """, String.class, PlaybookFormat.documentKey(SITE, path), path));
        }
        Playbook book = PlaybookFormat.parse(SITE, files);
        assertThat(PlaybookFormat.siteKey("www.gov.kr", List.of(book))).contains(SITE);
        assertThat(PlaybookFormat.siteKey("https://plus.gov.kr/login/", List.of(book))).contains(SITE);
        var sections = PlaybookRoutes.ordinary(new PlaybookSite(book, Map.of())).playbook().sections();
        assertThat(sections).extracting(Playbook.Section::key)
            .contains("browser-issue", "browser-auth", "browser-options", "browser-blocks", "browser-result", PlaybookFormat.TERMS);
        assertThat(sections).filteredOn(section -> "browser-auth".equals(section.key())).singleElement()
            .satisfies(section -> assertThat(section.body()).contains("browser_simple_auth_request", "entry_opened", "browser_page_read"));
        assertThat(sections).filteredOn(section -> PlaybookFormat.TERMS.equals(section.key())).singleElement()
            .satisfies(section -> assertThat(section.body().lines().findFirst().orElseThrow()).contains("정부24", "사전 허락", "로그인", "이용이 제한"));
    }


    @Test
    @DisplayName("관리자가 등록 도메인으로 먼저 만든 정부24 파일을 보관했으면 같은 사이트를 다시 만들지 않는다")
    void preservesArchivedDomainPlaybook() {
        Flyway.configure().dataSource(database).target("20261206142824").load().migrate();
        String key = PlaybookFormat.documentKey("gov-kr", PlaybookFormat.MAIN);
        jdbc.update("""
            INSERT INTO memory
                (scope, collection, entry_type, document_key, title, content, summary, retrieval,
                 always_inject, revision, status, accepted_at, created_at, updated_at)
            VALUES ('SERVICE', 'task-knowledge', 'DOCUMENT', ?, ?, '관리자 원문', '', 'ARCHIVE',
                    FALSE, 2, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, key, PlaybookFormat.MAIN);

        Flyway.configure().dataSource(database).target(VERSION).load().migrate();

        assertThat(jdbc.queryForMap("SELECT content, revision, retrieval FROM memory WHERE document_key = ?", key))
            .containsEntry("CONTENT", "관리자 원문").containsEntry("REVISION", 2).containsEntry("RETRIEVAL", "ARCHIVE");
        assertThat(jdbc.queryForList("SELECT document_key FROM memory WHERE document_key LIKE 'gov24--file--%'")).isEmpty();
    }
}
