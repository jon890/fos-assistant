import type { ChoiceCandidate, LastChoice } from "./contract.ts";
import { won } from "./won.ts";

/** 요청한 수량만큼 산 값에 배송비를 더한 후보의 합계다. 옵션 추가 금액은 옵션을 고른 뒤 조건 읽기로 정한다. 배송비를 모르면 상품 값만이다. 금액을 모르는 회차는 합계가 없다 */
export function candidateTotal(
  candidate: ChoiceCandidate,
  quantity: number,
): number | undefined {
  return candidate.priceKrw === undefined
    ? undefined
    : candidate.priceKrw * quantity + (candidate.shippingKrw ?? 0);
}

/**
 * 후보 옆에 보이는 배송비 글이다. 비서가 배송이 없는 상품이라고 알렸으면(`noShipping`) `null` 이다. 화면이 상품 이름으로 짐작하지 않고,
 * 알리지 않은 후보는 배송이 있는 것으로 보아 모르는 배송비도 알린다(스펙 DECISION64)
 */
export function candidateShipping(candidate: ChoiceCandidate): string | null {
  if (candidate.noShipping) return null;
  if (candidate.shippingKrw === undefined)
    return "배송비는 아직 몰라요. 고르면 주문서에서 확인해요.";
  return candidate.shippingKrw === 0
    ? "무료배송"
    : `배송비 ${won(candidate.shippingKrw)} 포함`;
}

/**
 * 마지막 확인 카드의 배송비 글이다. 읽지 못했거나 배송이 없는 상품이면 `null` 이다. 배송이 없다고 알린 상품이어도 주문서에 배송비가
 * 붙었으면 낼 돈이므로 숨기지 않는다
 */
export function orderShipping(
  choice: Pick<LastChoice, "candidates" | "candidateId" | "conditions">,
): string | null {
  const fee = choice.conditions?.shippingKrw;
  if (fee === undefined) return null;
  if (fee > 0) return won(fee);
  return shipped(choice) ? "무료" : null;
}

/** 고른 후보에 배송이 있는가. 비서가 배송이 없는 상품이라고 알리지 않았으면 있는 것으로 본다 */
export function shipped(
  choice: Pick<LastChoice, "candidates" | "candidateId">,
): boolean {
  return !choice.candidates.find((row) => row.id === choice.candidateId)
    ?.noShipping;
}
