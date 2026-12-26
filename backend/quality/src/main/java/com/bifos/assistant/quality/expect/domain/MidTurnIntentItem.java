package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.MidTurnJudgment;
import java.util.List;

/**
 * 답 중에 보낸 글을 기대한 의도로 실패 없이 판단한 기록이 하나라도 있는지 본다. 판단 기록이 없으면 판단이 불리지 않은 것이라 미달이다. 미달의 대상은
 * {@code <기대>/<본 판단들>} 이고, 본 것은 판단마다 의도나 {@code failure=<코드>} 를 쉼표로 잇고 없으면 {@code -} 다.
 */
public final class MidTurnIntentItem extends ExpectItem<String> {

    /** 의도와 상관없이 판단이 실패 없이 끝났는지만 보는 값이다. */
    private static final String JUDGED = "judged";
    private static final List<String> INTENTS = List.of(JUDGED, "new", "steer", "stop");
    private static final String REJECTED = "expects an unknown mid-turn intent or has no whileRunning turn";


    public MidTurnIntentItem() {
        super(ExpectKeys.MID_TURN_INTENT);
    }


    @Override
    public String problem(String expected) {
        return INTENTS.contains(expected) ? null : REJECTED;
    }


    /** 답 중에 보낸 글이 없으면 판단 기록이 생기지 않아 늘 미달이다. */
    @Override
    public String misplaced(String expected, EvalQuestion question, PassRule pass) {
        return question.turns().stream().anyMatch(EvalTurn::whileRunning) ? null : REJECTED;
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        List<MidTurnJudgment> judged = source.midTurnJudgments();
        boolean matched = judged.stream()
            .anyMatch(judgment -> judgment.failure() == null && judgment.intent() != null && (JUDGED.equals(expected) || expected.equals(judgment.intent())));
        if (matched) {
            return List.of();
        }
        List<String> seen = judged.stream().map(judgment -> judgment.failure() != null ? "failure=" + judgment.failure() : judgment.intent()).toList();
        return List.of("MID_TURN_INTENT:" + expected + "/" + (seen.isEmpty() ? "-" : String.join(",", seen)));
    }
}
