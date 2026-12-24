package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 답이 링크한 예약 작업의 지시문에 적은 말이 모두 있는지 본다. */
public final class InstructionItem extends TextsItem {

    private static final String CODE = "MISSING_INSTRUCTION:";


    public InstructionItem() {
        super(ExpectKeys.INSTRUCTION_INCLUDES);
    }


    @Override
    public String misplaced(List<String> expected, EvalQuestion question, PassRule pass) {
        return question.expect().get(ExpectKeys.LINK_PREFIXES).contains("/tasks/") ? null
            : "uses instructionIncludes without /tasks/ in linkPrefixes";
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        List<String> instructions = source.instructions();
        if (instructions.isEmpty()) {
            return List.of(CODE + "-");
        }
        return expected.stream()
            .filter(item -> instructions.stream().noneMatch(text -> alternatives(item).anyMatch(text::contains)))
            .map(item -> CODE + item)
            .toList();
    }
}
