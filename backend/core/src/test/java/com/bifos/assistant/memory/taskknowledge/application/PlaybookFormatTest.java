package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import db.migration.V20261206142728__SeedServicePlaybooks;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlaybookFormatTest {

    private static List<Playbook> seed() {
        return V20261206142728__SeedServicePlaybooks.originals().entrySet().stream()
            .map(entry -> PlaybookFormat.parse(entry.getKey(), entry.getValue())).toList();
    }


    @Test
    @DisplayName("도로명 주소와 주문번호는 거절하고 횟수와 단계가 있는 화면 안내는 받는다")
    void separatesPrivateReferencesFromInstructions() {
        assertThat(List.of("예시로 25", "예시길 35 번지", "Order number TEST-123456", "order #1234567", "Tracking ID TEST-123456"))
            .allMatch(PlaybookFormat::containsPrivateData);
        assertThat(List.of("탭으로 2 번 눌러 이동한다", "메뉴로 3 단계에서 돌아온다"))
            .noneMatch(PlaybookFormat::containsPrivateData);
    }


    @Test
    @DisplayName("사이트 주소를 등록한 호스트와 등록 도메인의 key 로 푼다")
    void resolvesSite() throws Exception {
        var playbooks = seed();
        assertThat(PlaybookFormat.siteKey("https://orders.pay.naver.com/order", playbooks)).contains("naver-shopping");
        assertThat(PlaybookFormat.siteKey("shop.musinsa.com", playbooks)).contains("musinsa-com");
        assertThat(PlaybookFormat.siteKey("foo-co.kr", playbooks)).hasValueSatisfying(key -> assertThat(key).matches("foo-co-kr-[a-f0-9]{6}"));
        assertThat(PlaybookFormat.siteKey("foo.co.kr", playbooks)).contains("foo-co-kr");
        assertThat(PlaybookFormat.siteKey("https://pay.naver.com.example.com", playbooks)).contains("example-com");
        assertThat(PlaybookFormat.siteKey("무신사", playbooks)).isEmpty();

        var shopping = playbooks.stream().filter(candidate -> candidate.site().equals("naver-shopping")).findFirst().orElseThrow();
        assertThat(shopping.sections()).extracting(Playbook.Section::key).contains("blocks", "screen-flow", "past-purchases");

        assertThat(PlaybookFormat.siteKey("https://blog.naver.com/PostWriteForm.naver", playbooks)).contains("naver-blog");
        assertThat(playbooks.stream().filter(candidate -> "naver-blog".equals(candidate.connector())).map(Playbook::site))
            .containsExactly("naver-blog");
        assertThat(playbooks.stream().filter(candidate -> candidate.site().equals("naver-blog")).findFirst().orElseThrow().sections()).extracting(Playbook.Section::key)
            .contains("overview", "access", "screen-flow", "blocks", "handoff");
    }


    @Test
    @DisplayName("올리브영과 쿠팡 playbook 을 사이트 주소로 찾고 결제 내역 절을 읽는다")
    void findsPaymentHistorySites() throws Exception {
        var playbooks = seed();
        assertThat(PlaybookFormat.siteKey("https://www.oliveyoung.co.kr/store/main/main.do", playbooks)).contains("oliveyoung");
        assertThat(PlaybookFormat.siteKey("https://m.oliveyoung.co.kr", playbooks)).contains("oliveyoung");
        assertThat(PlaybookFormat.siteKey("https://login.coupang.com/login", playbooks)).contains("coupang");
        assertThat(PlaybookFormat.siteKey("www.coupang.com", playbooks)).contains("coupang");
        assertThat(PlaybookFormat.siteKey("https://www.coupang.com.example.com", playbooks)).contains("example-com");

        for (String site : List.of("oliveyoung", "coupang")) {
            var playbook = playbooks.stream().filter(candidate -> candidate.site().equals(site)).findFirst().orElseThrow();
            assertThat(playbook.connector()).isNull();
            assertThat(playbook.sections()).extracting(Playbook.Section::key)
                .contains("payment-history", "access", "screen-flow", "blocks", "handoff");
            assertThat(playbook.sections()).extracting(Playbook.Section::body)
                .allSatisfy(body -> assertThat(body).doesNotContainPattern("\\d{2,4}-\\d{3,4}-\\d{4}|@[a-z0-9-]+\\.[a-z]{2,}"));
        }
    }


    @Test
    @DisplayName("참고 파일 누락과 절 key 중복은 기동을 막는다")
    void rejectsInvalidBundle() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("PLAYBOOK.md", """
            ---
            site: shop
            title: 쇼핑
            domains: [shop.example.com]
            ---

            ## 상품 {#products}
            본문
            """);
        assertThatThrownBy(() -> PlaybookFormat.parse("shop", files)).isInstanceOf(IllegalArgumentException.class);

        for (String path : PlaybookFormat.FILES.subList(1, PlaybookFormat.FILES.size())) {
            files.put(path, "## 상품 {#products}\n본문");
        }
        assertThatThrownBy(() -> PlaybookFormat.parse("shop", files))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("#products");
    }
}
