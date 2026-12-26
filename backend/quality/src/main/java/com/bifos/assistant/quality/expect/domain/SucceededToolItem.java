package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** 실패하지 않고 끝난 도구 호출이 있는지 보는 항목이다. 항목마다 {@code |} 로 나눈 도구 가운데 하나만 성공해도 그 항목을 채운다. */
public final class SucceededToolItem extends TextsItem {

    private final String target;
    private final Function<EvalObservation, List<ToolObservation>> tools;


    private SucceededToolItem(ExpectKey<List<String>> key, String target, Function<EvalObservation, List<ToolObservation>> tools) {
        super(key);
        this.target = target;
        this.tools = tools;
    }


    public static SucceededToolItem anywhere() {
        return new SucceededToolItem(ExpectKeys.TOOLS_SUCCEEDED, "", EvalObservation::tools);
    }


    public static SucceededToolItem inLastTurn() {
        return new SucceededToolItem(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED, CompletedToolItem.LAST_TURN, EvalObservation::lastTurnTools);
    }


    public static SucceededToolItem afterAction() {
        return new SucceededToolItem(ExpectKeys.AFTER_ACTION_TOOLS_SUCCEEDED, "afterAction:", EvalObservation::afterActionTools);
    }


    @Override
    public String problem(List<String> expected) {
        String problem = super.problem(expected);
        return problem == null ? emptyAlternative(expected) : problem;
    }


    @Override
    public String misplaced(List<String> expected, EvalQuestion question, PassRule pass) {
        boolean needsAction = key() == ExpectKeys.AFTER_ACTION_TOOLS_SUCCEEDED;
        return needsAction && question.turns().stream().allMatch(turn -> turn.actions().isEmpty())
            ? "expects " + key().name() + " without any action" : null;
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        return missing(expected, tools.apply(source.conversation())).stream().map(item -> "TOOL_NOT_SUCCEEDED:" + target + item).toList();
    }


    /** 끝난 도구 가운데 성공한 호출이 없는 항목이다. 시나리오의 예약 작업 단계도 이 규칙으로 본다. */
    public static List<String> missing(List<String> expected, List<ToolObservation> tools) {
        Set<String> succeeded = ToolNames.succeeded(tools);
        return expected.stream().filter(item -> alternatives(item).noneMatch(succeeded::contains)).toList();
    }
}
