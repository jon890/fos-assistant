/**
 * 상품 고르기 카드의 상태 판정이다. 수명, 사람이 볼 일이 남았는지, 누가 골랐는지를 정한다. `product-offer.ts` 가 다시 내보낸다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { ProductOffer } from "./product-offer.ts";
import { liveStage } from "./last-choice.ts";

/** 누가 골랐는지다. 사람(`USER`), 고르기를 맡은 담당(`DELEGATED`), 후보가 하나라 담당(`SINGLE`)이다. 키가 없는 옛 카드는 사람이다 */
export type OfferPicker = "USER" | "DELEGATED" | "SINGLE";
export const PICKERS: readonly OfferPicker[] = ["USER", "DELEGATED", "SINGLE"];

/** 서버 시각으로 수명이 지났으면 판매처 단추를 끈다. */
export function offerExpired(offer: ProductOffer, now: number) {
  return (
    offer.status === "EXPIRED" ||
    (offer.status === "OPEN" && Date.parse(offer.expiresAt) <= now)
  );
}

/**
 * 사람이 아직 볼 일이 남은 카드인가. 열린 카드(수명이 지난 것 포함)와 승인을 기다리거나 수명이 지난 구매 승인 카드다. 단계 보기는 이 카드를
 * 그 종류의 단계가 모두 끝났어도 지금 단계에 그린다. 마지막 선택 카드는 사람이 고르거나 조건을 읽는 중이거나 시간이 지난 단계다
 */
export function offerLive(
  offer: Pick<ProductOffer, "status" | "purchaseApproval" | "lastChoice">,
) {
  if (offer.lastChoice) return liveStage(offer.lastChoice);
  const approval = offer.purchaseApproval?.status;
  return (
    offer.status === "OPEN" ||
    offer.status === "EXPIRED" ||
    approval === "READY" ||
    approval === "WAITING" ||
    approval === "EXPIRED"
  );
}

/** 고르기 단계의 알약 글이다(purchase-flow design 「PR7 카드 한 장(웹)」) */
export function offerPickerText(by: OfferPicker): string {
  switch (by) {
    case "USER":
      return "내가 고름";
    case "DELEGATED":
      return "담당이 고름";
    case "SINGLE":
      return "후보 하나";
  }
}
