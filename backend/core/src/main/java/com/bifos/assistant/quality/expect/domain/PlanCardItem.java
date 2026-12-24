package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.type.PlanAction;
import java.util.List;

/** 시작하지 않은 계획 카드의 모양을 본다. */
public final class PlanCardItem extends ExpectItem<String> {

    private static final List<String> SHAPES = List.of("questions", "noQuestions", "planned", "started", "none");
    private static final String STARTED = "+started";


    public PlanCardItem() {
        super(ExpectKeys.PLAN_CARD);
    }


    @Override
    public String problem(String expected) {
        return SHAPES.contains(expected) ? null : "expects an unknown plan card " + expected;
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
        boolean started = observed.endsWith(STARTED);
        String shape = started ? observed.substring(0, observed.length() - STARTED.length()) : observed;
        return switch (expected) {
            case "none" -> shape.equals("none");
            case "started" -> observed.equals("started+started");
            case "planned" -> !started && (shape.equals("questions") || shape.equals("noQuestions"));
            default -> !started && shape.equals(expected);
        };
    }
}
