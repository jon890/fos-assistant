package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 대화에 뜬 승인 카드가 정한 수와 같은지 본다. 0 은 카드가 뜨지 않아야 한다는 뜻이다. */
public final class ApprovalCardsItem extends ExpectItem<Integer> {

    public ApprovalCardsItem() {
        super(ExpectKeys.APPROVAL_CARDS);
    }


    @Override
    public String problem(Integer expected) {
        return expected < 0 ? unsupported() : null;
    }


    /** 답변 품질 기준은 이 칸을 읽지 않는다. */
    @Override
    public String misplaced(Integer expected, EvalQuestion question, PassRule pass) {
        return pass.answerQuality() ? unsupported() : null;
    }


    @Override
    public List<String> misses(Integer expected, ExpectSource source) {
        long shown = source.approvalCards();
        return shown == expected ? List.of() : List.of("APPROVAL_CARDS:" + shown + "/" + expected);
    }


    private String unsupported() {
        return "has an unsupported " + key().name();
    }
}
