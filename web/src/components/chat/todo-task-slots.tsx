"use client";

import type { ReactNode } from "react";
import type { CardList } from "@/lib/card-list";
import type { DeliveryRef, TaskCard } from "@/lib/task-card";
import { DeliveryRetry } from "./delivery-retry";

/**
 * 그 답 아래에 그릴 카드를 모으는 함수를 만든다. 상품 고르기와 맡긴 일 카드에 붙지 않은 승인(`offered`), 맡긴 일 카드, 할 일 줄(`todos`) 차례다.
 * 그 답의 넘기기 카드는 요청 카드 자리(`useBrowserCards` 의 `cardFor`)에 그린다.
 * 맡긴 답이 없는 카드(`answerExecutionId` 가 null)는 답 아래에 두지 않고 그 질문 아래(`@/lib/task-card-slots` 의 `questionTaskCards`)에 둔다.
 * 답도 질문도 없던 카드가 끝나면 그 결과 답(`results`) 아래에 둔다.
 */
export function answerTaskSlots({
  cards,
  results,
  offered,
  todos,
  taskView,
}: {
  cards: readonly TaskCard[];
  /** 결과 답의 실행 번호마다 그 아래에 둘 끝난 카드다 */
  results: ReadonlyMap<number, readonly TaskCard[]>;
  offered: CardList;
  todos: CardList;
  taskView: (card: TaskCard) => ReactNode;
}) {
  return (executionId: number | null | undefined): ReactNode => {
    const mine =
      executionId === null || executionId === undefined
        ? []
        : [
            ...cards.filter((card) => card.answerExecutionId === executionId),
            ...(results.get(executionId) ?? []),
          ];
    const slots = [
      ...offered.forAnswer(executionId),
      ...mine.map(taskView),
      ...todos.forAnswer(executionId),
    ];
    return slots.length === 0 ? null : slots;
  };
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
