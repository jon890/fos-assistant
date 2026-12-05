package com.bifos.assistant.orchestration.application.dto;

/**
 * 맡은 에이전트의 보고({@code agent_report})를 저장한 결과다.
 *
 * @param kind 저장했는지와 거절한 까닭
 * @param message 거절이면 모델에게 줄 다음 할 일. 저장했으면 null
 */
public record ReportOutcome(Kind kind, String message) {

    /** 부른 실행이 하위 작업 자신의 지금 실행이 아닐 때 모델에게 주는 글이다(docs/features/agent/multi-task-card/spec.md 의 DECISION51). */
    public static final String NOT_SUBTASK_MESSAGE = "다른 에이전트가 맡긴 일을 하는 중이 아니다. 결과는 답 글로 돌려준다.";


    public static ReportOutcome saved() {
        return new ReportOutcome(Kind.SAVED, null);
    }


    public static ReportOutcome notSubtask() {
        return new ReportOutcome(Kind.NOT_SUBTASK, NOT_SUBTASK_MESSAGE);
    }


    public static ReportOutcome invalid(String message) {
        return new ReportOutcome(Kind.INVALID, message);
    }


    /** 저장 결과의 종류다. */
    public enum Kind {
        SAVED,
        NOT_SUBTASK,
        INVALID
    }
}
