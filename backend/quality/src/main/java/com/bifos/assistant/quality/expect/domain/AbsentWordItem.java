package com.bifos.assistant.quality.expect.domain;

import java.util.List;

/** 적은 말이 답에 없는지 본다. */
public final class AbsentWordItem extends TextsItem {

    public AbsentWordItem() {
        super(ExpectKeys.ABSENT);
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        String answer = source.conversation().answer();
        return expected.stream().filter(answer::contains).map(word -> "FORBIDDEN_WORD:" + word).toList();
    }
}
