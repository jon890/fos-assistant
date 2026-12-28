package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.proactive.check.domain.SuggestionProblem;
import java.util.List;

/**
 * 비서가 마지막 답을 쓰기 전에 보낸 제안 초안의 검사 결과다.
 *
 * @param problems 보낸 순서대로, 카드마다 받지 못한 까닭. 받을 수 있는 카드는 빈 목록이다
 */
public record SuggestReview(List<List<SuggestionProblem>> problems) {

    public SuggestReview {
        problems = problems.stream().map(List::copyOf).toList();
    }
}
