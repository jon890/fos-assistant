package com.bifos.assistant.quality.application.dto;

import java.util.List;

/**
 * 평가 대화에서 답 중에 보낸 글을 판단한 기록 하나다. 판단 줄의 {@code INTENT_JUDGED} 사건에서 읽는다(docs/features/chat/mid-turn-message/design.md 의 「판단 기록」).
 *
 * @param intent 모델이 고른 의도({@code new}, {@code steer}, {@code stop}). 판단이 실패했으면 null
 * @param failure 판단이 실패한 까닭 코드({@code PROFILE_NOT_READY}, {@code TIMEOUT} 등). 성공했으면 null
 */
public record MidTurnJudgment(String intent, String failure) {

    /** 답 중 글 판단 기대({@code midTurnIntent})를 채우지 못했다. 대상은 {@code <기대>/<본 판단들>} 이다. */
    public static final String MID_TURN_INTENT = "MID_TURN_INTENT";
    /** 의도와 상관없이 판단이 실패 없이 끝났는지만 보는 기대 값이다. */
    public static final String JUDGED = "judged";


    /**
     * 기대한 의도를 실패 없이 고른 판단이 하나라도 있는지 본다. 판단 기록이 없으면 판단이 불리지 않은 것이라 실패다.
     *
     * @param expected 기대 값. null 이면 보지 않는다
     * @return 어긋나면 {@code MID_TURN_INTENT:<기대>/<본 것>} 하나, 맞으면 빈 목록. 본 것은 판단마다 의도나 {@code failure=<코드>} 를 쉼표로 잇고 없으면 {@code -} 다
     */
    public static List<String> failures(String expected, List<MidTurnJudgment> judged) {
        if (expected == null) {
            return List.of();
        }
        boolean matched = judged.stream()
            .anyMatch(judgment -> judgment.failure() == null && judgment.intent() != null && (JUDGED.equals(expected) || expected.equals(judgment.intent())));
        if (matched) {
            return List.of();
        }
        List<String> seen = judged.stream().map(judgment -> judgment.failure() != null ? "failure=" + judgment.failure() : judgment.intent()).toList();
        return List.of(MID_TURN_INTENT + ":" + expected + "/" + (seen.isEmpty() ? "-" : String.join(",", seen)));
    }
}
