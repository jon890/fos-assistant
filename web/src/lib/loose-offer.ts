import { personStage } from "./last-choice.ts";
import type { ProductOffer } from "./product-offer.ts";

/** 자리를 고르는 데 쓰는 상품 카드 칸이다. */
type PlacedOffer = Pick<ProductOffer, "status" | "rootExecutionId"> & {
  purchaseApproval: Pick<
    NonNullable<ProductOffer["purchaseApproval"]>,
    "status"
  > | null;
  lastChoice?: Pick<NonNullable<ProductOffer["lastChoice"]>, "stage">;
};

/**
 * 승인을 기다리는 주문서와 사람이 고르거나 바뀐 금액을 확인할 마지막 선택은 사람이 할 일이다. 띄운 답이 화면에 없어도 대화 맨 아래에 그리고
 * 확인할 일로 센다. 수명이 지났는지는 서버가 읽을 때 정한다. 카드 안의 단추는 카드가 서버 시각으로 끈다.
 */
export function offerAwaiting(offer: PlacedOffer): boolean {
  return offer.lastChoice
    ? personStage(offer.lastChoice)
    : offer.purchaseApproval?.status === "READY";
}

/**
 * 띄운 답이 화면에 없을 때 대화 맨 아래에 그릴 카드인가. 답에 붙지 않은 카드는 늘 그린다. 다른 결제가 끝나기를 기다리는 승인 카드도 그려 그만둘 수
 * 있게 하지만, 사람이 할 일은 아니라 확인할 일로 세지 않는다. 띄운 답이 있는데 화면에 없을 뿐인 끝난 카드(고름, 취소,
 * 만료, 접힘)는 그리지 않는다. 그 답을 읽어 오면 답 아래에 끝난 모양으로 보인다. 끝난 카드가 새 대화 차례 뒤 맨 아래에 남아 고를 수 있는 것처럼
 * 보이지 않게 한다. 마지막 선택은 카드의 수명보다 조건의 수명이 먼저 지나므로, 상태가 열림이어도 단계가 만료면 끝난 카드다.
 */
export function looseOffer(offer: PlacedOffer): boolean {
  return (
    offer.rootExecutionId === null ||
    (offer.status === "OPEN" && offer.lastChoice?.stage !== "EXPIRED") ||
    offer.purchaseApproval?.status === "WAITING" ||
    offerAwaiting(offer)
  );
}
