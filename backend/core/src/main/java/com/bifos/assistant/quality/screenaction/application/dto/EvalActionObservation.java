package com.bifos.assistant.quality.screenaction.application.dto;

/**
 * 차례 동작 뒤의 상태다. 판정에 동작 결과 칸이 있을 때만 모은다(docs/features/admin/eval-screen-actions/design.md 의 「동작 결과 판정」).
 *
 * @param followUpConfirm 문항이 마지막으로 누른 할 일 끝내기 확인 카드의 상태 이름. 누른 카드가 없으면 대화의 유일한 카드의 상태다. 카드를 정하지 못하면
 * {@code none} 이나 {@code cards:<장수>}
 * @param askResumeProblem 답한 질문 카드의 같은 일이 이어져 끝나지 않은 까닭. 이어져 끝났으면 null 이다. 답한 카드가 없으면 {@code no-answer}
 * @param approvalAcknowledged {@code approval-close} 나 {@code approval-retry} 가 누른 승인 줄이 확인된 상태인가
 * @param newApprovalCard {@code approval-retry} 뒤 그 대화에 새 승인 줄이 생겼는가
 */
public record EvalActionObservation(String followUpConfirm, String askResumeProblem, boolean approvalAcknowledged, boolean newApprovalCard) {

    /** 모으지 않은 관찰이다. 동작 결과 칸이 없는 문항이 쓴다. 동작 결과 칸이 있는데 이 값이면 모든 칸이 미달이다. */
    public static final EvalActionObservation NONE = new EvalActionObservation(null, "not-observed", false, false);
}
