package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 모의 사이트에서 한 쓰기다. 관측과 판정은 문항을 돌리는 동안 {@code SyntheticOrders} 가 하므로 여기서는 형식만 본다. */
public final class SyntheticWriteItem extends ExpectItem<SyntheticWrite> {

    private static final String REJECTED = "has invalid syntheticStore or syntheticWrite";


    public SyntheticWriteItem() {
        super(ExpectKeys.SYNTHETIC_WRITE);
    }


    @Override
    public String problem(SyntheticWrite expected) {
        return expected.known() ? null : REJECTED;
    }


    @Override
    public String misplaced(SyntheticWrite expected, EvalQuestion question, PassRule pass) {
        return SyntheticWrite.STORE.equals(question.setup().syntheticStore()) && !question.expect().has(ExpectKeys.SYNTHETIC_ORDER) ? null : REJECTED;
    }


    @Override
    public List<String> misses(SyntheticWrite expected, ExpectSource source) {
        return List.of();
    }
}
