package com.bifos.assistant.mcp.browser.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * 비서가 누르지 않고 사람에게 넘기려는 마지막 단추다.
 *
 * @param payment 누르는 순간 돈이 나가는 단추라서 넘기는가. 참이면 넘긴 카드를 결제 묶음으로 만든다
 * @param purchase 구매, 주문, 예매를 시작하거나 확정하는 단추인가. 비서가 적지 않았으면 null 이다
 */
public record HandedButton(boolean payment, @Nullable Boolean purchase) {
}
