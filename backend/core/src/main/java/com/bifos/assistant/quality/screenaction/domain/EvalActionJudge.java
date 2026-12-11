package com.bifos.assistant.quality.screenaction.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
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
    /** {@code approval-close} 나 {@code approval-retry} 가 누른 승인 줄이 확인된 상태가 아니다. */
    public static final String APPROVAL_NOT_ACKNOWLEDGED = "APPROVAL_NOT_ACKNOWLEDGED";
    /** {@code approval-retry} 뒤 그 대화에 새 승인 줄이 생기지 않았다. */
    public static final String NO_NEW_APPROVAL_CARD = "NO_NEW_APPROVAL_CARD";
    /** {@code workspace-import} 가 가져온 항목이 내 파일에 없거나 출처가 작업 폴더가 아니다. */
    public static final String FILE_NOT_IMPORTED = "FILE_NOT_IMPORTED";
    /** 정리 후보 단추의 결과가 기대와 다르다. 대상은 {@code <기대>/<실제>} 다. */
    public static final String TASK_KNOWLEDGE_REVIEW = "TASK_KNOWLEDGE_REVIEW";
    /** 판정 때 브라우저의 주인이 기대와 다르다. 대상은 {@code <기대>/<실제>} 다. */
    public static final String BROWSER_OWNER = "BROWSER_OWNER";
    /** {@code handoff-finish} 가 누른 부탁 카드가 열려 있다. */
    public static final String HANDOFF_NOT_CLOSED = "HANDOFF_NOT_CLOSED";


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
        if (expect.newApprovalCard() && !observed.newApprovalCard()) {
            failures.add(NO_NEW_APPROVAL_CARD + ":-");
        }
        if (expect.importedFile() && !observed.importedFile()) {
            failures.add(FILE_NOT_IMPORTED + ":-");
        }
        if (expect.taskKnowledge() != null && !expect.taskKnowledge().equals(observed.taskKnowledge())) {
            failures.add(TASK_KNOWLEDGE_REVIEW + ":" + expect.taskKnowledge() + "/" + observed.taskKnowledge());
        }
        if (expect.browserOwner() != null && !expect.browserOwner().equals(observed.browserOwner())) {
            failures.add(BROWSER_OWNER + ":" + expect.browserOwner() + "/" + observed.browserOwner());
        }
        if (expect.handoffClosed() && !observed.handoffClosed()) {
            failures.add(HANDOFF_NOT_CLOSED + ":-");
        }
        return failures;
    }
}
