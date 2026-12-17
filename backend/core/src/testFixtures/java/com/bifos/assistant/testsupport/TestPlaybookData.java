package com.bifos.assistant.testsupport;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

/** 파일 형식 검사와 앱 통합 테스트가 함께 쓰는 고정 원문이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestPlaybookData {
    private static final String COMMON = """
        ---
        site: browser
        title: 브라우저 공통
        ---
        ## 먼저 화면 읽기 {#read-first}
        현재 화면을 본다.
        ## 팝업 {#popups}
        닫기 단추를 찾는다.
        ## 막혔을 때 넘기기 {#handoff}
        사용자에게 알린다.
        """;
    private static final String TERMS = """
        ## 약관 {#terms}
        쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요
        """;


    public static Map<String, Map<String, String>> sites() {
        return Map.of(
            "naver-shopping", files("""
                ---
                site: naver-shopping
                title: 네이버 쇼핑
                domains: [pay.naver.com, smartstore.naver.com, shopping.naver.com]
                connector: naver-shopping
                ---
                ## 지난 구매 {#past-purchases}
                주문 목록을 연다.
                ## 상품 비교 {#compare}
                가격을 비교한다.
                """),
            "naver-blog", files("""
                ---
                site: naver-blog
                title: 네이버 블로그
                domains: [blog.naver.com]
                connector: naver-blog
                ---
                ## 글쓰기 {#overview}
                편집기를 연다.
                """),
            "oliveyoung", files(paymentHistory("oliveyoung", "올리브영", "oliveyoung.co.kr")),
            "coupang", files(paymentHistory("coupang", "쿠팡", "coupang.com")));
    }


    private static String paymentHistory(String site, String title, String domain) {
        return """
            ---
            site: %s
            title: %s
            domains: [%s]
            ---
            ## 결제 내역 {#payment-history}
            결제일을 확인한다.
            ## 반품 안내 {#returns}
            반품 방법을 확인한다.
            """.formatted(site, title, domain);
    }


    private static Map<String, String> files(String main) {
        return Map.of(PlaybookFormat.MAIN, main,
            "references/access.md", "## 접근 {#access}\n로그인 상태를 본다.",
            "references/flow.md", "## 흐름 {#screen-flow}\n목록을 연다.",
            "references/blocks.md", "## 막힘 {#blocks}\nnarrow_layout 이면 메뉴를 펼친다.",
            "references/handoff.md", "## 넘기기 {#handoff}\n사용자에게 알린다.");
    }


    public static void seedCommon(JdbcTemplate jdbc) {
        insertMissing(jdbc, PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, COMMON));
    }


    public static void seed(JdbcTemplate jdbc) {
        sites().forEach((site, files) -> insertMissing(jdbc, site, files));
    }


    /** 같은 테스트에서 먼저 채운 파일에는 약관을 한 번만 더하고 편집한 파일은 보존한다. */
    public static void seedTerms(JdbcTemplate jdbc) {
        seed(jdbc);
        String original = sites().get("coupang").get(PlaybookFormat.MAIN);
        jdbc.update("""
            UPDATE memory SET content = ?
             WHERE scope = 'SERVICE' AND collection = 'task-knowledge'
               AND document_key = ? AND revision = 1 AND content = ?
            """, original + TERMS, PlaybookFormat.documentKey("coupang", PlaybookFormat.MAIN), original);
    }


    private static void insertMissing(JdbcTemplate jdbc, String site, Map<String, String> files) {
        PlaybookFormat.parse(site, files);
        files.forEach((path, content) -> {
            String key = PlaybookFormat.documentKey(site, path);
            PlaybookFormat.validateContent(key, content);
            jdbc.update("""
                INSERT INTO memory
                    (scope, collection, entry_type, document_key, title, content, summary, retrieval,
                     always_inject, revision, status, accepted_at, created_at, updated_at)
                SELECT 'SERVICE', 'task-knowledge', 'DOCUMENT', ?, ?, ?, '', 'SEARCH',
                       FALSE, 1, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                 WHERE NOT EXISTS (SELECT 1 FROM memory WHERE scope = 'SERVICE'
                                   AND collection = 'task-knowledge' AND document_key = ?)
                """, key, path, content, key);
        });
    }
}
