import { combinationOf, type ChoicePick } from "./combination.ts";
import type { LastChoice } from "./contract.ts";

/**
 * 이번 구성에서 쓸 수 있는 포인트 상한이다. 잔액이나 허용액, 결제 조건을 다 읽지 못했으면 0 이다. 서버의 `Terms.limit` 와 같은 식이다
 */
export function pointsLimit(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
): number {
  const terms = choice.conditions;
  if (
    !terms?.ready ||
    !terms.pointsSupported ||
    terms.balanceKrw === undefined ||
    terms.usableKrw === undefined ||
    choice.orderTotalKrw === undefined
  )
    return 0;
  return Math.min(choice.orderTotalKrw, terms.balanceKrw, terms.usableKrw);
}

/** 이 카드로는 포인트를 얼마를 써도 안 되는 까닭이다. 쓸 수 있다고 읽은 금액이 하나라도 있으면 없다 */
export function pointsBlocked(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  cardId: string | null,
): string | null {
  const rows = choice.conditions?.combinations ?? [];
  const every =
    (cardId === null
      ? undefined
      : rows.find((r) => r.cardId === cardId && r.pointsKrw === undefined)) ??
    rows.find((r) => r.cardId === undefined && r.pointsKrw === undefined);
  if (every?.unavailableReason === undefined) return null;
  return readPoints(choice, cardId).length > 0 ? null : every.unavailableReason;
}

/**
 * 이 카드로 쓸 수 있다고 읽은 포인트다. 많은 것부터 준다. 모든 포인트의 줄은 카드로 낼 돈이 1원이라도 남는 가장 많은 금액과, 카드 없이 낼 수 있는
 * 합계 전부를 후보로 본다.
 */
export function readPoints(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  cardId: string | null,
): number[] {
  const limit = pointsLimit(choice);
  const amounts = (choice.conditions?.combinations ?? []).flatMap((row) => [
    row.pointsKrw ?? limit,
    row.orderTotalKrw ?? 0,
    row.pointsKrw === undefined && row.orderTotalKrw !== undefined
      ? Math.min(limit, row.orderTotalKrw - 1)
      : 0,
  ]);
  return [...new Set(amounts)]
    .filter((pointsKrw) => pointsKrw > 0 && pointsKrw <= limit)
    .filter(
      (pointsKrw) =>
        combinationOf(choice, { pointsKrw, cardId })?.orderTotalKrw !==
        undefined,
    )
    .sort((left, right) => right - left);
}

/**
 * 서버가 준 처음 값이다. 고른 카드가 없고 확인한 카드가 하나뿐이면 그 카드를 고른다. 비서가 쓸 카드를 정하지 못해 비워 두라고 했으면
 * (`leaveCardEmpty`) 하나뿐이어도 고르지 않는다(스펙 「카드와 포인트의 기본값」).
 */
export function initialPick(choice: LastChoice): ChoicePick {
  const cards = choice.conditions?.cards ?? [];
  const cardId =
    choice.cardId ??
    (cards.length === 1 && !choice.conditions?.leaveCardEmpty
      ? cards[0].id
      : null);
  return { pointsKrw: usablePoints(choice, choice.pointsKrw, cardId), cardId };
}

/** 쓰려는 포인트를 상한에 맞춘다. 그 카드와 함께 쓸 수 없으면 0원이다 */
export function usablePoints(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  pointsKrw: number,
  cardId: string | null,
): number {
  return pointsBlocked(choice, cardId) === null
    ? Math.min(pointsKrw, pointsLimit(choice))
    : 0;
}
