package com.bifos.assistant.mcp.tool.payment.application.dto;

/**
 * 결제 창의 요청 단추를 누른 뒤에 본 창이다.
 *
 * @param tab 결제를 이어 갈 창이 확실한 하나면 그 탭이다. 아니면 null 이다
 * @param site 그 창이나 확인하지 못한 창들의 등록 도메인. 여럿이면 쉼표로 잇고, 모르면 빈 글이다
 * @param unsure 새 창이 떴지만 결제와 이어진 창인지 확인하지 못했는가
 * @param paymentOpen 요청한 결제 창이 아직 열려 있는가
 */
public record OpenedPaymentWindow(String tab, String site, boolean unsure, boolean paymentOpen) {
    public static final OpenedPaymentWindow NONE = new OpenedPaymentWindow(null, "", false, false);
}
