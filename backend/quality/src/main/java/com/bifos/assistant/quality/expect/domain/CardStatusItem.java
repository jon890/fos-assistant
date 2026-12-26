package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import java.util.Arrays;
import java.util.List;

/** 마지막으로 누른 승인 줄의 상태를 본다. */
public final class CardStatusItem extends ExpectItem<String> {

    public CardStatusItem() {
        super(ExpectKeys.CARD_STATUS);
    }


    @Override
    public String problem(String expected) {
        return Arrays.stream(ActionStatus.values()).anyMatch(status -> status.name().equals(expected)) ? null
            : "expects an unknown card status " + expected;
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        return expected.equals(source.cardStatus()) ? List.of() : List.of("CARD_STATUS:" + expected);
    }
}
