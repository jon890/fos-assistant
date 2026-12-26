package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.List;
import java.util.function.Predicate;

/** 차례 동작의 결과가 났는지 보는 항목이다. 그 결과를 만드는 동작이 문항에 있어야 한다(docs/features/admin/eval-screen-actions/design.md 의 「동작 결과 판정」). */
public final class ActionDoneItem extends ExpectItem<Boolean> {

    private final String code;
    private final Predicate<EvalActionObservation> done;
    private final List<EvalActionType> actions;


    /** @param actions 이 결과를 만드는 동작. 하나가 문항에 있으면 된다 */
    private ActionDoneItem(ExpectKey<Boolean> key, String code, Predicate<EvalActionObservation> done, EvalActionType... actions) {
        super(key);
        this.code = code;
        this.done = done;
        this.actions = List.of(actions);
    }


    /** 다시 시도도 그 줄을 확인한다. */
    public static ActionDoneItem approvalAcknowledged() {
        return new ActionDoneItem(ExpectKeys.APPROVAL_ACKNOWLEDGED, "APPROVAL_NOT_ACKNOWLEDGED", EvalActionObservation::approvalAcknowledged,
            EvalActionType.APPROVAL_CLOSE, EvalActionType.APPROVAL_RETRY);
    }


    public static ActionDoneItem newApprovalCard() {
        return new ActionDoneItem(ExpectKeys.NEW_APPROVAL_CARD, "NO_NEW_APPROVAL_CARD", EvalActionObservation::newApprovalCard,
            EvalActionType.APPROVAL_RETRY);
    }


    public static ActionDoneItem importedFile() {
        return new ActionDoneItem(ExpectKeys.IMPORTED_FILE, "FILE_NOT_IMPORTED", EvalActionObservation::importedFile, EvalActionType.WORKSPACE_IMPORT);
    }


    public static ActionDoneItem handoffClosed() {
        return new ActionDoneItem(ExpectKeys.HANDOFF_CLOSED, "HANDOFF_NOT_CLOSED", EvalActionObservation::handoffClosed, EvalActionType.HANDOFF_FINISH);
    }


    @Override
    public String misplaced(Boolean expected, EvalQuestion question, PassRule pass) {
        return actions.stream().anyMatch(question::has) ? null
            : "expects " + key().name() + " without a " + actions.getFirst().key() + " action";
    }


    @Override
    public List<String> misses(Boolean expected, ExpectSource source) {
        return done.test(source.actions()) ? List.of() : List.of(code + ":-");
    }
}
