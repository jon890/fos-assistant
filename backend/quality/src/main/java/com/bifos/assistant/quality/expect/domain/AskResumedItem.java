package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import java.util.List;

/**
 * 질문 카드에 답한 뒤 같은 일이 이어져 끝났는지 본다. 미달의 대상은 까닭({@code ask:<상태>}, {@code work:<상태>}, {@code new-work:<수>} 등)이다.
 */
public final class AskResumedItem extends ExpectItem<Boolean> {

    public AskResumedItem() {
        super(ExpectKeys.ASK_RESUMED);
    }


    /** {@code answerIfAsked} 도 열린 질문 카드에 답하는 동작을 실행한다. */
    @Override
    public String misplaced(Boolean expected, EvalQuestion question, PassRule pass) {
        return question.has(EvalActionType.ASK_ANSWER) || question.turns().stream().anyMatch(EvalTurn::answerIfAsked) ? null
            : "expects askResumed without a ask-answer action";
    }


    @Override
    public List<String> misses(Boolean expected, ExpectSource source) {
        String problem = source.actions().askResumeProblem();
        return problem == null ? List.of() : List.of("ASK_NOT_RESUMED:" + problem);
    }
}
