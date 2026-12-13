package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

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

class MusinsaAnd29cmPlaybooksTest {
    private static final String VERSION = "20261206142827";


    @Test
    @DisplayName("무신사와 29CM의 기존 사이트 키로 검색부터 주문 확인까지 읽고 약관 첫 줄에서 접속 제한의 범위를 확인한다")
    void seedsShoppingGuidesAndTerms() {
        var source = database();
        Flyway.configure().dataSource(source).target(VERSION).load().migrate();
        var jdbc = new JdbcTemplate(source);
        var books = List.of(read(jdbc, "musinsa-com"), read(jdbc, "29cm-co-kr"));
        for (Playbook book : books) {
            String host = "www." + book.domains().getFirst();
            assertThat(PlaybookFormat.siteKey(host, books)).contains(book.site());
            assertThat(PlaybookFormat.siteKey(host, List.of())).contains(book.site());
            assertThat(book.sections()).extracting(Playbook.Section::key)
                .contains("browser-search", "browser-access", "browser-product", "browser-blocks", "browser-checkout", "browser-orders");
            assertThat(book.sections()).filteredOn(section -> PlaybookFormat.TERMS.equals(section.key()))
                .singleElement().satisfies(section -> {
                    assertThat(section.body().lines().findFirst().orElseThrow()).startsWith(book.title()).contains("사전 협의", "동의", "데이터", "추출", "접속");
                    assertThat(section.body()).contains("제11조 제2항 제9호", "12월 1일 공지");
                });
        }
    }


    @Test
    @DisplayName("관리자가 먼저 고쳐 보관한 파일의 내용과 버전을 유지하고 빠진 참고 파일만 채운다")
    void preservesExistingFileWhileCompletingGuide() {
        var source = database();
        Flyway.configure().dataSource(source).target("20261206142823").load().migrate();
        var jdbc = new JdbcTemplate(source);
        String key = PlaybookFormat.documentKey("musinsa-com", "references/access.md");
        String edited = "## 접근 {#browser-access}\n\n관리자가 고친 안내다.\n";
        jdbc.update("""
            INSERT INTO memory
                (scope, collection, entry_type, document_key, title, content, summary, retrieval,
                 always_inject, revision, status, accepted_at, created_at, updated_at)
            VALUES ('SERVICE', 'task-knowledge', 'DOCUMENT', ?, 'references/access.md', ?, '', 'ARCHIVE',
                    FALSE, 2, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, key, edited);
        var flyway = Flyway.configure().dataSource(source).target(VERSION).load();
        flyway.migrate();
        flyway.migrate();

        assertThat(jdbc.queryForMap("select content, revision, retrieval from memory where document_key = ?", key))
            .containsEntry("CONTENT", edited).containsEntry("REVISION", 2).containsEntry("RETRIEVAL", "ARCHIVE");
        assertThat(read(jdbc, "musinsa-com").title()).isEqualTo("무신사");
    }


    private static DriverManagerDataSource database() {
        return new DriverManagerDataSource("jdbc:h2:mem:shopping-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    }


    private static Playbook read(JdbcTemplate jdbc, String site) {
        Map<String, String> files = new LinkedHashMap<>();
        for (String file : PlaybookFormat.FILES) {
            files.put(file, jdbc.queryForObject("select content from memory where scope = 'SERVICE' and collection = 'task-knowledge' and document_key = ?",
                String.class, PlaybookFormat.documentKey(site, file)));
        }
        return PlaybookFormat.parse(site, files);
    }
}
