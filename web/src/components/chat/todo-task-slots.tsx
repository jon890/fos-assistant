"use client";

import type { ReactNode } from "react";
import type { DeliveryRef, TaskCard } from "@/lib/task-card";
import { DeliveryRetry } from "./delivery-retry";

type ForAnswer = (executionId: number | null | undefined) => ReactNode;
type ListForAnswer = (executionId: number | null | undefined) => ReactNode[];

/**
 * 그 답 아래에 그릴 카드를 모으는 함수를 만든다. 상품 고르기, 맡긴 일 카드에 붙지 않은 승인과 넘기기, 맡긴 일 카드, 할 일 줄 차례다.
 * 맡긴 답이 없는 카드(`answerExecutionId` 가 null)는 답 아래에 두지 않고 대화 끝(`looseTasks`)에 둔다.
 */
export function answerTaskSlots({
  cards,
  followUpsFor,
  approvalsFor,
  handoffsFor,
  offersFor,
  taskView,
}: {
  cards: readonly TaskCard[];
  followUpsFor: ListForAnswer;
  approvalsFor: ForAnswer;
  handoffsFor: ListForAnswer;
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
    const answerHandoffs = handoffsFor(executionId);
    const answerOffers = offersFor(executionId);
    if (
      mine.length === 0 &&
      followUpCards.length === 0 &&
      answerApprovals === null &&
      answerHandoffs.length === 0 &&
      answerOffers.length === 0
    )
      return null;

    return [
      // 상품 고르기 카드는 그 카드가 연 승인 카드보다 먼저 그린다.
      ...answerOffers,
      // 맡긴 일 카드에 붙지 않은 그 답의 승인과 넘기기 카드다. 답 바로 아래, 맡긴 일 카드보다 먼저 그린다.
      answerApprovals,
      ...answerHandoffs,
      ...mine.map(taskView),
      ...followUpCards,
    ];
  };
}

/**
 * 대화 끝에 둘 맡긴 일 카드다. 그 답이 화면에 없는 진행 중과 확인 필요 카드, 맡긴 답이 없는 카드(사람이 `/` 스킬로 맡긴 일)다.
 */
export function looseTaskCards(
  cards: readonly TaskCard[],
  shownAnswers: ReadonlySet<number>,
  active: (card: TaskCard) => boolean,
): TaskCard[] {
  return cards.filter((card) =>
    card.answerExecutionId === null
      ? true
      : active(card) && !shownAnswers.has(card.answerExecutionId),
  );
}

/**
 * 알림 줄도 결과 답도 없는 실패하거나 멈춘 결과 전달의 「결과 다시 전달」 이다. 결과 답 turn 이 실패하면 답이 남지 않아 대화 끝에 둔다
 * (docs/features/agent/agent-skill/README.md 의 「결과 다시 전달」).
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
