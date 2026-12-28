import type { ChoiceCombination, LastChoice } from "./contract.ts";

/** 마지막 카드에서 고른 값이다. 서버의 기본값에 사람이 바꾼 값(`ChangedPick`)을 얹은 결과라, 사람이 바꾼 값은 개정이 올라도 남는다 */
export type ChoicePick = { pointsKrw: number; cardId: string | null };

/**
 * 고른 카드와 포인트에 맞는 줄이다. 서버의 `Terms.combinationOf` 와 같은 차례로 찾는다. 카드의 줄이 카드 없는 줄보다, 포인트가 같은 줄이
 * 모든 포인트의 줄보다 먼저다. 카드 없는 줄의 합계를 포인트로 모두 내면 그 줄을 쓴다. 없으면 합계를 읽지 않은 조합이다. 서버와 달리, 고른 카드로 낼 수
 * 있는 줄이 없으면 전액이 안 된다는 카드 없는 줄도 주어 화면이 그 까닭을 보이게 한다. 서버는 그 조합을 맡기지 않는다.
 */
export function combinationOf(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): ChoiceCombination | null {
  const any = nearestRow(choice, { ...pick, cardId: null });
  if (any?.orderTotalKrw === pick.pointsKrw) return any;
  const found = nearestRow(choice, pick);
  if (
    found?.orderTotalKrw !== undefined &&
    pick.pointsKrw < found.orderTotalKrw
  )
    return found;
  if (
    any?.unavailableReason !== undefined &&
    pick.pointsKrw > 0 &&
    pick.pointsKrw === choice.orderTotalKrw
  )
    return any;
  return found?.unavailableReason !== undefined ? found : null;
}

/** 포인트가 합계보다 큰지는 보지 않고 찾은, 고른 카드와 포인트에 가장 가까운 줄이다 */
function nearestRow(
  choice: Pick<LastChoice, "conditions">,
  { pointsKrw, cardId }: ChoicePick,
): ChoiceCombination | undefined {
  const rows = choice.conditions?.combinations ?? [];
  const row = (card: string | undefined) =>
    rows.find((r) => r.cardId === card && r.pointsKrw === pointsKrw) ??
    (pointsKrw > 0
      ? rows.find((r) => r.cardId === card && r.pointsKrw === undefined)
      : undefined);
  return (cardId === null ? undefined : row(cardId)) ?? row(undefined);
}

/**
 * 고른 포인트가 읽은 합계보다 커서 고를 수 없을 때 그 한도가 되는 합계다. 합계는 이미 읽었으므로 다시 읽지 않는다. 카드의 줄이면(`withCard`)
 * 카드로 낼 돈이 남아야 하고, 카드 없는 줄이면 전액까지 쓸 수 있다. 기준 합계를 포인트로 모두 내는 것은 카드 없는 다른 조합이라, 카드 없는 줄을
 * 읽기 전에는 한도를 모른다.
 */
export function pointsCap(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): { totalKrw: number; withCard: boolean } | null {
  if (combinationOf(choice, pick) !== null) return null;
  if (
    pick.pointsKrw === choice.orderTotalKrw &&
    nearestRow(choice, { ...pick, cardId: null }) === undefined
  )
    return null;
  const row = nearestRow(choice, pick);
  return row?.orderTotalKrw === undefined
    ? null
    : { totalKrw: row.orderTotalKrw, withCard: row.cardId !== undefined };
}

/** 조건은 읽었지만 고른 조합의 합계를 읽지 않아 비서에게 다시 읽게 할 수 있는가. 고른 것이 없으면 물을 조합도 없다 */
export function unread(choice: LastChoice, pick: ChoicePick): boolean {
  return (
    choice.stage === "READY" &&
    choice.intent === "BUY" &&
    choice.conditions?.ready === true &&
    (pick.cardId !== null ||
      pick.pointsKrw > 0 ||
      !choice.conditions.combinations?.length) &&
    combinationOf(choice, pick) === null &&
    pointsCap(choice, pick) === null
  );
}

/** 고른 조합의 주문 합계다. 읽지 않았거나 함께 쓸 수 없으면 없다. 준비만 맡긴 일은 결제수단을 고르지 않아 주문서의 합계를, 조건을 다 읽지 못했으면 읽은 만큼의 금액을 쓴다 */
export function totalOf(
  choice: Pick<LastChoice, "intent" | "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): number | null {
  return (
    (choice.intent === "PREPARE" || choice.conditions?.ready === false
      ? choice.orderTotalKrw
      : combinationOf(choice, pick)?.orderTotalKrw) ?? null
  );
}

/** 고른 조합의 합계에서 포인트를 뺀 카드 청구액이다. 다른 조합의 합계로 셈하지 않는다 */
export function chargeOf(
  choice: Pick<LastChoice, "intent" | "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): number | null {
  const total = totalOf(choice, pick);
  return total === null ? null : total - pick.pointsKrw;
}

/** 상품 이름 옆에 보일 합계다. 맡긴 카드는 닫히거나 만료돼도 서버가 확정한 합계를, 맡기기 전에는 고른 조합의 합계를 쓴다 */
export function shownTotal(choice: LastChoice, pick: ChoicePick) {
  return choice.committed
    ? choice.orderTotalKrw
    : (totalOf(choice, pick) ?? undefined);
}
