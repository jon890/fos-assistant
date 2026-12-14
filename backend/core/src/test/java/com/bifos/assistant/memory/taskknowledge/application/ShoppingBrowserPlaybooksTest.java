package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ShoppingBrowserPlaybooksTest {
    private static final String FLOW = "references/flow.md";
    private final DriverManagerDataSource database = new DriverManagerDataSource(
        "jdbc:h2:mem:shopping-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    private final JdbcTemplate jdbc = new JdbcTemplate(database);


    @Test
    @DisplayName("두 쇼핑몰에서 검색부터 주문 결과까지 읽을 수 있고 쿠팡 약관과 이전 흐름의 이력이 남는다")
    void seedsBrowserSectionsAndPreservesTerms() {
        migrate("20261206142829");
        String terms = content("coupang", PlaybookFormat.MAIN);
        Map<String, String> before = Map.of("oliveyoung", content("oliveyoung", FLOW), "coupang", content("coupang", FLOW));

        migrate("20261206142831");

        assertThat(content("coupang", PlaybookFormat.MAIN)).isEqualTo(terms).contains("{#terms}");
        before.forEach((site, original) -> {
            Map<String, String> files = new HashMap<>();
            PlaybookFormat.FILES.forEach(path -> files.put(path, content(site, path)));
            var book = PlaybookFormat.parse(site, files);
            var current = new PlaybookSite(book, Map.of());
            assertThat(PlaybookRoutes.select(current, false).playbook().sections()).extracting(Playbook.Section::key)
                .contains("screen-flow", "payment-history");
            var sections = PlaybookRoutes.ordinary(current).playbook().sections();
            assertThat(sections).filteredOn(section -> section.key().startsWith("browser-"))
                .containsExactlyElementsOf(PlaybookRoutes.select(current, true).playbook().sections());
            assertThat(sections).extracting(Playbook.Section::key).contains("browser-search", "browser-product", "browser-checkout", "browser-orders");
            if (site.equals("coupang")) {
                assertThat(sections).extracting(Playbook.Section::key).contains(PlaybookFormat.TERMS, "browser-terms");
                assertThat(sections).filteredOn(section -> section.key().equals("browser-terms")).singleElement()
                    .satisfies(section -> assertThat(section.body()).contains("사전 서면 승인", "로그인", "본인 확인", "결제", "대량 조회"));
            }
            assertThat(sections).filteredOn(section -> section.key().equals("browser-checkout")).singleElement()
                .satisfies(section -> assertThat(section.body()).contains("payment_handoff", "ORDER_SHEET"));
            assertThat(history(site)).endsWith(original);
        });
    }


    @Test
    @DisplayName("관리자가 흐름을 고쳤거나 다른 파일에 같은 절을 만들었다면 두 사이트 모두 원문과 이력을 보존한다")
    void keepsEditedAndConflictingFiles() {
        migrate("20261206142829");
        String edited = content("oliveyoung", FLOW) + "\n관리자가 직접 적은 안내\n";
        String other = content("coupang", PlaybookFormat.MAIN) + "\n## 기존 상품 요령 {#browser-product}\n\n관리자 안내\n";
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", edited, PlaybookFormat.documentKey("oliveyoung", FLOW));
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", other, PlaybookFormat.documentKey("coupang", PlaybookFormat.MAIN));
        String original = content("coupang", FLOW);
        var editedHistory = history("oliveyoung");
        var originalHistory = history("coupang");

        migrate("20261206142831");

        assertThat(content("oliveyoung", FLOW)).isEqualTo(edited);
        assertThat(content("coupang", FLOW)).isEqualTo(original);
        assertThat(content("coupang", PlaybookFormat.MAIN)).isEqualTo(other);
        assertThat(history("oliveyoung")).isEqualTo(editedHistory);
        assertThat(history("coupang")).isEqualTo(originalHistory);
    }


    @Test
    @DisplayName("관리자가 화면 흐름 절을 다른 파일로 옮겼다면 그 사이트만 건너뛰고 다른 사이트를 갱신한다")
    void skipsSiteWithRelocatedScreenFlow() {
        migrate("20261206142829");
        String moved = content("oliveyoung", PlaybookFormat.MAIN) + "\n" + content("oliveyoung", FLOW);
        String edited = "## 관리자가 적은 흐름 {#custom-flow}\n\n관리자 안내\n";
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", moved, PlaybookFormat.documentKey("oliveyoung", PlaybookFormat.MAIN));
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", edited, PlaybookFormat.documentKey("oliveyoung", FLOW));
        var previousHistory = history("oliveyoung");

        migrate("20261206142831");

        assertThat(content("oliveyoung", PlaybookFormat.MAIN)).isEqualTo(moved);
        assertThat(content("oliveyoung", FLOW)).isEqualTo(edited);
        assertThat(history("oliveyoung")).isEqualTo(previousHistory);
        assertThat(content("coupang", FLOW)).contains("{#browser-search}");
    }


    @Test
    @DisplayName("보관한 사이트는 그대로 두고 다른 사이트의 화면 흐름만 갱신한다")
    void skipsArchivedSiteIndependently() {
        migrate("20261206142829");
        String original = content("oliveyoung", FLOW);
        jdbc.update("UPDATE memory SET retrieval = 'ARCHIVE' WHERE document_key = ?", PlaybookFormat.documentKey("oliveyoung", PlaybookFormat.MAIN));

        migrate("20261206142831");

        assertThat(content("oliveyoung", FLOW)).isEqualTo(original);
        assertThat(content("coupang", FLOW)).contains("{#browser-search}");
    }


    private void migrate(String version) {
        Flyway.configure().dataSource(database).target(version).load().migrate();
    }


    private String content(String site, String path) {
        return jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, PlaybookFormat.documentKey(site, path));
    }


    private List<String> history(String site) {
        return jdbc.queryForList("SELECT content FROM memory_revision WHERE document_key = ? ORDER BY revision", String.class, PlaybookFormat.documentKey(site, FLOW));
    }
}
