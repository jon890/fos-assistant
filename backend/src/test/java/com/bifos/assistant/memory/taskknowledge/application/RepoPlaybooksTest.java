package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.taskknowledge.application.dto.RepoPlaybook;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

class RepoPlaybooksTest {
    @TempDir
    Path temp;


    @Test
    @DisplayName("사이트 주소를 등록한 호스트와 등록 도메인의 key 로 푼다")
    void resolvesSite() throws Exception {
        var playbooks = new RepoPlaybooks(new PathMatchingResourcePatternResolver());
        assertThat(playbooks.siteKey("https://orders.pay.naver.com/order")).contains("naver-shopping");
        assertThat(playbooks.siteKey("shop.musinsa.com")).contains("musinsa-com");
        assertThat(playbooks.siteKey("foo-co.kr")).hasValueSatisfying(key -> assertThat(key).matches("foo-co-kr-[a-f0-9]{6}"));
        assertThat(playbooks.siteKey("foo.co.kr")).contains("foo-co-kr");
        assertThat(playbooks.siteKey("https://pay.naver.com.example.com")).contains("example-com");
        assertThat(playbooks.siteKey("무신사")).isEmpty();

        var shopping = playbooks.find("naver-shopping").orElseThrow();
        assertThat(shopping.version()).matches("[0-9a-f]{8}");
        assertThat(shopping.sections()).extracting(RepoPlaybook.Section::key).contains("blocks", "screen-flow", "past-purchases");

        assertThat(playbooks.siteKey("https://blog.naver.com/PostWriteForm.naver")).contains("naver-blog");
        assertThat(playbooks.sitesForConnector("naver-blog")).containsExactly("naver-blog");
        assertThat(playbooks.find("naver-blog").orElseThrow().sections()).extracting(RepoPlaybook.Section::key)
            .contains("overview", "access", "screen-flow", "blocks", "handoff");
    }


    @Test
    @DisplayName("올리브영과 쿠팡 playbook 을 사이트 주소로 찾고 결제 내역 절을 읽는다")
    void findsPaymentHistorySites() throws Exception {
        var playbooks = new RepoPlaybooks(new PathMatchingResourcePatternResolver());
        assertThat(playbooks.siteKey("https://www.oliveyoung.co.kr/store/main/main.do")).contains("oliveyoung");
        assertThat(playbooks.siteKey("https://m.oliveyoung.co.kr")).contains("oliveyoung");
        assertThat(playbooks.siteKey("https://login.coupang.com/login")).contains("coupang");
        assertThat(playbooks.siteKey("www.coupang.com")).contains("coupang");
        assertThat(playbooks.siteKey("https://www.coupang.com.example.com")).contains("example-com");

        for (String site : List.of("oliveyoung", "coupang")) {
            var playbook = playbooks.find(site).orElseThrow();
            assertThat(playbook.connector()).isNull();
            assertThat(playbook.sections()).extracting(RepoPlaybook.Section::key)
                .contains("payment-history", "access", "screen-flow", "blocks", "handoff");
            assertThat(playbook.sections()).extracting(RepoPlaybook.Section::body)
                .allSatisfy(body -> assertThat(body).doesNotContainPattern("\\d{2,4}-\\d{3,4}-\\d{4}|@[a-z0-9-]+\\.[a-z]{2,}"));
        }
    }


    @Test
    @DisplayName("참고 파일 누락과 절 key 중복은 기동을 막는다")
    void rejectsInvalidBundle() throws Exception {
        Path site = temp.resolve("playbooks/shop");
        Files.createDirectories(site.resolve("references"));
        Files.writeString(site.resolve("PLAYBOOK.md"), """
            ---
            site: shop
            title: 쇼핑
            domains: [shop.example.com]
            ---

            ## 상품 {#products}
            본문
            """);
        assertThatThrownBy(() -> new RepoPlaybooks(resolver(site))).isInstanceOf(IllegalStateException.class);

        for (String section : List.of("access", "flow", "blocks", "handoff")) {
            Files.writeString(site.resolve("references/" + section + ".md"), "## 상품 {#products}\n본문");
        }
        assertThatThrownBy(() -> new RepoPlaybooks(resolver(site))).isInstanceOf(IllegalStateException.class).hasMessageContaining("#products");
    }


    private static PathMatchingResourcePatternResolver resolver(Path site) {
        return new PathMatchingResourcePatternResolver() {
            @Override
            public Resource[] getResources(String location) throws IOException {
                try (var files = Files.walk(site)) {
                    return files.filter(Files::isRegularFile).map(FileSystemResource::new).toArray(Resource[]::new);
                }
            }
        };
    }
}
