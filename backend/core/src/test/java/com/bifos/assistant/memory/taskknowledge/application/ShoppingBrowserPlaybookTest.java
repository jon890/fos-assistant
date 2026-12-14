package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ShoppingBrowserPlaybookTest {
    private static final String SITE = "naver-shopping";
    private static final String MAIN = PlaybookFormat.documentKey(SITE, PlaybookFormat.MAIN);
    private final String url = "jdbc:h2:mem:shopping-guide-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));


    @Test
    @DisplayName("네이버 쇼핑의 기존 절과 편집 이력을 보존하고 범용 경로에는 화면으로 주문서를 준비하고 결제를 넘기는 절만 준다")
    void addsBrowserSectionsAndKeepsHistory() {
        migrate("20261206142823");
        String edited = main() + "\n관리자가 추가한 안내입니다.\n";
        jdbc.update("UPDATE memory SET content = ?, revision = 7 WHERE document_key = ?", edited, MAIN);
        var before = site();

        migrate("20261206142829");

        var after = site();
        assertThat(after.playbook().sections()).containsAll(before.playbook().sections());
        assertThat(PlaybookRoutes.ordinary(after).playbook().sections()).filteredOn(section -> section.key().equals("terms"))
            .singleElement().satisfies(section -> assertThat(section.body()).contains("로그인", "본인 확인", "결제", "대량 조회"));
        assertThat(jdbc.queryForObject("SELECT content FROM memory_revision WHERE document_key = ? AND revision = 7", String.class, MAIN)).isEqualTo(edited);
        assertThat(jdbc.queryForObject("SELECT revision FROM memory WHERE document_key = ?", Integer.class, MAIN)).isEqualTo(8);
        var sections = PlaybookRoutes.select(after, true).playbook().sections();
        assertThat(sections).extracting(Playbook.Section::key).contains("browser-search", "browser-product", "browser-compare", "browser-history", "browser-checkout", "browser-payment", "browser-access");
        assertThat(sections).allSatisfy(section -> assertThat(section.body()).doesNotContain("search_products", "get_product_detail", "prepare_offer",
            "find_shopping_purchases", "approval_resume", "execute_payment"));
        assertThat(sections).filteredOn(section -> section.key().equals("browser-access")).singleElement()
            .satisfies(section -> assertThat(section.body()).contains("접속이 일시적으로 제한", "확인하지 못한 항목", "반복하지 않는다", "로그인 요청을 보내지 않고"));
        assertThat(sections).filteredOn(section -> section.key().equals("browser-search")).singleElement()
            .satisfies(section -> assertThat(section.body()).contains("네이버플러스 스토어", "새 탭", "browser_page_read"));
        assertThat(sections).filteredOn(section -> section.key().equals("browser-checkout")).singleElement()
            .satisfies(section -> assertThat(section.body()).contains("필수 옵션", "추가 옵션", "같은 탭", "네이버페이"));
        assertThat(sections).filteredOn(section -> section.key().equals("browser-payment")).singleElement()
            .satisfies(section -> assertThat(section.body()).contains("주문상품", "배송지", "결제수단", "결제하기", "payment_handoff", "ORDER_SHEET",
                "payment_orders_report", "결제 단추는 누르지 않는다"));
    }


    @Test
    @DisplayName("관리자가 참고 파일에 먼저 적은 브라우저 요령과 겹치면 본 파일에 중복해서 넣지 않는다")
    void keepsExistingGuide() {
        migrate("20261206142823");
        String before = main();
        String key = PlaybookFormat.documentKey(SITE, "references/flow.md");
        jdbc.update("UPDATE memory SET content = CONCAT(content, ?) WHERE document_key = ?", "\n## 직접 검색 {#browser-search}\n\n관리자 안내\n", key);

        migrate("20261206142829");

        assertThat(main()).isEqualTo(before);
        assertThat(PlaybookRoutes.select(site(), true).playbook().sections()).extracting(Playbook.Section::body).containsExactly("관리자 안내");
    }


    @Test
    @DisplayName("기존 약관 안내는 남겨 두고 브라우저 요령만 더한다")
    void keepsEditedTerms() {
        migrate("20261206142823");
        jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", main() + "\n## 약관 {#terms}\n\n관리자 안내\n", MAIN);

        migrate("20261206142829");

        assertThat(PlaybookRoutes.ordinary(site()).playbook().sections()).filteredOn(section -> section.key().equals("terms"))
            .singleElement().satisfies(section -> assertThat(section.body()).isEqualTo("관리자 안내"));
        assertThat(main()).contains("{#browser-search}");
    }


    @Test
    @DisplayName("관리자가 보관한 쇼핑 본문은 다시 열거나 새 절을 덧붙이지 않는다")
    void skipsArchivedGuide() {
        migrate("20261206142823");
        String before = main();
        jdbc.update("UPDATE memory SET retrieval = 'ARCHIVE' WHERE document_key = ?", MAIN);

        migrate("20261206142829");

        assertThat(jdbc.queryForMap("SELECT content, retrieval FROM memory WHERE document_key = ?", MAIN))
            .containsEntry("CONTENT", before).containsEntry("RETRIEVAL", "ARCHIVE");
    }


    private void migrate(String version) {
        Flyway.configure().dataSource(url, "sa", "").target(version).load().migrate();
    }


    private String main() {
        return jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, MAIN);
    }


    private PlaybookSite site() {
        Map<String, String> files = new HashMap<>();
        for (String path : PlaybookFormat.FILES) {
            files.put(path, jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, PlaybookFormat.documentKey(SITE, path)));
        }
        return new PlaybookSite(PlaybookFormat.parse(SITE, files), Map.of());
    }
}
