package com.bifos.assistant.memory.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 질문과 글의 키워드 관련도를 BM25 로 센다(ADR-20261015 / memory-hybrid-selection). 기억 검색과 지난 대화 찾기가 이 식 하나를 함께 쓴다.
 *
 * <p>글을 하나씩 {@link #add} 하면 질문 토큰의 횟수와 글 길이만 남기고 본문은 갖지 않는다. N 과 평균 길이는 더한 글 전체로 센다.
 *
 * @param <T> 글을 가리키는 값
 */
public final class Bm25<T> {
    private static final double K1 = 1.2;
    private static final double B = 0.75;

    private final Set<String> queryTokens;
    private final Map<String, Integer> documentFrequency = new HashMap<>();
    private final List<Entry<T>> matched = new ArrayList<>();
    private int documents;
    private long totalLength;


    /** @param question 질문. {@link KoreanBigramTokenizer#tokens} 로 쪼갠다 */
    public Bm25(String question) {
        this.queryTokens = KoreanBigramTokenizer.tokens(question);
    }


    /** 질문에 셀 토큰이 없는가. 없으면 어느 글도 맞지 않는다. */
    public boolean blank() {
        return queryTokens.isEmpty();
    }


    public void add(T key, String text) {
        KoreanBigramTokenizer.TermMatches terms = KoreanBigramTokenizer.documentMatches(text, queryTokens);
        documents++;
        totalLength += terms.length();
        terms.frequencies().keySet().forEach(token -> documentFrequency.merge(token, 1, Integer::sum));
        if (!terms.frequencies().isEmpty()) {
            matched.add(new Entry<>(key, terms.frequencies(), terms.length()));
        }
    }


    /** 질문 토큰 가운데 {@code minCoverage} 이상을 가진 글의 점수다. 더한 순서이고 정렬하지 않는다. */
    public List<Score<T>> scores(double minCoverage) {
        double averageLength = documents == 0 ? 1.0 : Math.max(1.0, (double)totalLength / documents);
        List<Score<T>> scores = new ArrayList<>();
        for (Entry<T> entry : matched) {
            double coverage = (double)entry.frequencies().size() / queryTokens.size();
            if (coverage < minCoverage) {
                continue;
            }
            double bm25 = 0;
            for (String token : queryTokens) {
                Integer frequency = entry.frequencies().get(token);
                if (frequency == null) {
                    continue;
                }
                int df = documentFrequency.get(token);
                double idf = Math.log(1 + (documents - df + 0.5) / (df + 0.5));
                bm25 += idf * frequency * (K1 + 1) / (frequency + K1 * (1 - B + B * entry.length() / averageLength));
            }
            scores.add(new Score<>(entry.key(), bm25, coverage));
        }
        return scores;
    }


    /**
     * 글 하나의 점수다.
     *
     * @param coverage 질문 토큰 가운데 그 글에 있는 토큰의 비율
     */
    public record Score<T>(T key, double bm25, double coverage) {
    }

    private record Entry<T>(T key, Map<String, Integer> frequencies, int length) {
    }
}
