package com.bifos.assistant.chat.nextturn.application;

/**
 * 판단 결과를 반영하며 실제로 한 일이다. 반영하기 전에 글이 바뀌어 결과를 버렸으면 이 값 대신 null 을 쓴다.
 *
 * @param stopFailed 멈추려다 멈추지 못해 {@code step} 을 대신 했다
 */
record MidTurnApplied(Step step, boolean stopFailed) {

    /** 한 일이다. 이름이 판단 기록과 로그의 {@code applied} 글자 그대로다. */
    enum Step {
        /** 도는 답에 넣었다 */
        STEER,
        /** 다음 차례로 두었다 */
        LATER,
        /** 답이 끝나 다음 차례로 넘겼거나, 멈춘 줄의 보통 글로 두었다 */
        CARRY,
        /** 지금 답을 멈췄다 */
        STOP_ANSWER,
        /** 맡긴 일 하나를 그만뒀다 */
        STOP_WORK,
        /** 멈추기 전에 답이 이미 끝났다 */
        ALREADY_DONE
    }


    static MidTurnApplied of(Step step) {
        return new MidTurnApplied(step, false);
    }


    MidTurnApplied afterStopFailed() {
        return new MidTurnApplied(step, true);
    }


    /** {@link MidTurnJudgeRecord} 가 받는 글자다. 멈추지 못했으면 그 사실을 뒤에 붙인다. */
    String recordText() {
        return stopFailed ? step.name() + MidTurnJudgeRecord.STOP_FAILED_SUFFIX : step.name();
    }
}
