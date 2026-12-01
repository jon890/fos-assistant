package com.bifos.assistant.connector.action.application.dto;

/**
 * 승인한 Control Plane 동작의 결과다.
 *
 * @param message 대화에 남길 알림 줄의 글
 * @param handoffTab 사람에게 넘길 「내 브라우저」 탭. 넘기지 않으면 {@code null} 이다(docs/features/browser/agent-browser/design.md 의 「PR3 사람
 * 몫 자동 멈춤」)
 */
public record ControlPlaneActionOutcome(boolean succeeded, String message, String handoffTab) {

    public static ControlPlaneActionOutcome done(String message) {
        return new ControlPlaneActionOutcome(true, message, null);
    }


    public static ControlPlaneActionOutcome failed(String message) {
        return new ControlPlaneActionOutcome(false, message, null);
    }


    /** 할 일을 하고 그 탭에서 사람만 할 단계를 사람에게 넘긴다. */
    public static ControlPlaneActionOutcome handedOff(String message, String tab) {
        return new ControlPlaneActionOutcome(true, message, tab);
    }
}
