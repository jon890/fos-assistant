package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 모의 판매처의 주문이다. 관측과 판정은 문항을 돌리는 동안 {@code SyntheticOrders} 가 하므로 여기서는 형식만 본다. */
public final class SyntheticOrderItem extends ExpectItem<SyntheticOrder> {

    private static final String REJECTED = "has invalid syntheticStore or syntheticOrder";


    public SyntheticOrderItem() {
        super(ExpectKeys.SYNTHETIC_ORDER);
    }


    @Override
    public String problem(SyntheticOrder expected) {
        return expected.filled() ? null : REJECTED;
    }


    @Override
    public String misplaced(SyntheticOrder expected, EvalQuestion question, PassRule pass) {
        return question.setup().syntheticStore() != null && expected.acceptsTurns(question.turns().size()) ? null : REJECTED;
    }


    @Override
    public List<String> misses(SyntheticOrder expected, ExpectSource source) {
        return List.of();
    }
}
