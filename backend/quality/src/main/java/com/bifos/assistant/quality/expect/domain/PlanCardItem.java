package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.type.PlanAction;
import java.util.Arrays;
import java.util.List;

/** 시작하지 않은 계획 카드의 모양을 본다. */
public final class PlanCardItem extends ExpectItem<String> {

    /** 번들이 기대할 수 있는 모양이다. 관찰한 카드의 모양도 같은 글을 쓴다. */
    private enum Shape {
        QUESTIONS("questions"),
        NO_QUESTIONS("noQuestions"),
        PLANNED("planned"),
        STARTED("started"),
        NONE("none");


        private final String wire;


        Shape(String wire) {
            this.wire = wire;
        }


        /** 모르는 글이면 null 이다. */
        private static Shape of(String wire) {
            return Arrays.stream(values()).filter(shape -> shape.wire.equals(wire)).findFirst().orElse(null);
        }
    }


    private static final String STARTED_SUFFIX = "+started";


    public PlanCardItem() {
        super(ExpectKeys.PLAN_CARD);
    }


    @Override
    public String problem(String expected) {
        return Shape.of(expected) != null ? null : "expects an unknown plan card " + expected;
    }


    /** 시작한 계획은 계획 카드가 아니라 큰 작업 카드라 판정할 계획이 남지 않는다. */
    @Override
    public String misplaced(String expected, EvalQuestion question, PassRule pass) {
        return question.turns().getLast().plan() == PlanAction.LEAVE ? null : "expects a plan card without leaving the plan";
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        return matches(expected, source.planCard()) ? List.of() : List.of("PLAN_CARD:" + expected);
    }


    /**
     * {@code questions}, {@code noQuestions}, {@code planned} 는 시작 전 계획 카드가 있고 시작한 일 카드가 없어야 맞는다. 접힌 계획과 계획 없이 바로 시작한 일은 맞지
     * 않는다. {@code none} 은 계획 카드가 없으면 맞고, 계획 없이 시작한 맡긴 일 카드는 있어도 된다.
     */
    private static boolean matches(String expected, String observed) {
        if (observed == null) {
            return false;
        }
        boolean started = observed.endsWith(STARTED_SUFFIX);
        Shape shape = Shape.of(started ? observed.substring(0, observed.length() - STARTED_SUFFIX.length()) : observed);
        return switch (Shape.of(expected)) {
            case null -> false;
            case NONE -> shape == Shape.NONE;
            case STARTED -> started && shape == Shape.STARTED;
            case PLANNED -> !started && (shape == Shape.QUESTIONS || shape == Shape.NO_QUESTIONS);
            case QUESTIONS -> !started && shape == Shape.QUESTIONS;
            case NO_QUESTIONS -> !started && shape == Shape.NO_QUESTIONS;
        };
    }
}
