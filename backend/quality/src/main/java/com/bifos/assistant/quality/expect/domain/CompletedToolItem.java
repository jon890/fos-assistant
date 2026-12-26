package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** 도구를 불렀는지, 또는 부르지 않았는지 보는 항목이다. 실패한 호출도 부른 것으로 센다. {@code |} 로 나눈 도구는 하나라도 불렀으면 부른 것이다. */
public final class CompletedToolItem extends TextsItem {

    /** 마지막 차례만 본 미달의 대상 앞에 붙인다. 대화 전체 기대의 미달과 구분한다. */
    static final String LAST_TURN = "lastTurn:";

    /** 불러야 하면 참, 부르지 않아야 하면 거짓이다. */
    private final boolean wanted;
    private final String target;
    private final Function<EvalObservation, List<ToolObservation>> tools;


    private CompletedToolItem(ExpectKey<List<String>> key, boolean wanted, String target, Function<EvalObservation, List<ToolObservation>> tools) {
        super(key);
        this.wanted = wanted;
        this.target = target;
        this.tools = tools;
    }


    public static CompletedToolItem used() {
        return new CompletedToolItem(ExpectKeys.TOOLS, true, "", EvalObservation::tools);
    }


    public static CompletedToolItem unused() {
        return new CompletedToolItem(ExpectKeys.NO_TOOLS, false, "", EvalObservation::tools);
    }


    public static CompletedToolItem unusedInLastTurn() {
        return new CompletedToolItem(ExpectKeys.LAST_TURN_NO_TOOLS, false, LAST_TURN, EvalObservation::lastTurnTools);
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        Set<String> completed = ToolNames.completed(tools.apply(source.conversation()));
        String code = wanted ? "MISSING_TOOL:" : "FORBIDDEN_TOOL:";
        return expected.stream().filter(tool -> alternatives(tool).anyMatch(completed::contains) != wanted).map(tool -> code + target + tool).toList();
    }
}
