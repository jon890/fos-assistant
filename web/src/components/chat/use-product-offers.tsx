"use client";

import { useEffect, useState, type ReactNode } from "react";
import type { ProductOffer } from "@/lib/product-offer";
import { readProductOffers, retryProductOffer } from "@/lib/product-offer-api";
import type { PurchasePick } from "@/lib/purchase-approval";
import type { TaskCard } from "@/lib/task-card";
import { personStage } from "@/lib/last-choice";
import { ProductOfferCard, type Choice } from "./product-offer-card";
import { PurchaseChoiceCard, type ChoiceDraft } from "./purchase-choice-card";

type Loaded = { conversationId: string; offers: ProductOffer[] };

/**
 * 대화의 상품 고르기 카드다. 일 카드의 줄이 띄운 카드는 그 줄 안에, 그 밖은 카드를 띄운 답(`rootExecutionId`)이 보이면 그 답 아래에, 아니면 대화 맨 아래에 그린다.
 * 카드가 생기면 Control Plane 이 승인 줄과 같은 사건을 보내므로 `refreshKey` 가 바뀔 때 다시 읽는다. 읽지 못해도 앞 목록을 둔다.
 */
export function useProductOffers({
  conversationId,
  refreshKey,
  shownAnswers,
  inLines,
  timedOut,
  expiredLogins,
  linesReady,
}: {
  conversationId: string | null;
  refreshKey: number;
  shownAnswers: ReadonlySet<number>;
  /**
   * 대화에 그린 일 카드의 줄이 띄운 카드 번호다(`SubtaskLine.offerIds`). 이 카드는 답 아래나 맨 아래가 아니라 그 줄 안에 그리고, 확인할 일도
   * 그 줄이 센다(purchase-flow design 「PR7 카드 한 장(웹)」)
   */
  inLines: ReadonlySet<string>;
  /** 시간 지남(`TIMED_OUT`)인 줄의 가장 새 카드 번호다. 주문서 전에 준비 시간이 지난 고른 카드도 이 표시로 「다시 찾기」 를 둔다 */
  timedOut: ReadonlySet<string>;
  expiredLogins: ReadonlySet<string>;
  /**
   * 일 카드 목록 읽기가 답을 받았는가(실패 포함). 받기 전에는 어느 카드가 줄의 카드인지 몰라 답 아래와 맨 아래에 그리지 않는다. 먼저 답 아래에
   * 보였다가 줄 안으로 옮겨지지 않게 한다(rule-69). 읽기가 실패하면 줄을 그리지 않으므로 모든 카드를 줄 밖에 그린다
   */
  linesReady: boolean;
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [reloads, setReloads] = useState(0);
  // 승인 칸에서 고른 값과 처음 본 개정이다. 카드가 답 아래와 맨 아래 사이를 옮겨 다시 그려져도 남게 여기서 갖는다(rule-69).
  // 고른 값은 그 개정에만 쓴다. 개정이 바뀌면 서버 기본값으로 돌아간다.
  const [picks, setPicks] = useState<
    Record<string, PurchasePick & { revision: number }>
  >({});
  // 옵션과 수량의 고른 값이다. 카드가 단계 안과 줄 아래, 답 아래 사이를 옮겨 다시 그려져도 남게 여기서 갖는다(rule-69).
  const [choices, setChoices] = useState<Record<string, Choice>>({});
  // 마지막 선택 카드에서 고르는 중인 옵션, 수량, 포인트와 카드다. 같은 까닭으로 여기서 갖는다(rule-69).
  const [drafts, setDrafts] = useState<Record<string, ChoiceDraft>>({});
  const [firstRevisions, setFirstRevisions] = useState<Record<string, number>>(
    {},
  );
  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readProductOffers(conversationId).then((result) => {
      if (stale || !result.ok) return;
      setLoaded({ conversationId, offers: result.data });
      setFirstRevisions((current) => firstSeen(current, result.data));
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, reloads]);

  const offers =
    loaded !== null && loaded.conversationId === conversationId
      ? loaded.offers
      : [];
  // 일 카드 목록을 읽기 전에는 줄 밖에 그릴 카드를 정하지 않는다.
  const outside = (offer: ProductOffer) =>
    linesReady && !inLines.has(offer.offerId);

  function changed(next: ProductOffer | null) {
    if (next === null) return setReloads((count) => count + 1);
    setFirstRevisions((current) => firstSeen(current, [next]));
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

  const approvalPick = (offer: ProductOffer) => {
    const revision = offer.purchaseApproval?.revision ?? 0;
    const stored = picks[offer.offerId];
    return {
      firstRevision: firstRevisions[offer.offerId] ?? revision,
      pick:
        stored && stored.revision === revision
          ? { pointsMode: stored.pointsMode, cardId: stored.cardId }
          : null,
      onPick: (next: PurchasePick) =>
        setPicks((current) => ({
          ...current,
          [offer.offerId]: { ...next, revision },
        })),
    };
  };

  const card = (offer: ProductOffer) => (
    <div key={offer.offerId} data-product-offer={offer.offerId}>
      {offer.lastChoice ? (
        <PurchaseChoiceCard
          offer={offer}
          choice={offer.lastChoice}
          onChanged={changed}
          draft={{
            value: drafts[offer.offerId] ?? null,
            onChange: (next) =>
              setDrafts((current) => ({ ...current, [offer.offerId]: next })),
          }}
        />
      ) : (
        <ProductOfferCard
          offer={offer}
          inLine={
            inLines.has(offer.offerId) && !expiredLogins.has(offer.offerId)
          }
          lineTimedOut={timedOut.has(offer.offerId)}
          onChanged={changed}
          approvalPick={approvalPick(offer)}
          offerChoice={{
            value: choices[offer.offerId] ?? null,
            onChange: (next) =>
              setChoices((current) => ({ ...current, [offer.offerId]: next })),
          }}
        />
      )}
    </div>
  );
  const answerOf = (offer: ProductOffer) =>
    outside(offer) &&
    offer.rootExecutionId !== null &&
    shownAnswers.has(offer.rootExecutionId)
      ? offer.rootExecutionId
      : null;
  // 승인을 기다리는 주문서와 사람이 고르거나 바뀐 금액을 확인할 마지막 선택은 사람이 할 일이다. 띄운 답이 화면에 없어도 대화 맨 아래에 그리고 확인할 일로 센다.
  // 수명이 지났는지는 서버가 읽을 때 정한다. 카드 안의 단추는 카드가 서버 시각으로 끈다.
  const awaiting = (offer: ProductOffer) =>
    offer.lastChoice
      ? personStage(offer.lastChoice)
      : offer.purchaseApproval?.status === "READY";
  const looseOffer = (offer: ProductOffer) =>
    outside(offer) &&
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
    awaitingCount: offers.filter((offer) => awaiting(offer) && outside(offer))
      .length,
    /** 그 번호의 카드에 다시 찾기를 청하고 받은 카드로 바꾼다. 막힌 준비 넘기기 카드가 부른다 */
    retry: (offerId: string) =>
      void retryProductOffer(offerId).then((result) =>
        changed(result.ok ? result.data : null),
      ),
    /** 그 번호의 카드다. 일 카드의 줄이 단계와 알약을 고르는 데 쓴다. 아직 읽지 못했으면 null 이다 */
    offerOf: (offerId: string): ProductOffer | null =>
      offers.find((offer) => offer.offerId === offerId) ?? null,
    /** 일 카드의 줄 안에 그릴 그 번호의 카드다. 아직 읽지 못했으면 null 이다 */
    renderInLine: (offerId: string): ReactNode => {
      const offer = offers.find((row) => row.offerId === offerId);
      return offer ? card(offer) : null;
    },
    /** 그린 카드가 바뀌면 바뀌는 값이다. 맨 아래 따라가기가 카드의 높이도 본다 */
    version: offers
      .filter(
        (offer) =>
          answerOf(offer) !== null ||
          looseOffer(offer) ||
          inLines.has(offer.offerId),
      )
      .map(
        (offer) =>
          `${offer.offerId}:${offer.status}:${answerOf(offer)}:${offer.purchaseApproval?.revision ?? ""}${offer.purchaseApproval?.status ?? ""}:${offer.lastChoice?.revision ?? ""}${offer.lastChoice?.stage ?? ""}`,
      )
      .join(","),
  };
}

/**
 * 대화에 그린 일 카드의 줄이 띄운 카드 번호(`inLines`)와, 시간 지남인 줄의 가장 새 카드 번호(`timedOut`)다. 하위 작업 하나가 기다리는 카드는
 * 가장 새 카드 하나다(purchase-flow design 「다시 찾기」).
 */
export function lineOfferSets(cards: readonly TaskCard[]) {
  const lines = cards.flatMap((card) => card.subtasks);
  return {
    inLines: new Set(lines.flatMap((line) => line.offerIds ?? [])),
    expiredLogins: new Set(
      lines.flatMap((line) =>
        line.timedOut === "LOGIN" ? (line.offerIds ?? []) : [],
      ),
    ),
    timedOut: new Set(
      lines.flatMap((line) => {
        const latest = line.offerIds?.at(-1);
        return line.state === "TIMED_OUT" && line.timedOut !== "LOGIN" && latest
          ? [latest]
          : [];
      }),
    ),
  };
}

/** 승인 칸이 처음 보인 개정을 적는다. 그 뒤 더 새 개정이 오면 조건이 바뀌었다고 알린다. 새로 적을 것이 없으면 같은 값을 돌려준다. */
function firstSeen(
  current: Record<string, number>,
  offers: ProductOffer[],
): Record<string, number> {
  const fresh = offers.flatMap((offer) =>
    offer.purchaseApproval && !Object.hasOwn(current, offer.offerId)
      ? [[offer.offerId, offer.purchaseApproval.revision] as const]
      : [],
  );
  return fresh.length === 0
    ? current
    : { ...current, ...Object.fromEntries(fresh) };
}
