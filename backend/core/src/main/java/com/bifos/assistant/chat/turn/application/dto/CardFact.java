package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.runtime.application.dto.SteerOutcome;

/**
 * 도는 turn 에 알린 카드 사실 하나다. 사용자가 카드에서 한 일을 서버가 정한 한 줄로 적는다.
 *
 * @param outcome 런타임의 답. 보내지 않았으면 거절과 같다
 * @param undelivered 모델이 그 사실을 받지 못한 채 turn 이 끝났으면 부른다
 */
public record CardFact(String text, SteerOutcome outcome, Runnable undelivered) {
}
