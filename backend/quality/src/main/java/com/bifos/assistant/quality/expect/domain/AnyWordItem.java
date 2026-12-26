package com.bifos.assistant.quality.expect.domain;

import java.util.List;

/** 적은 말 가운데 하나가 답에 있는지 본다. */
public final class AnyWordItem extends TextsItem {

    public AnyWordItem() {
        super(ExpectKeys.INCLUDES);
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        String answer = source.conversation().answer();
        return expected.stream().anyMatch(answer::contains) ? List.of() : List.of("MISSING_WORD:" + String.join("|", expected));
    }
}
