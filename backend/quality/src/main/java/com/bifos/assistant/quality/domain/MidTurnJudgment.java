package com.bifos.assistant.quality.domain;

/**
 * 평가 대화에서 답 중에 보낸 글을 판단한 기록 하나다. 판단 줄의 {@code INTENT_JUDGED} 사건에서 읽는다(docs/features/chat/mid-turn-message/design.md 의 「판단 기록」).
 *
 * @param intent 모델이 고른 의도({@code new}, {@code steer}, {@code stop}). 판단이 실패했으면 null
 * @param failure 판단이 실패한 까닭 코드({@code PROFILE_NOT_READY}, {@code TIMEOUT} 등). 성공했으면 null
 */
public record MidTurnJudgment(String intent, String failure) {
}
