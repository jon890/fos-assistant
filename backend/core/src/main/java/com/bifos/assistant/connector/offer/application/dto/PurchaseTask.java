package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;
import java.time.Instant;

/**
 * 사 달라고 맡긴 플러그인 구매 일 하나의 사실이다. 판정은 하지 않는다. 판정은 {@code quality.taskoutcome} 이 한다
 * (docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」).
 *
 * <p>플러그인 이름은 모른다.
 *
 * @param actionId 일의 승인 줄 번호. 카드를 골랐는데 승인 줄이 아직 없으면 null
 * @param card 상품 고르기 카드에서 판매처를 골라 시작한 일인가
 * @param startedAt 판매처를 누른 시각이나 승인 줄을 만든 시각
 * @param originExecutionId 카드를 띄운 실행이나 주문서 준비를 부른 실행
 * @param productUrl 고른 상품 주소. 읽지 못하면 null
 * @param status 승인 줄 상태. 승인 줄이 없으면 null
 * @param errorCode 승인 줄의 {@code error_code}. 시스템이 닫았으면 그 까닭이고 사람이 거절했으면 null
 * @param handoffNeed 넘기기 종류. 없으면 null. {@code HUMAN_STEP} 은 비서가 화면 조작으로 넘긴 주문서다
 * @param handoffNote 넘기기 카드에 한 줄이 있는가. 비서가 주문서에 닿지 못해 넘긴 표시다
 * @param handoffClosedAt 넘기기 카드를 닫은 시각. 열려 있거나 없으면 null
 * @param handoffOutcome 넘기기를 닫은 까닭
 * @param settledAt 승인 줄의 마지막으로 알려진 시각. 결정, 실행, 이어 가기, 넘기기 닫기 가운데 가장 늦은 값. 없으면 null
 */
public record PurchaseTask(
    Long actionId,
    boolean card,
    Long userId,
    Long conversationId,
    Long originExecutionId,
    String connectorId,
    Instant startedAt,
    String productUrl,
    PurchaseTaskStatus status,
    String errorCode,
    HandoffNeed handoffNeed,
    boolean handoffNote,
    Instant handoffClosedAt,
    HandoffOutcome handoffOutcome,
    Instant settledAt) {

    /** 비서가 화면 조작으로 주문서를 넘긴 일이다. 승인 줄의 넘기기 대신 주문서 넘기기를 담는다. */
    public PurchaseTask handedSheet(ActionHandoff sheet) {
        return new PurchaseTask(actionId, card, userId, conversationId, originExecutionId, connectorId, startedAt, productUrl, status, errorCode,
            sheet.need(), false, sheet.closedAt(), sheet.outcome(), settledAt);
    }
}
