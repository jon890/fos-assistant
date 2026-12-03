import type { ConnectorAction } from "./connector-action";

/**
 * 승인 단추의 글이다. 단추 이름만 봐도 무엇이 실행되는지 알게 동작마다 행동 이름을 쓴다(warm-companion 스펙 DECISION18).
 *
 * <p>화면이 이미 받는 요약 칸(구매, 금융)으로만 고르고, 글을 정하지 않은 동작은 "승인" 이다. 플러그인이 단추 글을
 * 선언하는 칸은 없다(warm-companion 설계 DECISION6).
 */
export function approveLabel(
  action: Pick<ConnectorAction, "checkout" | "financial">,
): string {
  if (action.checkout != null) return "주문서까지 채우기";
  const financial = action.financial;
  if (financial?.operation === "CANCEL") return "주문 취소하기";
  if (financial?.operation === "CREATE" && financial.side === "BUY")
    return "매수 주문 넣기";
  if (financial?.operation === "CREATE" && financial.side === "SELL")
    return "매도 주문 넣기";
  return "승인";
}
