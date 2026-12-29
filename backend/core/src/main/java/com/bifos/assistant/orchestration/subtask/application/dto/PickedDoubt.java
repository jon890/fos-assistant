package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.OrderDoubt;
import java.time.Instant;

/**
 * 내역의 주문이 이번 주문인지 묻는 질문에 사용자가 카드에서 고른 답이다.
 *
 * @param askId 그 질문의 번호. 같은 확인을 다시 물었는지 가린다
 * @param at 답한 때
 */
public record PickedDoubt(OrderDoubt.Answer answer, Long askId, Instant at) {
}
