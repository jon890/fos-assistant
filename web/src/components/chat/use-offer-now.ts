import { useEffect, useState } from "react";
import type { ProductOffer } from "@/lib/product-offer";

/** 열린 카드, 승인을 기다리는 주문서와 끝나지 않은 마지막 선택은 수명이 끝나는 순간 한 번 다시 그린다. 서버를 부르지 않는다. */
export function useOfferNow(offer: ProductOffer) {
  const [now, setNow] = useState(() => Date.now());
  const approval = offer.purchaseApproval;
  const choice = offer.lastChoice;
  const deadline = choice
    ? choice.stage === "EXPIRED" ||
      choice.stage === "CLOSED" ||
      choice.stage === "DECLINED"
      ? null
      : choice.expiresAt
    : offer.status === "OPEN"
      ? offer.expiresAt
      : approval?.status === "READY" || approval?.status === "WAITING"
        ? approval.expiresAt
        : null;
  useEffect(() => {
    if (deadline === null) return;
    const left = Date.parse(deadline) - Date.now();
    if (left <= 0) return;
    const timer = window.setTimeout(
      () => setNow(Date.now()),
      Math.min(left + 50, 2_147_000_000),
    );
    return () => window.clearTimeout(timer);
  }, [deadline]);
  return now;
}
