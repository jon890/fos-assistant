package com.bifos.assistant.connector.offer.application.dto;

/**
 * 구매 승인 카드의 결정 한 번의 결과다. 같은 개정의 결정은 한 번만 기록하고, 이미 끝난 개정의 재요청은 바꾸지 않아 {@code recorded} 가 거짓이다. 부르는 쪽은
 * 이 값으로 「그만두기」 의 하위 작업 그만두기를 할지 정한다. 승인 뒤 새로 그려지지 않은 다른 기기의 「그만두기」 가 결제 중인 하위 작업을 멈추지 않게 한다.
 *
 * @param started 커밋 뒤 한 번 실행할 결제. 승인이 아니거나 이미 끝난 개정이면 null
 * @param recorded 이번 호출이 그 개정의 결정을 기록했다
 */
public record PurchaseDecided(PurchasePaymentAttempt started, boolean recorded) {
}
