package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;

/**
 * 구매 탭 허락의 판정이다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」).
 *
 * @param granted 허락이 있는 탭과 주소인가. 거짓이면 지금처럼 승인 카드를 띄운다
 * @param refusal 허락 안이지만 조건을 어긴 단계의 거절 결과. 받으면 null
 * @param allowHuman 마지막 단계가 허락이 받은 결제 사람 몫 단추인가
 */
public record PurchaseGrantDecision(boolean granted, Map<String, Object> refusal, boolean allowHuman) {
    /** 허락이 없다. */
    public static final PurchaseGrantDecision NONE = new PurchaseGrantDecision(false, null, false);
}
