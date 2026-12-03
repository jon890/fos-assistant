"use client";

import { useEffect, useState, type ReactNode } from "react";
import {
  offerOpen,
  readProductOffers,
  type ProductOffer,
} from "@/lib/product-offer";
import { ProductOfferCard } from "./product-offer-card";

/** `at` 은 읽은 시각이다. 맨 아래에 그릴 카드의 수명을 이 시각으로 본다. */
type Loaded = { conversationId: string; offers: ProductOffer[]; at: number };

/**
 * 그 대화의 상품 고르기 카드를 읽고 그릴 자리를 정한다. 카드를 띄운 답(`rootExecutionId`)이 보이면 그 답 아래에, 아니면 아직 누를 수 있는
 * 카드만 대화 맨 아래에 그린다. 대화나 `refreshKey`(승인 줄과 같은 사건이 올린다)가 바뀌면 다시 읽는다. 읽지 못해도 앞 목록을 둔다.
 * 카드가 떠도 옆 패널을 열지 않는다(purchase-flow 스펙 DECISION10).
 */
export function useProductOffers({
  conversationId,
  refreshKey,
  shownAnswers,
}: {
  conversationId: string | null;
  refreshKey: number;
  /** 지금 대화 안에 보이는 답의 실행 번호다 */
  shownAnswers: ReadonlySet<number>;
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [reloads, setReloads] = useState(0);
  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readProductOffers(conversationId).then((result) => {
      if (stale || !result.ok) return;
      setLoaded({ conversationId, offers: result.data, at: Date.now() });
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, reloads]);

  const offers =
    loaded !== null && loaded.conversationId === conversationId
      ? loaded.offers
      : [];

  const replace = (next: ProductOffer) =>
    setLoaded(
      (current) =>
        current && {
          ...current,
          offers: current.offers.map((offer) =>
            offer.offerId === next.offerId ? next : offer,
          ),
        },
    );

  const card = (offer: ProductOffer) => (
    <ProductOfferCard
      key={`product-offer-${offer.offerId}`}
      offer={offer}
      onReplace={replace}
      onReload={() => setReloads((count) => count + 1)}
    />
  );

  const attached = (offer: ProductOffer) =>
    offer.rootExecutionId !== null && shownAnswers.has(offer.rootExecutionId);

  /** 그 답 아래에 그릴 카드다. */
  const forAnswer = (executionId: number | null | undefined): ReactNode[] =>
    typeof executionId === "number" && shownAnswers.has(executionId)
      ? offers
          .filter((offer) => offer.rootExecutionId === executionId)
          .map(card)
      : [];

  // 답이 보이지 않는 카드는 아직 누를 수 있거나 승인 카드를 다시 열어야 할 때만 맨 아래에 그린다.
  const now = loaded?.at ?? 0;
  const loose = offers
    .filter(
      (offer) =>
        !attached(offer) &&
        (offerOpen(offer, now) ||
          (offer.status === "CHOSEN" && offer.actionId === null)),
    )
    .map(card);

  return {
    forAnswer,
    loose,
    version: offers
      .map((offer) => `${offer.offerId}:${offer.status}:${offer.actionId}`)
      .join(","),
  };
}
