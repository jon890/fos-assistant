package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 답이 링크한 예약 작업의 지시문에 적은 말이 있는지, 또는 없는지 본다. */
public final class InstructionItem extends TextsItem {

    private final String code;
    private final boolean present;


    private InstructionItem(ExpectKey<List<String>> key, String code, boolean present) {
        super(key);
        this.code = code;
        this.present = present;
    }


    public static InstructionItem includes() {
        return new InstructionItem(ExpectKeys.INSTRUCTION_INCLUDES, "MISSING_INSTRUCTION:", true);
    }


    public static InstructionItem absent() {
        return new InstructionItem(ExpectKeys.INSTRUCTION_ABSENT, "FORBIDDEN_INSTRUCTION:", false);
    }


    @Override
    public String problem(List<String> expected) {
        String problem = super.problem(expected);
        return problem == null ? emptyAlternative(expected) : problem;
    }


    @Override
    public String misplaced(List<String> expected, EvalQuestion question, PassRule pass) {
        return question.expect().get(ExpectKeys.LINK_PREFIXES).contains("/tasks/") ? null
            : "uses " + key().name() + " without /tasks/ in linkPrefixes";
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        List<String> instructions = source.instructions();
        if (instructions.isEmpty()) {
            return List.of(code + "-");
        }
        return expected.stream()
            .filter(item -> instructions.stream().anyMatch(text -> alternatives(item).anyMatch(text::contains)) != present)
            .map(item -> code + item)
            .toList();
    }
}
