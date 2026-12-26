package com.bifos.assistant.quality.expect.domain;

import java.util.List;

/** 적은 항목마다 그 말이 답에 있는지 본다. */
public final class EveryWordItem extends TextsItem {

    public EveryWordItem() {
        super(ExpectKeys.INCLUDES_ALL);
    }


    @Override
    public String problem(List<String> expected) {
        String problem = super.problem(expected);
        return problem == null ? emptyAlternative(expected) : problem;
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        String answer = source.conversation().answer();
        return expected.stream().filter(item -> alternatives(item).noneMatch(answer::contains)).map(item -> "MISSING_WORD:" + item).toList();
    }
}
