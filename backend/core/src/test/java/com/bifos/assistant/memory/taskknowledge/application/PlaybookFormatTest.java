package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlaybookFormatTest {

    private static List<Playbook> examples() {
        return List.of(
            PlaybookFormat.parse("naver-shopping", files("naver-shopping", "pay.naver.com, smartstore.naver.com", "past-purchases", "naver-shopping")),
            PlaybookFormat.parse("naver-blog", files("naver-blog", "blog.naver.com", "overview", "naver-blog")),
            PlaybookFormat.parse("oliveyoung", files("oliveyoung", "oliveyoung.co.kr", "payment-history", null)),
            PlaybookFormat.parse("coupang", files("coupang", "coupang.com", "payment-history", null)));
    }


    private static Map<String, String> files(String site, String domains, String section, String connector) {
        String main = """
            ---
            site: %s
            title: 예시
            domains: [%s]
            %s---
            ## 첫 화면 {#%s}
            메뉴를 연다.
            """.formatted(site, domains, connector == null ? "" : "connector: " + connector + "\n", section);
        return Map.of(PlaybookFormat.MAIN, main,
            "references/access.md", "## 접근 {#access}\n로그인 상태를 본다.",
            "references/flow.md", "## 흐름 {#screen-flow}\n목록을 연다.",
            "references/blocks.md", "## 막힘 {#blocks}\n화면을 확인한다.",
            "references/handoff.md", "## 넘기기 {#handoff}\n사용자에게 알린다.");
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
        var playbooks = examples();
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
        var playbooks = examples();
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


    @Test
    @DisplayName("브라우저 공통 요령은 PLAYBOOK.md 하나와 site, title 만 받고 사이트 key 로는 그대로 푼다")
    void parsesCommonFormat() {
        String main = """
            ---
            site: browser
            title: 브라우저 공통
            ---

            ## 먼저 화면 읽기 {#read-first}
            본문
            """;
        Playbook common = PlaybookFormat.parse(PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, main));

        assertThat(common.common()).isTrue();
        assertThat(common.domains()).isEmpty();
        assertThat(common.connector()).isNull();
        assertThat(PlaybookFormat.siteKey(" Browser ", examples())).contains(PlaybookFormat.COMMON);
        assertThatThrownBy(() -> PlaybookFormat.parse(PlaybookFormat.COMMON,
            Map.of(PlaybookFormat.MAIN, main.replace("title: 브라우저 공통\n", "title: 브라우저 공통\ndomains: [example.com]\n"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PlaybookFormat.parse(PlaybookFormat.COMMON,
            Map.of(PlaybookFormat.MAIN, main, "references/access.md", "## 접근 {#access}\n본문")))
                .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("절 key all 은 공통 요령 안에서만 예약되고, 전에 저장한 사이트 파일의 all 절과 막힘 제안의 절 확인은 그대로 받는다")
    void reservesAllSection() {
        String main = "---\nsite: browser\ntitle: 브라우저 공통\n---\n\n## 전체 {#all}\n본문\n";

        assertThatThrownBy(() -> PlaybookFormat.parse(PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, main)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(PlaybookFormat.validSection(PlaybookFormat.ALL)).isTrue();
        Map<String, String> site = new LinkedHashMap<>(files("coupang", "coupang.com", "payment-history", null));
        site.put("references/handoff.md", site.get("references/handoff.md") + "\n## 전체 흐름 {#all}\n\n관리자가 전에 남긴 절이다.\n");
        assertThat(PlaybookFormat.parse("coupang", site).sections()).extracting(Playbook.Section::key).contains(PlaybookFormat.ALL);
    }
}
