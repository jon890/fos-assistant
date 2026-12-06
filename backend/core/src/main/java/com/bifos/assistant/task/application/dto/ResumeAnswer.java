package com.bifos.assistant.task.application.dto;

import com.bifos.assistant.chat.turn.application.dto.PendingQueue;

/**
 * [이어 하기] 를 누른 답이다.
 *
 * @param target {@code LIVE} 의 대상. 그 밖은 null
 * @param queue {@code RESUMED} 의 기본 대화 대기 줄. 그 밖은 null
 */
public record ResumeAnswer(ResumeOutcome outcome, ResumeTarget target, PendingQueue queue) {

    public static ResumeAnswer of(ResumeOutcome outcome) {
        return new ResumeAnswer(outcome, null, null);
    }


    /** 다시 시키지 않는 판정의 답이다. */
    public static ResumeAnswer of(ResumeVerdict verdict) {
        return new ResumeAnswer(verdict.outcome(), verdict.target(), null);
    }
}
