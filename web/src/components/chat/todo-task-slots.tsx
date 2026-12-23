"use client";

import type { ReactNode } from "react";
import type { DeliveryRef, TaskCard } from "@/lib/task-card";
import { DeliveryRetry } from "./delivery-retry";

type ForAnswer = (executionId: number | null | undefined) => ReactNode;
type ListForAnswer = (executionId: number | null | undefined) => ReactNode[];

/**
 * 그 답 아래에 그릴 카드를 모으는 함수를 만든다. 상품 고르기, 맡긴 일 카드에 붙지 않은 승인, 맡긴 일 카드, 할 일 줄 차례다.
 * 그 답의 넘기기 카드는 요청 카드 자리(`useBrowserCards` 의 `cardFor`)에 그린다.
 * 맡긴 답이 없는 카드(`answerExecutionId` 가 null)는 답 아래에 두지 않고 그 질문 아래(`@/lib/task-card-slots` 의 `questionTaskCards`)에 둔다.
 */
export function answerTaskSlots({
  cards,
  followUpsFor,
  approvalsFor,
  offersFor,
  taskView,
}: {
  cards: readonly TaskCard[];
  followUpsFor: ListForAnswer;
  approvalsFor: ForAnswer;
  offersFor: ListForAnswer;
  taskView: (card: TaskCard) => ReactNode;
}) {
  return (executionId: number | null | undefined): ReactNode => {
    const mine =
      executionId === null || executionId === undefined
        ? []
        : cards.filter((card) => card.answerExecutionId === executionId);
    const followUpCards = followUpsFor(executionId);
    const answerApprovals = approvalsFor(executionId);
    const answerOffers = offersFor(executionId);
    if (
      mine.length === 0 &&
      followUpCards.length === 0 &&
      answerApprovals === null &&
      answerOffers.length === 0
    )
      return null;

    return [
      // 상품 고르기 카드는 그 카드가 연 승인 카드보다 먼저 그린다.
      ...answerOffers,
      // 맡긴 일 카드에 붙지 않은 그 답의 승인 카드다. 답 바로 아래, 맡긴 일 카드보다 먼저 그린다.
      answerApprovals,
      ...mine.map(taskView),
      ...followUpCards,
    ];
  };
}

/** 실패한 결과 전달을 그릴 메시지별로 나눈다. 가리키는 메시지가 지금 그려지지 않으면 `tail` 이다. */
export function failedDeliveryPlaces(
  deliveries: readonly DeliveryRef[],
  visible: readonly { turn: { id: number | string } }[],
): { byMessage: Map<number, DeliveryRef[]>; tail: DeliveryRef[] } {
  const shown = new Set(visible.map(({ turn }) => turn.id));
  const byMessage = new Map<number, DeliveryRef[]>();
  const tail: DeliveryRef[] = [];
  for (const delivery of deliveries) {
    const target = delivery.afterMessageId;
    if (typeof target === "number" && shown.has(target))
      byMessage.set(target, [...(byMessage.get(target) ?? []), delivery]);
    else tail.push(delivery);
  }
  return { byMessage, tail };
}

/**
 * 알림 줄도 결과 답도 없는 실패하거나 멈춘 결과 전달의 「결과 다시 전달」 이다. 결과 답 turn 이 실패하면 답이 남지 않아 따로 그린다
 * (docs/features/agent/agent-skill/flow.md 의 「결과 다시 전달」).
 */
export function failedDeliveryRows(
  deliveries: readonly DeliveryRef[],
  onRetry: ((deliveryId: number) => void) | undefined,
  retrying: boolean,
): ReactNode[] {
  return deliveries.map((delivery) => (
    <div
      key={`delivery-${delivery.deliveryId}`}
      data-testid="failed-delivery"
      data-delivery-id={delivery.deliveryId}
      className="px-4"
    >
      <DeliveryRetry
        deliveryId={delivery.deliveryId}
        status={delivery.status}
        onRetry={onRetry}
        retrying={retrying}
        className="justify-center"
      />
    </div>
  ));
}
