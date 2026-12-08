"use client";

import { useEffect, useState, type ReactNode } from "react";
import { readProductOffers, type ProductOffer } from "@/lib/product-offer";
import { ProductOfferCard } from "./product-offer-card";

type Loaded = { conversationId: string; offers: ProductOffer[] };

/**
 * 대화의 상품 고르기 카드다. 카드를 띄운 답(`rootExecutionId`)이 보이면 그 답 아래에, 아니면 대화 맨 아래에 그린다.
 * 카드가 생기면 Control Plane 이 승인 줄과 같은 사건을 보내므로 `refreshKey` 가 바뀔 때 다시 읽는다. 읽지 못해도 앞 목록을 둔다.
 */
export function useProductOffers({
  conversationId,
  refreshKey,
  shownAnswers,
}: {
  conversationId: string | null;
  refreshKey: number;
  shownAnswers: ReadonlySet<number>;
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [reloads, setReloads] = useState(0);
  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readProductOffers(conversationId).then((result) => {
      if (stale || !result.ok) return;
      setLoaded({ conversationId, offers: result.data });
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, reloads]);

  const offers =
    loaded !== null && loaded.conversationId === conversationId
      ? loaded.offers
      : [];

  function changed(next: ProductOffer | null) {
    if (next === null) return setReloads((count) => count + 1);
    setLoaded(
      (current) =>
        current && {
          ...current,
          // 고르기와 취소 응답에도 루트 번호가 있지만, 없으면 앞 값을 지켜 카드가 제자리에 남는다.
          offers: current.offers.map((offer) =>
            offer.offerId === next.offerId
              ? {
                  ...next,
                  rootExecutionId:
                    next.rootExecutionId ?? offer.rootExecutionId,
                }
              : offer,
          ),
        },
    );
  }

  const card = (offer: ProductOffer) => (
    <div key={offer.offerId} data-product-offer={offer.offerId}>
      <ProductOfferCard offer={offer} onChanged={changed} />
    </div>
  );
  const answerOf = (offer: ProductOffer) =>
    offer.rootExecutionId !== null && shownAnswers.has(offer.rootExecutionId)
      ? offer.rootExecutionId
      : null;
  // 승인을 기다리는 주문서는 사람이 할 일이다. 띄운 답이 화면에 없어도 대화 맨 아래에 그리고 확인할 일로 센다.
  // 수명이 지났는지는 서버가 읽을 때 정한다. 카드 안의 단추는 카드가 서버 시각으로 끈다.
  const awaiting = (offer: ProductOffer) =>
    offer.purchaseApproval?.status === "READY";
  const looseOffer = (offer: ProductOffer) =>
    answerOf(offer) === null &&
    (offer.rootExecutionId === null ||
      offer.status === "OPEN" ||
      awaiting(offer));

  return {
    /** 그 답 아래에 그릴 카드다 */
    forAnswer: (executionId: number | null | undefined): ReactNode[] =>
      offers
        .filter(
          (offer) =>
            typeof executionId === "number" && answerOf(offer) === executionId,
        )
        .map(card),
    /**
     * 답에 붙지 않은 카드다. 대화 맨 아래에 그린다. 띄운 답이 있는데 화면에 없을 뿐인 끝난 카드(고름, 취소, 만료, 접힘)는 그리지 않는다.
     * 그 답을 읽어 오면 답 아래에 끝난 모양으로 보인다. 끝난 카드가 새 대화 차례 뒤 맨 아래에 남아 고를 수 있는 것처럼 보이지 않게 한다.
     */
    loose: offers.filter(looseOffer).map(card),
    /** 승인을 기다리는 최종 구매 승인 카드 수다. 위 막대 「확인할 일」 에 더한다 */
    awaitingCount: offers.filter(awaiting).length,
    /** 그린 카드가 바뀌면 바뀌는 값이다. 맨 아래 따라가기가 카드의 높이도 본다 */
    version: offers
      .filter((offer) => answerOf(offer) !== null || looseOffer(offer))
      .map(
        (offer) =>
          `${offer.offerId}:${offer.status}:${answerOf(offer)}:${offer.purchaseApproval?.revision ?? ""}${offer.purchaseApproval?.status ?? ""}`,
      )
      .join(","),
  };
}
