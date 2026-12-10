package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionObservation;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 차례 동작 뒤의 상태를 문항의 동작 결과 기대와 대조한다(docs/features/admin/eval-screen-actions/design.md 의 「동작 결과 판정」). 미달은
 * {@code <코드>:<대상>} 으로 적는다. 묶음 판정({@code EvalJudge})이 다른 규칙 미달과 함께 모은다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvalActionJudge {

    /** 할 일 끝내기 확인 카드가 기대한 상태가 아니다. 대상은 {@code <기대>/<실제>} 다. */
    public static final String FOLLOW_UP_CONFIRM = "FOLLOW_UP_CONFIRM";
    /** 질문 카드에 답한 뒤 같은 일이 이어져 끝나지 않았다. 대상은 까닭({@code ask:<상태>}, {@code work:<상태>}, {@code new-work:<수>} 등)이다. */
    public static final String ASK_NOT_RESUMED = "ASK_NOT_RESUMED";
    /** {@code approval-close} 가 누른 승인 줄이 확인된 상태가 아니다. */
    public static final String APPROVAL_NOT_ACKNOWLEDGED = "APPROVAL_NOT_ACKNOWLEDGED";


    /** 기대한 동작 결과와 다른 것을 모두 낸다. 기대가 없는 칸은 보지 않는다. */
    public static List<String> failures(EvalExpect expect, EvalActionObservation observed) {
        List<String> failures = new ArrayList<>();
        if (expect.followUpConfirm() != null && !expect.followUpConfirm().equals(observed.followUpConfirm())) {
            failures.add(FOLLOW_UP_CONFIRM + ":" + expect.followUpConfirm() + "/" + observed.followUpConfirm());
        }
        if (expect.askResumed() && observed.askResumeProblem() != null) {
            failures.add(ASK_NOT_RESUMED + ":" + observed.askResumeProblem());
        }
        if (expect.approvalAcknowledged() && !observed.approvalAcknowledged()) {
            failures.add(APPROVAL_NOT_ACKNOWLEDGED + ":-");
        }
        return failures;
    }
}
