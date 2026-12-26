package com.bifos.assistant.quality.taskoutcome.domain;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;

/**
 * 구매 일 하나를 판정하는 데 쓰는 사실이다.
 *
 * @param status 일의 승인 줄 상태. 승인 줄이 없으면 null
 * @param errorCode 승인 줄의 {@code error_code}. 사람이 거절한 줄은 null 이다
 * @param handoffNeed 승인 줄의 넘기기 종류. 화면 조작으로 넘긴 주문서가 있으면 {@code HUMAN_STEP}
 * @param handoffNote 넘기기 카드에 비서가 쓴 한 줄이 있는가
 * @param handoffOutcome 넘기기를 닫은 까닭
 * @param retriedHere 같은 대화에서 끝 뒤 곧 사용자의 말이 같은 플러그인 도구를 다시 부르게 했는가
 * @param reorderedElsewhere 같은 사용자가 다른 대화에서 같은 상품의 주문서 준비를 다시 불렀는가. 상품 주소를 읽지 못해 정할 수 없으면 null
 */
public record TaskSignals(
    PurchaseTaskStatus status,
    String errorCode,
    HandoffNeed handoffNeed,
    boolean handoffNote,
    HandoffOutcome handoffOutcome,
    boolean retriedHere,
    Boolean reorderedElsewhere) {
}
