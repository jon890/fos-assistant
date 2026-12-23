package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 저장하거나 고친 주제 문서의 수가 하한을 채우는지 본다. */
public final class SavedTopicsItem extends ExpectItem<Integer> {

    private static final String UNSUPPORTED = "has an unsupported minSavedTopics";


    public SavedTopicsItem() {
        super(ExpectKeys.MIN_SAVED_TOPICS);
    }


    @Override
    public String problem(Integer expected) {
        return expected < 0 ? UNSUPPORTED : null;
    }


    /** 답변 품질 기준은 이 칸을 읽지 않는다. */
    @Override
    public String misplaced(Integer expected, EvalQuestion question, PassRule pass) {
        return pass.answerQuality() ? UNSUPPORTED : null;
    }


    @Override
    public List<String> misses(Integer expected, ExpectSource source) {
        long saved = source.savedTopics();
        return saved < expected ? List.of("SAVED_TOPICS_BELOW_MINIMUM:" + saved + "/" + expected) : List.of();
    }
}
