package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.Set;
import java.util.List;
import java.util.function.Function;

/**
 * 차례 동작 뒤의 상태 이름을 보는 항목이다. 미달의 대상은 {@code <기대>/<실제>} 다(docs/features/admin/eval-screen-actions/design.md 의 「동작 결과 판정」).
 * 받는 이름은 그 상태를 가진 기능의 것이라 목록을 만드는 쪽이 넘긴다.
 */
public final class ActionStateItem extends ExpectItem<String> {

    private final String code;
    /** 모르는 이름을 거절하는 문구에 쓰는 상태의 이름이다. */
    private final String label;
    private final Set<String> names;
    private final Function<EvalActionObservation, String> state;
    /** 이 상태를 만드는 동작이다. 동작 없이도 볼 수 있으면 null 이다. */
    private final EvalActionType action;


    private ActionStateItem(ExpectKey<String> key, String code, String label, Set<String> names, Function<EvalActionObservation, String> state,
        EvalActionType action) {
        super(key);
        this.code = code;
        this.label = label;
        this.names = names;
        this.state = state;
        this.action = action;
    }


    public static ActionStateItem followUpConfirm(Set<String> names) {
        return new ActionStateItem(ExpectKeys.FOLLOW_UP_CONFIRM, "FOLLOW_UP_CONFIRM", "follow-up confirm state", names,
            EvalActionObservation::followUpConfirm, null);
    }


    public static ActionStateItem taskKnowledge(Set<String> names) {
        return new ActionStateItem(ExpectKeys.TASK_KNOWLEDGE, "TASK_KNOWLEDGE_REVIEW", "task knowledge result", names,
            EvalActionObservation::taskKnowledge, EvalActionType.TASK_KNOWLEDGE_REVIEW);
    }


    public static ActionStateItem browserOwner(Set<String> names) {
        return new ActionStateItem(ExpectKeys.BROWSER_OWNER, "BROWSER_OWNER", "browser owner", names, EvalActionObservation::browserOwner,
            EvalActionType.BROWSER_TAKEOVER);
    }


    @Override
    public String problem(String expected) {
        return names.contains(expected) ? null : "expects an unknown " + label + " " + expected;
    }


    @Override
    public String misplaced(String expected, EvalQuestion question, PassRule pass) {
        return action == null || question.has(action) ? null : "expects " + key().name() + " without a " + action.key() + " action";
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        String observed = state.apply(source.actions());
        return expected.equals(observed) ? List.of() : List.of(code + ":" + expected + "/" + observed);
    }
}
