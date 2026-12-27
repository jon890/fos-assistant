package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import java.time.Instant;

/**
 * 지금 카드보다 앞서 사람이 고른 선택이다.
 *
 * @param checkedUntil 그 선택에서 넘긴 화면을 이때까지 주문 내역으로 확인했다. 확인한 적이 없으면 null 이다
 */
public record EarlierChoice(LastChoice choice, Instant checkedUntil) {
}
