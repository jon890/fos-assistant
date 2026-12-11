package com.bifos.assistant.quality.screenaction.domain;

/**
 * 차례 동작 뒤의 상태다. 판정에 동작 결과 칸이 있을 때만 모은다(docs/features/admin/eval-screen-actions/design.md 의 「동작 결과 판정」).
 *
 * @param followUpConfirm 문항이 마지막으로 누른 할 일 끝내기 확인 카드의 상태 이름. 누른 카드가 없으면 대화의 유일한 카드의 상태다. 카드를 정하지 못하면
 * {@code none} 이나 {@code cards:<장수>}
 * @param askResumeProblem 답한 질문 카드의 같은 일이 이어져 끝나지 않은 까닭. 이어져 끝났으면 null 이다. 답한 카드가 없으면 {@code no-answer}
 * @param approvalAcknowledged {@code approval-close} 나 {@code approval-retry} 가 누른 승인 줄이 확인된 상태인가
 * @param newApprovalCard {@code approval-retry} 뒤 그 대화에 새 승인 줄이 생겼는가
 * @param importedFile {@code workspace-import} 가 가져온 항목이 내 파일에 있고 출처가 작업 폴더인가
 * @param taskKnowledge 마지막 {@code task-knowledge-review} 의 결과({@code archived}, {@code merged}). 결과가 기대와 다르면 그 까닭({@code active},
 * {@code not-merged:<까닭>}), 누르지 않았으면 {@code no-review}
 * @param browserOwner 판정 때 평가 사용자 브라우저의 주인 이름
 * @param handoffClosed {@code handoff-finish} 가 누른 부탁 카드가 닫혔는가
 */
public record EvalActionObservation(
    String followUpConfirm, String askResumeProblem, boolean approvalAcknowledged, boolean newApprovalCard, boolean importedFile, String taskKnowledge, String browserOwner,
    boolean handoffClosed) {


    /** 모으지 않은 관찰이다. 동작 결과 칸이 없는 문항이 쓴다. 동작 결과 칸이 있는데 이 값이면 모든 칸이 미달이다. */
    public static final EvalActionObservation NONE = new EvalActionObservation(null, "not-observed", false, false, false, "not-observed", "not-observed", false);

    /** 할 일 카드, 질문 카드, 승인 닫기와 다시 시도만 본 관찰이다. */
    public EvalActionObservation(String followUpConfirm, String askResumeProblem, boolean approvalAcknowledged, boolean newApprovalCard) {
        this(followUpConfirm, askResumeProblem, approvalAcknowledged, newApprovalCard, false, null, null, false);
    }
}
