package com.bifos.assistant.orchestration.subtask.domain.type;

/**
 * 하위 작업 줄의 저장 상태다(docs/features/agent/multi-task-card/design.md 의 「하위 작업의 상태」).
 *
 * <p>화면의 줄 상태는 이 값과 남은 기다림으로 카드 조회가 계산한다. 끝 상태는 다섯이다. 실행과 그만두기는 끝 상태를 바꾸지 않고, 사람이 대화로 고친
 * 하위 작업과 그 뒤 줄만 {@code STOPPED} 가 아니면 차례 대기로 돌아간다(docs/features/agent/multi-task-card/spec.md 의 DECISION32).
 */
public enum SubtaskStatus {
    /** 차례나 앞 하위 작업을 기다린다 */
    WAITING,
    /** 실행을 시작했거나 시작하는 중이다. 하위 작업 4자리에 센다 */
    RUNNING,
    /** 실행이 끝났는데 사람 손(넘기기, 승인)을 기다린다 */
    PAUSED,
    /** 브라우저 차례를 기다린다 */
    BROWSER_WAIT,
    SUCCEEDED,
    FAILED,
    /** 앞 하위 작업이 실패해 하지 않았다 */
    SKIPPED,
    /** 로그인 기한이 지나 더 기다리지 않는다 */
    LOGIN_EXPIRED,
    /** 그만뒀다 */
    STOPPED,
    /**
     * 계획 카드로만 보인 줄이다. 계획을 대기열에 넣기 전에는 차례 정하기, 훑기의 실행 정리, 4자리 셈, 브라우저 차례가 보지 않는다
     * (docs/features/agent/plan-preview/design.md 의 「계획 저장」). 끝 상태가 아니다.
     */
    PLANNED,
    /** 계획을 시작하지 않고 접었다. 실행이 없어 결과 답이 없다. */
    UNSTARTED;


    /**
     * 뒤에 이어지는 줄이 앞 줄로 보는 상태다. 로그인 넘기기의 「그만할래요」 로 그 줄만 그만뒀으면({@code continue_dependents}) 뒤 줄이 그 줄을 끝난
     * 앞 작업으로 보고 시작하도록 {@link #SUCCEEDED} 로 본다. 뒤 줄은 그 앞 작업의 결과 없이 할 수 있는 만큼 한다
     * (docs/features/browser/in-chat-login/design.md 의 「PR8 로그인에서 기다리던 작업만 그만두기」).
     */
    public static SubtaskStatus forDependents(SubtaskStatus status, boolean continueDependents) {
        return status == STOPPED && continueDependents ? SUCCEEDED : status;
    }


    /**
     * 결과 답에 낼 줄인가. 끝남인 줄과, 실행이 있었던 실패 줄이다. 실패도 까닭을 비서에게 돌려줘 다른 방법을 쓰게 한다. 실행 없이 실패한 줄은 전했다고 적을 실행
     * 줄이 없어 세지 않는다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
     */
    public static boolean answerable(SubtaskStatus status, Long currentExecutionId) {
        return status == SUCCEEDED || status == FAILED && currentExecutionId != null;
    }


    /** 끝 상태인가. 사람의 고침으로 다시 하는 경우 말고는 바뀌지 않는다. */
    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED || this == SKIPPED || this == LOGIN_EXPIRED || this == STOPPED || this == UNSTARTED;
    }
}
