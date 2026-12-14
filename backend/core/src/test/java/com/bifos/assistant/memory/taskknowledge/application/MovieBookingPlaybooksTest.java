package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import db.migration.V20261206142833__movie_booking_playbooks;
import java.sql.DriverManager;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class MovieBookingPlaybooksTest {

    @Test
    @DisplayName("영화관과 KT 영화예매 주소마다 브라우저 요령이 연결되고 약관 안내는 별도 절에 남는다")
    void resolvesCinemaAndMembershipGuides() {
        String url = database();
        Flyway.configure().dataSource(url, "sa", "").target("20261206142833").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        var books = List.of("cgv-co-kr", "lottecinema-co-kr", "megabox-co-kr", "kt-membership").stream()
            .map(site -> read(jdbc, site)).toList();
        assertThat(PlaybookFormat.siteKey("https://cgv.co.kr/", books)).contains("cgv-co-kr");
        assertThat(PlaybookFormat.siteKey("www.lottecinema.co.kr", books)).contains("lottecinema-co-kr");
        assertThat(PlaybookFormat.siteKey("www.megabox.co.kr", books)).contains("megabox-co-kr");
        for (String host : List.of("membership.kt.com", "showmovie.mobile.kt.com")) {
            assertThat(PlaybookFormat.siteKey(host, books)).contains("kt-membership");
        }
        for (Playbook book : books) {
            var browser = PlaybookRoutes.select(new PlaybookSite(book, Map.of()), true).playbook();
            assertThat(browser.sections()).extracting(Playbook.Section::key)
                .contains("browser-search", "browser-showtimes", "browser-seats", "browser-checkout", "browser-bookings");
            var other = book.sections().stream().filter(section -> !section.key().startsWith("browser-")).toList();
            if (List.of("cgv-co-kr", "megabox-co-kr").contains(book.site())) {
                assertThat(other).singleElement().satisfies(section -> {
                    assertThat(section.key()).isEqualTo(PlaybookFormat.TERMS);
                    assertThat(section.body().lines().findFirst().orElseThrow()).contains(book.title(), "약관");
                });
            } else {
                assertThat(other).isEmpty();
            }
        }
    }


    @Test
    @DisplayName("관리자가 보관한 예매 요령을 유지하고 빠진 참조 파일만 다시 채운다")
    void fillsMissingFilesWithoutOverwritingEdits() throws Exception {
        String url = database();
        Flyway.configure().dataSource(url, "sa", "").target("20261206142823").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        try (var connection = DriverManager.getConnection(url, "sa", "")) {
            V20261206142833__movie_booking_playbooks.seed(connection);
        }
        String main = PlaybookFormat.documentKey("cgv-co-kr", PlaybookFormat.MAIN);
        String flow = PlaybookFormat.documentKey("cgv-co-kr", "references/flow.md");
        String original = jdbc.queryForObject("select content from memory where document_key = ?", String.class, flow);
        jdbc.update("delete from memory where document_key = ?", flow);
        jdbc.update("update memory set content = concat(content, ?), revision = 2, retrieval = 'ARCHIVE' where document_key = ?",
            "\n관리자가 확인한 내용\n", main);
        String query = "select id, content, revision, retrieval from memory where document_key = ?";
        var edited = jdbc.queryForMap(query, main);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142833").load().migrate();

        assertThat(jdbc.queryForMap(query, main)).isEqualTo(edited);
        assertThat(jdbc.queryForObject("select content from memory where document_key = ?", String.class, flow)).isEqualTo(original);
    }


    @Test
    @DisplayName("관리자 본문과 새 참조 파일의 절 이름이 겹치면 그 사이트만 건너뛰고 다른 사이트는 채운다")
    void skipsOnlyTheSiteWithConflictingSections() {
        String url = database();
        Flyway.configure().dataSource(url, "sa", "").target("20261206142823").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        String main = PlaybookFormat.documentKey("cgv-co-kr", PlaybookFormat.MAIN);
        String edited = """
            ---
            site: cgv-co-kr
            title: CGV
            domains: [cgv.co.kr]
            ---

            ## 관리자가 남긴 회차 비교 {#browser-showtimes}

            지점과 날짜를 함께 확인한다.
            """;
        jdbc.update("""
            insert into memory
                (scope, collection, entry_type, document_key, title, content, summary, retrieval,
                 always_inject, revision, status, accepted_at, created_at, updated_at)
            values ('SERVICE', 'task-knowledge', 'DOCUMENT', ?, 'PLAYBOOK.md', ?, '', 'SEARCH',
                    false, 2, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, main, edited);

        Flyway.configure().dataSource(url, "sa", "").target("20261206142833").load().migrate();

        assertThat(jdbc.queryForList("select document_key from memory where document_key like 'cgv-co-kr--file--%'", String.class))
            .containsExactly(main);
        assertThat(jdbc.queryForMap("select content, revision from memory where document_key = ?", main))
            .containsEntry("CONTENT", edited).containsEntry("REVISION", 2);
        assertThat(read(jdbc, "lottecinema-co-kr").sections()).extracting(Playbook.Section::key).contains("browser-showtimes");
    }


    private static Playbook read(JdbcTemplate jdbc, String site) {
        Map<String, String> files = new LinkedHashMap<>();
        for (String path : PlaybookFormat.FILES) {
            files.put(path, jdbc.queryForObject("""
                select content from memory where document_key = ? and scope = 'SERVICE' and collection = 'task-knowledge'
                    and entry_type = 'DOCUMENT' and status = 'ACCEPTED' and retrieval = 'SEARCH' and revision = 1
                """, String.class, PlaybookFormat.documentKey(site, path)));
        }
        return PlaybookFormat.parse(site, files);
    }


    private static String database() {
        return "jdbc:h2:mem:movie-booking-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    }
}
