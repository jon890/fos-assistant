import {
  chargeOf,
  combinationOf,
  nearestRow,
  type ChoicePick,
} from "./combination.ts";
import type { LastChoice } from "./contract.ts";
import { pointsLimit, readPoints } from "./points.ts";
import { won } from "./won.ts";

const UNREAD =
  "이 결제수단의 할인과 합계를 아직 읽지 않았어요. 합계를 읽으면 고를 수 있어요.";

/**
 * 고른 포인트가 읽은 합계보다 커서 고를 수 없을 때의 한도 안내다. 합계는 이미 읽었으므로 다시 읽지 않는다. 카드의 줄이면 카드로 낼 돈이 남아야
 * 하고, 카드 없는 줄이면 전액까지 쓸 수 있다. 기준 합계를 포인트로 모두 내는 것은 카드 없는 다른 조합이라, 카드 없는 줄을 읽기 전에는 한도를 모른다.
 */
export function pointsOver(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): string | null {
  if (combinationOf(choice, pick) !== null) return null;
  if (
    pick.pointsKrw === choice.orderTotalKrw &&
    nearestRow(choice, { ...pick, cardId: null }) === undefined
  )
    return null;
  const row = nearestRow(choice, pick);
  if (row?.orderTotalKrw === undefined) return null;
  return row.cardId === undefined
    ? `포인트는 ${won(row.orderTotalKrw)}까지 쓸 수 있어요.`
    : `이 카드로는 포인트를 ${won(row.orderTotalKrw)}보다 적게 쓸 수 있어요.`;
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
    pointsOver(choice, pick) === null
  );
}

/**
 * 마지막 단추를 누를 수 있는가. 서버의 `LastChoice.choose` 와 같은 조건을 화면에서 먼저 본다. 서버가 다시 확인한다.
 * 준비만 맡겼으면 포인트와 카드를 보내지 않는다. 구매는 합계를 읽은 조합만, 청구액이 0원이면 카드 없이, 아니면 확인한 카드 하나로 진행한다.
 */
export function commitBlocked(
  choice: LastChoice,
  pick: ChoicePick,
): string | null {
  const terms = choice.conditions;
  if (choice.intent === "PREPARE" || choice.stage !== "READY" || !terms?.ready)
    return choice.canCommit ? null : blockedReason(choice);
  const limit = pointsLimit(choice);
  if (
    !Number.isSafeInteger(pick.pointsKrw) ||
    pick.pointsKrw < 0 ||
    pick.pointsKrw > limit
  )
    return `포인트는 0원부터 ${won(limit)}까지 쓸 수 있어요.`;
  const row = combinationOf(choice, pick);
  const total = row?.orderTotalKrw;
  if (total !== pick.pointsKrw) {
    if (terms.cards.length === 0) return cardlessReason(choice, pick);
    if (!terms.cards.some((card) => card.id === pick.cardId))
      return "결제할 카드를 골라 주세요.";
  }
  if (row === null) return pointsOver(choice, pick) ?? UNREAD;
  if (total === undefined)
    return row.unavailableReason ?? "함께 쓸 수 없는 조합이에요.";
  return overBudgetReason(choice, total);
}

/** 확인한 카드가 없는 주문은 포인트로 전액을 내야만 진행한다. 전액의 합계를 아직 읽지 않았으면 그만두라고 하지 않고 읽게 한다. 전액이 예산을 넘으면 읽어도 진행할 수 없으므로 권하지 않는다 */
function cardlessReason(choice: LastChoice, pick: ChoicePick): string {
  const paid = readPoints(choice, null).filter(
    (pointsKrw) => chargeOf(choice, { pointsKrw, cardId: null }) === 0,
  );
  if (paid.length > 0)
    // 많은 것부터 있으므로 마지막 금액이 예산을 넘으면 나머지도 넘는다.
    return (
      overBudgetReason(choice, paid[paid.length - 1]) ??
      "카드를 고를 수 없어요. 포인트를 전액 쓰면 진행할 수 있어요."
    );
  const whole = { pointsKrw: pointsLimit(choice), cardId: null };
  if (whole.pointsKrw === choice.orderTotalKrw && unread(choice, whole))
    return (
      overBudgetReason(choice, whole.pointsKrw) ??
      (pick.pointsKrw === whole.pointsKrw
        ? UNREAD
        : "카드를 고를 수 없어요. 포인트 전액을 고른 뒤 합계를 읽으면 진행할 수 있어요.")
    );
  return "카드를 고를 수 없어 진행할 수 없어요. 그만두고 다른 후보를 찾아 주세요.";
}

function overBudgetReason(
  choice: Pick<LastChoice, "budgetKrw">,
  totalKrw: number,
): string | null {
  return choice.budgetKrw !== undefined && totalKrw > choice.budgetKrw
    ? `예산 ${won(choice.budgetKrw)}을 넘어 고를 수 없어요.`
    : null;
}

/** 서버가 단추를 끈 까닭이다. 화면이 아는 값으로만 고른다 */
function blockedReason(choice: LastChoice): string | null {
  if (choice.stage !== "READY") return null;
  const terms = choice.conditions;
  if (!terms?.ready)
    return terms?.failureReason ?? "결제 조건을 다 읽지 못했어요.";
  return choice.orderTotalKrw === undefined
    ? null
    : overBudgetReason(choice, choice.orderTotalKrw);
}

/** 마지막 단추의 글이다. 금액과 동작을 함께 적는다(스펙 REQ4, REQ8) */
export function commitLabel(choice: LastChoice, pick: ChoicePick): string {
  if (choice.intent === "PREPARE") return "주문서 준비";
  const charge = chargeOf(choice, pick);
  if (charge === null) return "구매 진행";
  // 전액 포인트면 「0원 구매 진행」 이 돈이 나가지 않는 것처럼 읽힌다. 쓰는 포인트를 적는다.
  return charge === 0 && pick.pointsKrw > 0
    ? `포인트 ${won(pick.pointsKrw)}으로 구매 진행`
    : `${won(charge)} 구매 진행`;
}
