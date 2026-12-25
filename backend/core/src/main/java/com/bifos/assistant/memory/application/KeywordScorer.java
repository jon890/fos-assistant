package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.KeywordScore;
import com.bifos.assistant.memory.application.dto.RelevanceCandidate;
import com.bifos.assistant.memory.domain.Bm25;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 질문과 기억 항목의 키워드 관련도를 BM25 로 센다(ADR-20261015 / memory-hybrid-selection).
 *
 * <p>색인을 저장하지 않고 호출마다 후보를 쪼갠다. 문서는 제목과 일반 본문을 이은 글이고, N 과 평균 길이는 넘겨받은 후보 전체로 센다.
 * 관련 판정은 BM25 의 절댓값이 아니라 질문 토큰 가운데 문서에 있는 토큰의 비율(coverage)로 한다. BM25 는 후보 집합마다 척도가 달라
 * 임계값을 고정할 수 없다. 점수 식은 {@link Bm25} 가 갖는다.
 */
@Component
public class KeywordScorer {

    /**
     * coverage 가 {@code minCoverage} 이상인 후보만 BM25 내림차순으로 낸다. 같으면 번호 오름차순이다.
     */
    public List<KeywordScore> score(String question, List<RelevanceCandidate> candidates, double minCoverage) {
        Bm25<Long> bm25 = new Bm25<>(question);
        if (bm25.blank()) {
            return List.of();
        }
        candidates.forEach(candidate -> bm25.add(candidate.memoryId(), documentOf(candidate)));
        return bm25.scores(minCoverage).stream()
            .map(score -> new KeywordScore(score.key(), score.bm25(), score.coverage()))
            .sorted(Comparator.comparingDouble(KeywordScore::bm25).reversed().thenComparing(KeywordScore::memoryId))
            .toList();
    }


    private static String documentOf(RelevanceCandidate candidate) {
        String title = candidate.title() == null ? "" : candidate.title();
        return candidate.plainBody() == null ? title : title + " " + candidate.plainBody();
    }
}
