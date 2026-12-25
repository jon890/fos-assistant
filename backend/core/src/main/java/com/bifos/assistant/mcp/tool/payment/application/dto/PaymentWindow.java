package com.bifos.assistant.mcp.tool.payment.application.dto;

/**
 * 맡긴 구매의 주문서나 그 제출이 연 결제 창이다.
 *
 * @param site 주문한 사이트의 화면 호스트나 등록 도메인
 * @param tab 탭 번호. 결제 창이 아직 열리지 않았으면 null 이다
 */
public record PaymentWindow(String site, String tab) {
}
