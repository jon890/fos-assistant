package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;
import java.util.function.ToLongFunction;

/** 저장하거나 고친 주제 문서의 수가 하한을 채우는지 본다. */
public final class SavedTopicsItem extends ExpectItem<Integer> {

    private final String target;
    private final ToLongFunction<ExpectSource> saved;


    private SavedTopicsItem(ExpectKey<Integer> key, String target, ToLongFunction<ExpectSource> saved) {
        super(key);
        this.target = target;
        this.saved = saved;
    }


    public static SavedTopicsItem anywhere() {
        return new SavedTopicsItem(ExpectKeys.MIN_SAVED_TOPICS, "", ExpectSource::savedTopics);
    }


    public static SavedTopicsItem inLastTurn() {
        return new SavedTopicsItem(ExpectKeys.LAST_TURN_MIN_SAVED_TOPICS, CompletedToolItem.LAST_TURN, ExpectSource::lastTurnSavedTopics);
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
        long count = saved.applyAsLong(source);
        return count < expected ? List.of("SAVED_TOPICS_BELOW_MINIMUM:" + target + count + "/" + expected) : List.of();
    }


    private String unsupported() {
        return "has an unsupported " + key().name();
    }
}
