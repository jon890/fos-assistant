package com.bifos.assistant.task.application.dto;

import java.util.List;

/**
 * 짚은 일 하나의 [이어 하기] 판정이다.
 *
 * @param outcome 살아 있는 카드가 있으면 {@code LIVE}, 모두 풀렸으면 그 까닭. 다시 시킬 멈춤만 남았으면 null 이다
 * @param target {@code LIVE} 의 대상. 그 밖은 null
 * @param resend 다시 시킬 멈춤 열쇠. 대표 멈춤 먼저다
 * @param named 사람 질문을 읽을 멈춤. 대표 멈춤부터 보아 질문 번호가 있는 첫 멈춤이다. 없으면 null
 */
public record ResumeVerdict(ResumeOutcome outcome, ResumeTarget target, List<String> resend, Revisit named) {

    public ResumeVerdict {
        resend = List.copyOf(resend);
    }


    public static ResumeVerdict of(ResumeOutcome outcome) {
        return new ResumeVerdict(outcome, null, List.of(), null);
    }


    /** 다시 시킬 멈춤만 남았다. */
    public boolean resends() {
        return outcome == null;
    }
}
