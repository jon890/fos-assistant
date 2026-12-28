package com.bifos.assistant.mcp.tool.suggestion.application.dto;

import com.bifos.assistant.proactive.check.domain.SuggestionProblem;
import java.util.List;
import java.util.stream.IntStream;

/**
 * {@code task_suggestion_check} 의 결과다.
 *
 * @param cards 보낸 순서대로 카드마다의 결과
 */
public record TaskSuggestionCheckReply(List<CardResult> cards) {

    public TaskSuggestionCheckReply {
        cards = List.copyOf(cards);
    }


    public static TaskSuggestionCheckReply of(List<List<SuggestionProblem>> problems) {
        return new TaskSuggestionCheckReply(IntStream.range(0, problems.size())
            .mapToObj(index -> new CardResult(index + 1, problems.get(index).isEmpty(),
                problems.get(index).stream().map(problem -> new FieldProblem(problem.field(), problem.message())).toList()))
            .toList());
    }


    /**
     * 카드 하나의 결과다.
     *
     * @param card 보낸 순서. 1 부터다
     * @param accepted 이대로 마지막 답에 넣으면 받는가
     * @param problems 받지 못하는 까닭. 받으면 비어 있다
     */
    public record CardResult(int card, boolean accepted, List<FieldProblem> problems) {
    }

    /** 고칠 칸과 까닭이다. 받은 값은 옮기지 않는다. */
    public record FieldProblem(String field, String problem) {
    }
}
