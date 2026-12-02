package com.bifos.assistant.connector.action.application.dto;

/**
 * 승인한 Control Plane 동작의 결과다.
 *
 * @param message 대화에 남길 알림 줄의 글
 * @param handoffTab 사람에게 넘길 「내 브라우저」 탭. 넘기지 않으면 {@code null} 이다(docs/features/browser/agent-browser/design.md 의 「PR3 사람
 * 몫 자동 멈춤」)
 * @param errorCode 실패한 까닭의 오류 코드. 이어 간 에이전트가 다시 읽을지 사용자에게 물을지 정하는 데 쓴다. 정하지 않았으면 {@code null} 이고
 * 승인 줄에는 공통 실패 코드가 적힌다(docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한 카드로 이어 가기」)
 */
public record ControlPlaneActionOutcome(boolean succeeded, String message, String handoffTab, String errorCode) {

    public static ControlPlaneActionOutcome done(String message) {
        return new ControlPlaneActionOutcome(true, message, null, null);
    }


    public static ControlPlaneActionOutcome failed(String message) {
        return new ControlPlaneActionOutcome(false, message, null, null);
    }


    /** 까닭의 오류 코드를 함께 적는 실패다. */
    public static ControlPlaneActionOutcome failed(String message, String errorCode) {
        return new ControlPlaneActionOutcome(false, message, null, errorCode);
    }


    /** 할 일을 하고 그 탭에서 사람만 할 단계를 사람에게 넘긴다. */
    public static ControlPlaneActionOutcome handedOff(String message, String tab) {
        return new ControlPlaneActionOutcome(true, message, tab, null);
    }
}
