package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 답 중 글 판단 한 번의 기록 모양이다. 실행 기록의 {@code INTENT_JUDGED} 사건 {@code detail} 과 판단 로그 한 줄을 같은 값으로 만든다
 * (docs/features/chat/mid-turn-message/design.md 의 「판단 기록」). 사용자 글은 어느 쪽에도 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MidTurnJudgeRecord {

    /** 멈추려다 멈추지 못해 도는 답에 넣었다. 기록에는 {@code applied: STEER}, {@code failure: STOP_FAILED} 로 적는다. */
    static final String STOP_FAILED_SUFFIX = "_STOP_FAILED";
    static final String STOP_FAILED_STEER = "STEER" + STOP_FAILED_SUFFIX;


    /** 실행 기록 사건의 {@code detail} 이다. 모델이 낸 {@code target}, {@code card} 까지 담는다. */
    static Map<String, Object> detail(Long pendingId, MidTurnJudged judged, String applied) {
        MidTurnVerdict verdict = judged.verdict();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("pendingId", pendingId);
        detail.put("intent", intentName(verdict));
        detail.put("ambiguous", verdict.ambiguous());
        detail.put("target", verdict.target());
        detail.put("card", verdict.card());
        detail.put("followUp", verdict.followUp());
        detail.put("applied", appliedName(applied));
        detail.put("failure", failureName(verdict, applied));
        detail.put("elapsedMs", judged.elapsedMs());
        return detail;
    }


    /**
     * 판단 로그 한 줄의 값이다. 번호와 정해진 값만 넣고 모델이 쓴 칸({@code target}, {@code card})과 사용자 글은 넣지 않는다. 판단 줄이 없으면
     * {@code recorded=false} 다.
     *
     * @param judged 판단 결과. 판단 전에 반영이 깨졌으면 null 이다
     */
    static String summary(Long conversationId, Long pendingId, MidTurnJudged judged, String applied) {
        MidTurnVerdict verdict = judged == null ? null : judged.verdict();
        return "conversationId=" + conversationId
            + " pendingId=" + pendingId
            + " executionId=" + (judged == null ? null : judged.executionId())
            + " recorded=" + (judged != null && judged.executionId() != null)
            + " intent=" + intentName(verdict)
            + " ambiguous=" + (verdict != null && verdict.ambiguous())
            + " followUp=" + (verdict != null && verdict.followUp())
            + " applied=" + appliedName(applied)
            + " failure=" + failureName(verdict, applied)
            + " elapsedMs=" + (judged == null ? null : judged.elapsedMs());
    }


    private static String intentName(MidTurnVerdict verdict) {
        return verdict == null || verdict.intent() == null ? null : verdict.intent().name().toLowerCase();
    }


    private static String appliedName(String applied) {
        return applied != null && applied.endsWith(STOP_FAILED_SUFFIX) ? applied.substring(0, applied.length() - STOP_FAILED_SUFFIX.length()) : applied;
    }


    private static String failureName(MidTurnVerdict verdict, String applied) {
        if (applied != null && applied.endsWith(STOP_FAILED_SUFFIX)) {
            return "STOP_FAILED";
        }
        return verdict == null ? null : verdict.failure();
    }

}
