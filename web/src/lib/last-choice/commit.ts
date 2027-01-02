import {
  chargeOf,
  combinationOf,
  pointsCap,
  unread,
  type ChoicePick,
} from "./combination.ts";
import type { LastChoice } from "./contract.ts";
import { pointsLimit, readPoints } from "./points.ts";
import { shipped } from "./shipping.ts";
import { won } from "./won.ts";

const UNREAD =
  "이 결제수단의 할인과 합계를 아직 읽지 않았어요. 합계를 읽으면 고를 수 있어요.";

const PICK_CARD = "결제할 카드를 골라 주세요.";

/** 결제 조건을 다 읽지 못한 카드인가. 이때 금액은 읽은 만큼이라 주문 합계가 아닐 수 있다. 맡길 수 있는지와 상관없다 */
export function partlyRead(choice: Pick<LastChoice, "conditions">): boolean {
  return choice.conditions?.ready === false;
}

/** 맡긴 뒤의 금액이 주문 합계가 아닐 수 있는가. 금액이 바뀌었으면 승인할 때 조건을 다 읽었는지와 상관없이 서버가 알린 값을 따른다 */
export function totalUnread(
  choice: Pick<LastChoice, "conditions" | "change">,
): boolean {
  return choice.change === undefined
    ? partlyRead(choice)
    : choice.change.totalUnread === true;
}

/** 바뀌기 전 금액의 이름이다. 뒤 금액의 합계를 읽지 못했거나 다 읽지 못한 채 승인했으면 "읽은 금액" 이다 */
function previousName(
  choice: Pick<LastChoice, "conditions" | "change">,
): string {
  return totalUnread(choice) || partlyRead(choice) ? "읽은 금액" : "주문 합계";
}

/** 카드가 지금 보이는 금액의 이름이다. 바뀐 금액의 답을 기다리거나 거절한 카드는 서버가 앞 금액을 보내므로 그 이름을 쓴다 */
export function totalName(
  choice: Pick<LastChoice, "conditions" | "change" | "stage">,
): string {
  if (choice.stage === "PRICE" || choice.stage === "DECLINED")
    return previousName(choice);
  return totalUnread(choice) ? "읽은 금액" : "주문 합계";
}

/** 바뀐 금액의 전과 뒤를 적은 글이다. 읽은 주문 합계만 "주문 합계" 라고 한다. 다 읽지 못한 채 승인한 앞 금액은 뒤에 합계를 읽었어도 "읽은 금액" 이다 */
export function changedTotals(
  choice: Pick<LastChoice, "conditions" | "change">,
): string | null {
  const change = choice.change;
  if (change === undefined) return null;
  const unread = totalUnread(choice);
  const after = unread || !partlyRead(choice) ? "" : "주문 합계 ";
  return `${previousName(choice)} ${won(change.previousTotalKrw)} → ${after}${won(change.orderTotalKrw)}`;
}

/** 오른 금액이 주문 합계를 읽은 것이 아닐 때의 안내다. 승인한 배송비를 더한 금액일 수도, 배송비를 몰라 상품 금액만일 수도 있어 둘 다에 맞는 말로 쓴다 */
export function changeWarning(choice: LastChoice): string | null {
  if (choice.change === undefined || !totalUnread(choice)) return null;
  return (
    shippingWarning(choice) ??
    "주문 합계를 읽지 못해 확인한 금액으로 계산했어요. 바로 결제되면 이 금액보다 더 나올 수 있어요."
  );
}

/** 합계나 결제수단을 다 읽지 못했지만 읽은 금액으로 구매를 맡길 수 있는 카드인가 */
export function partlyBuyable(choice: LastChoice): boolean {
  return (
    partlyRead(choice) &&
    choice.stage === "READY" &&
    choice.intent === "BUY" &&
    choice.canCommit
  );
}

/** 주문서까지만 맡긴 일에서 주문서를 열지 못할 때 사용자가 할 일이다. 비서는 바로 결제될 수 있는 단추를 누르지 않는다 */
export const PREPARE_LEFT =
  "바로 결제될 수 있는 단추는 비서가 누르지 않아요. 주문서를 열지 못하면 상품 화면에서 직접 주문하거나, 결제까지 맡기려면 사 달라고 다시 부탁해 주세요.";

/** 다 읽지 못했지만 맡길 수 있는 카드에서 못 읽은 까닭과 맡기면 어떻게 되는지를 알리는 글이다. 맡길 수 없으면 단추 위의 까닭이 대신한다 */
export function partlyNote(choice: LastChoice): string | null {
  if (!partlyRead(choice) || choice.stage !== "READY" || !choice.canCommit)
    return null;
  const next =
    choice.intent === "BUY"
      ? "모르는 값이 있어도 구매를 맡길 수 있어요. 누르기 전에 더 큰 금액을 보면 다시 물어봐요."
      : `모르는 값이 있어도 주문서 준비를 맡길 수 있어요. ${PREPARE_LEFT}`;
  return [choice.conditions?.failureReason, next].filter(Boolean).join(" ");
}

/** 배송비가 있을 수 있는데 읽지 못했을 때의 안내다. 예산이 있으면 배송비를 더해 넘을 수 있다고 함께 알린다 */
export function shippingWarning(
  choice: Pick<
    LastChoice,
    "candidates" | "candidateId" | "conditions" | "budgetKrw" | "intent"
  >,
): string | null {
  if (
    choice.intent !== "BUY" ||
    !partlyRead(choice) ||
    choice.conditions?.shippingKrw !== undefined ||
    !shipped(choice)
  )
    return null;
  const budget =
    choice.budgetKrw === undefined
      ? ""
      : ` 배송비를 더하면 예산 ${won(choice.budgetKrw)}을 넘을 수도 있어요.`;
  return `배송비를 확인하지 못했어요. 바로 결제되면 이 금액보다 더 나올 수 있어요.${budget}`;
}

/** 결제수단을 읽지 못해 어느 카드로 결제될지 모를 때의 안내다. 카드를 받는 주문이면 합계를 다 읽었어도 알린다. 포인트로 모두 내면 카드로 결제되지 않아 알리지 않는다 */
export function cardWarning(
  choice: Pick<LastChoice, "conditions" | "intent" | "orderTotalKrw">,
  pick: ChoicePick,
): string | null {
  const terms = choice.conditions;
  return choice.intent === "BUY" &&
    terms?.cards.length === 0 &&
    (partlyRead(choice) ||
      (terms.cardsSupported && chargeOf(choice, pick) !== 0))
    ? "쇼핑몰에 기본으로 정해 둔 카드와 할부로 결제될 수 있어요."
    : null;
}

/** 고른 포인트가 읽은 합계보다 커서 고를 수 없을 때의 한도 안내다 */
export function pointsOver(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): string | null {
  const cap = pointsCap(choice, pick);
  if (cap === null) return null;
  return cap.withCard
    ? `이 카드로는 포인트를 ${won(cap.totalKrw)}보다 적게 쓸 수 있어요.`
    : `포인트는 ${won(cap.totalKrw)}까지 쓸 수 있어요.`;
}

/**
 * 마지막 단추를 누를 수 있는가. 서버의 `LastChoice.choose` 와 같은 조건을 화면에서 먼저 본다. 서버가 다시 확인한다.
 * 준비만 맡겼으면 포인트와 카드를 보내지 않는다. 구매는 합계를 읽은 조합만, 청구액이 0원이면 카드 없이, 아니면 확인한 카드 하나로 진행한다.
 * 합계나 카드를 다 읽지 못했으면 읽은 금액으로 진행하고, 카드를 읽었을 때만 고르게 한다.
 */
export function commitBlocked(
  choice: LastChoice,
  pick: ChoicePick,
): string | null {
  const terms = choice.conditions;
  const picked = terms?.cards.some((card) => card.id === pick.cardId) ?? false;
  if (partlyBuyable(choice))
    return picked || !terms?.cards.length ? null : PICK_CARD;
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
    if (terms.cards.length === 0 && !terms.cardsSupported)
      return cardlessReason(choice, pick);
    if (terms.cards.length > 0 && !picked) return PICK_CARD;
  }
  if (row === null) return pointsOver(choice, pick) ?? UNREAD;
  if (total === undefined)
    return row.unavailableReason ?? "함께 쓸 수 없는 조합이에요.";
  return overBudgetReason(choice, total);
}

/** 카드를 받지 않는 주문은 포인트로 전액을 내야만 진행한다. 전액의 합계를 아직 읽지 않았으면 그만두라고 하지 않고 읽게 한다. 전액이 예산을 넘으면 읽어도 진행할 수 없으므로 권하지 않는다 */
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
  const over =
    choice.orderTotalKrw === undefined
      ? null
      : overBudgetReason(choice, choice.orderTotalKrw);
  const terms = choice.conditions;
  if (terms?.ready || over !== null) return over;
  const reason = terms?.failureReason ?? "결제 조건을 다 읽지 못했어요.";
  return choice.intent === "PREPARE"
    ? `${reason} 결제 조건을 다시 읽거나 상품 화면에서 직접 주문해 주세요.`
    : reason;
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
