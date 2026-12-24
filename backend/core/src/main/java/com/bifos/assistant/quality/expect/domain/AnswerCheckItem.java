package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 답변 품질 묶음의 문항이 보는 것이다. 판정은 묶음 전체를 함께 보는 {@code AnswerQualityJudge} 가 하므로 여기서는 형식만 본다. */
public final class AnswerCheckItem extends ExpectItem<String> {

    public AnswerCheckItem() {
        super(ExpectKeys.CHECK);
    }


    @Override
    public String problem(String expected) {
        return AnswerCheck.ALL.contains(expected) ? null : "has an unsupported check " + expected;
    }


    /** 답변 품질 기준만 이 칸을 읽는다. 다른 묶음에 적으면 판정에 쓰이지 않아 조용히 통과한다. */
    @Override
    public String misplaced(String expected, EvalQuestion question, PassRule pass) {
        return pass.answerQuality() ? null : "has an unsupported check " + expected;
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        return List.of();
    }
}
