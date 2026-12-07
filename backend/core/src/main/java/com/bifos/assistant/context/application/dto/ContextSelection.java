package com.bifos.assistant.context.application.dto;

/**
 * 문맥 항목 하나를 어떤 규칙이 몇 번째로 골랐는지다(ADR-20261015 / memory-eval-gate). 실행 기록의 선택 근거 칸에 그대로 옮긴다.
 *
 * <p>이 Javadoc 이 {@code selector} 값 목록의 단일 소스다. 같은 이름의 규칙을 바꾸면 버전을 올려, 운영 집계가 앞뒤를 가르게 한다.
 *
 * <ul>
 * <li>{@value #ALWAYS_BY_ID}: 항상 층. 그룹 항목 다음 개인 항목을 범위마다 번호 순으로 싣는다
 * <li>{@value #FACTS_RECENT}: 요약 구역. 개인 맥락 주제 문서(기억과 개인 지식 문서)를 최근에 고친 순으로 고르고 번호 순으로 싣는다. 요약이 없으면 주제만 싣는다.
 * 옛 이름 {@code facts-recent-v2} 는 요약 줄이 있는 개인 사실만, v1 은 본문 200자 이하 사실의 본문을 싣던 옛 개인 사실 구역이다
 * <li>{@value #SUMMARY_OVER_BUDGET}: 색인 층 가운데 요약이 있지만 요약 구역 예산을 넘겨 빠진 항목. 질문 점수 근거보다 앞선다
 * <li>{@value #INDEX_BY_ID}: 색인 층. 번호 순으로 싣는다. 질문이 있으면 점수 근거가 없는 항목(점수가 없거나 구역에 실린 항목)에 붙는다
 * <li>{@value #SEARCH_KEYWORD}: 질문과 관련된 기억 구역(지침이 아니라 입력 앞). 키워드 점수 순으로 고르고 그 차례로 싣는다. 순위는 관련 있는 항목 전체 안의 차례다
 * <li>{@value #INDEX_KEYWORD}: 색인 층 가운데 키워드 점수가 있고 구역에 싣지 못한 항목. 순위는 점수 순이고, 색인 글의 차례는 질문과 상관없이 번호 순이다
 * <li>{@value #SEARCH_HYBRID}: 질문과 관련된 기억 구역. 키워드 순위와 의미 순위를 RRF 로 합친 점수 순으로 고른다. 질문 임베딩이 실패하면 {@value #SEARCH_KEYWORD} 로 물러난다
 * <li>{@value #INDEX_HYBRID}: 색인 층 가운데 합친 점수가 있고 구역에 싣지 못한 항목. 순위는 합친 점수 순이고, 색인 글의 차례는 번호 순이다
 * </ul>
 *
 * @param selector 고른 규칙의 이름과 버전. 32자 이하다
 * @param rank 같은 실행의 같은 {@code source} 안에서 고른 순서. 1 부터 센다. 자리가 없어 빠진 항목도 받는다. 요약 구역은 싣는 차례(번호 순)가
 * 아니라 고른 차례(최근에 고친 순)다
 * @param keywordScore 키워드 점수. 점수 없이 고르는 규칙은 null
 * @param semanticScore 의미 점수. 점수 없이 고르는 규칙은 null
 * @param score 합친 점수. 점수 없이 고르는 규칙은 null
 */
public record ContextSelection(String selector, int rank, Double keywordScore, Double semanticScore, Double score) {


    public static final String ALWAYS_BY_ID = "always-id-v1";

    public static final String FACTS_RECENT = "topic-recent-v1";

    public static final String SUMMARY_OVER_BUDGET = "summary-over-budget-v1";

    public static final String INDEX_BY_ID = "index-id-v2";

    public static final String SEARCH_KEYWORD = "search-keyword-v1";

    public static final String INDEX_KEYWORD = "index-keyword-v2";

    public static final String SEARCH_HYBRID = "search-hybrid-v1";

    public static final String INDEX_HYBRID = "index-hybrid-v2";

    /** 질문과 관련된 기억 구역의 규칙에 짝지은 색인의 규칙이다. */
    public static String indexSelectorOf(String searchSelector) {
        if (SEARCH_KEYWORD.equals(searchSelector)) {
            return INDEX_KEYWORD;
        }
        if (SEARCH_HYBRID.equals(searchSelector)) {
            return INDEX_HYBRID;
        }
        throw new IllegalArgumentException("unknown search selector: " + searchSelector);
    }


    /** 점수 없이 순서만으로 고른 근거다. */
    public static ContextSelection ranked(String selector, int rank) {
        return new ContextSelection(selector, rank, null, null, null);
    }
}
