import type { components } from "./contracts/generated/control-plane.ts";
import { callConnectorApi } from "./connector-action.ts";

/**
 * 주문서 최종 구매 승인 카드다(docs/features/connectors/purchase-flow/design.md 의 「PR4b 구매 승인 카드」).
 * 금액은 서버가 봉인한 주문서로 계산한 값만 그린다. 화면은 포인트 선택과 카드만 보내고, 서버가 같은 개정의 값으로 다시 계산한다.
 */

export type PurchaseApproval = components["schemas"]["PurchaseApprovalView"];
export type PurchasePointsMode = components["schemas"]["PurchasePointsMode"];
export type PurchasePointChoice = components["schemas"]["PurchasePointChoice"];
export type PurchaseDecisionBody =
  components["schemas"]["PurchaseApprovalDecision"];

const POINTS_MODES = ["ALL", "NONE"] as const;
const STATUSES = ["READY", "EXECUTING", "FINISHED", "EXPIRED"] as const;
const DECISIONS = ["APPROVE", "MANUAL", "STOP"] as const;
const AMOUNT_BOUND = 1_000_000_000;
const CARDS_MAX = 20;
const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** 승인 칸에서 고른 포인트 선택과 카드다. */
export type PurchasePick = {
  pointsMode: PurchasePointsMode | null;
  cardId: string | null;
};

/** 그 포인트 선택의 금액이다. 서버가 낸 두 선택지에서 찾는다. */
export function pointChoice(
  approval: PurchaseApproval,
  mode: PurchasePointsMode,
): PurchasePointChoice | null {
  return approval.pointChoices.find((choice) => choice.mode === mode) ?? null;
}

/**
 * 처음 고른 값이다. 포인트는 서버 기본값을 쓰되 고를 수 없으면 고를 수 있는 다른 선택지를 쓴다.
 * 카드는 서버가 마지막 카드로 확인한 것만 미리 고른다. 확인하지 못했으면 사람이 고른다.
 */
export function initialPurchaseChoice(
  approval: PurchaseApproval,
): PurchasePick {
  const enabled = approval.pointChoices.filter((choice) => choice.enabled);
  const pointsMode =
    enabled.find((choice) => choice.mode === approval.defaultPointsMode)
      ?.mode ??
    enabled[0]?.mode ??
    null;
  return { pointsMode, cardId: approval.defaultCardId ?? null };
}

/**
 * 승인 요청 본문이다. 고른 조합으로 승인할 수 없으면 `null` 이다. 포인트로 전액을 내면 카드를 보내지 않는다.
 */
export function approveBody(
  approval: PurchaseApproval,
  pointsMode: PurchasePointsMode | null,
  cardId: string | null,
): PurchaseDecisionBody | null {
  if (pointsMode === null) return null;
  const choice = pointChoice(approval, pointsMode);
  if (!choice?.enabled) return null;
  if (choice.chargeKrw === 0)
    return {
      revision: approval.revision,
      decision: "APPROVE",
      pointsMode,
      cardId: null,
    };
  if (cardId === null || !approval.cards.some((card) => card.id === cardId))
    return null;
  return {
    revision: approval.revision,
    decision: "APPROVE",
    pointsMode,
    cardId,
  };
}

/** 서버 시각으로 승인할 수 있는 카드인지 본다. 수명이 지나면 단추를 끈다. */
export function purchaseApprovalOpen(approval: PurchaseApproval, now: number) {
  return approval.status === "READY" && Date.parse(approval.expiresAt) > now;
}

export const decidePurchaseApproval = <T>(
  offerId: string,
  body: PurchaseDecisionBody,
) =>
  callConnectorApi<T>(`/api/product-offers/${offerId}/purchase-approval`, {
    method: "POST",
    body,
  });

/** 화면이 보낸 결정 본문이다. 모양이 틀리면 `null` 이다. 서버 라우트가 계약 칸만 옮긴다. */
export function safePurchaseDecision(
  value: unknown,
): PurchaseDecisionBody | null {
  const body = object(value);
  if (
    !body ||
    Object.keys(body).some(
      (key) => !["revision", "decision", "pointsMode", "cardId"].includes(key),
    ) ||
    !Number.isSafeInteger(body.revision) ||
    (body.revision as number) < 1 ||
    !DECISIONS.includes(body.decision as (typeof DECISIONS)[number])
  )
    return null;
  const decision = body.decision as (typeof DECISIONS)[number];
  if (decision !== "APPROVE") {
    if (body.pointsMode !== undefined || body.cardId != null) return null;
    return { revision: body.revision as number, decision };
  }
  if (!POINTS_MODES.includes(body.pointsMode as PurchasePointsMode))
    return null;
  if (
    body.cardId != null &&
    !(typeof body.cardId === "string" && UUID_PATTERN.test(body.cardId))
  )
    return null;
  return {
    revision: body.revision as number,
    decision,
    pointsMode: body.pointsMode as PurchasePointsMode,
    cardId: (body.cardId as string | null | undefined) ?? null,
  };
}

/**
 * Control Plane 이 준 승인 카드에서 계약 칸만 옮긴다. 모양이 틀리면 `null` 이고, 상품 카드는 승인 칸 없이 그린다.
 * 금액이 맞지 않는 카드는 그리지 않는다. 결제 단추에 틀린 금액이 보이지 않게 한다.
 */
export function safePurchaseApproval(value: unknown): PurchaseApproval | null {
  const item = object(value);
  if (!item) return null;
  const expiresAt = text(item.expiresAt, 64);
  const title = text(item.title, 200);
  if (
    typeof item.offerId !== "string" ||
    !UUID_PATTERN.test(item.offerId) ||
    !Number.isSafeInteger(item.revision) ||
    (item.revision as number) < 1 ||
    expiresAt === null ||
    Number.isNaN(Date.parse(expiresAt)) ||
    title === null ||
    !Array.isArray(item.options) ||
    item.options.length > 10 ||
    !item.options.every((option) => text(option, 200) !== null) ||
    !Number.isInteger(item.quantity) ||
    (item.quantity as number) < 1 ||
    !amount(item.orderTotalKrw) ||
    !amount(item.usablePointsKrw) ||
    !STATUSES.includes(item.status as (typeof STATUSES)[number]) ||
    !POINTS_MODES.includes(item.defaultPointsMode as PurchasePointsMode)
  )
    return null;
  const total = item.orderTotalKrw as number;
  const pointChoices = safePointChoices(item.pointChoices, total);
  const cards = safeCards(item.cards);
  if (!pointChoices || !cards) return null;
  const defaultCardId =
    typeof item.defaultCardId === "string" &&
    cards.some((card) => card.id === item.defaultCardId)
      ? item.defaultCardId
      : null;
  return {
    offerId: item.offerId,
    revision: item.revision as number,
    expiresAt,
    title,
    options: item.options as string[],
    quantity: item.quantity as number,
    orderTotalKrw: total,
    usablePointsKrw: item.usablePointsKrw as number,
    pointChoices,
    cards,
    defaultCardId,
    defaultPointsMode: item.defaultPointsMode as PurchasePointsMode,
    status: item.status as PurchaseApproval["status"],
  };
}

/** 두 선택지는 사용액과 청구액의 합이 주문 금액과 같아야 한다. */
function safePointChoices(value: unknown, total: number) {
  if (!Array.isArray(value) || value.length > POINTS_MODES.length) return null;
  const choices: PurchasePointChoice[] = [];
  for (const raw of value) {
    const row = object(raw);
    if (
      !row ||
      !POINTS_MODES.includes(row.mode as PurchasePointsMode) ||
      choices.some((choice) => choice.mode === row.mode) ||
      !amount(row.pointsKrw) ||
      !amount(row.chargeKrw) ||
      (row.pointsKrw as number) + (row.chargeKrw as number) !== total ||
      typeof row.enabled !== "boolean"
    )
      return null;
    choices.push({
      mode: row.mode as PurchasePointsMode,
      pointsKrw: row.pointsKrw as number,
      chargeKrw: row.chargeKrw as number,
      enabled: row.enabled,
    });
  }
  return choices;
}

function safeCards(value: unknown) {
  if (!Array.isArray(value) || value.length > CARDS_MAX) return null;
  const cards: { id: string; label: string }[] = [];
  for (const raw of value) {
    const row = object(raw);
    const label = row && text(row.label, 80);
    if (
      !row ||
      typeof row.id !== "string" ||
      !UUID_PATTERN.test(row.id) ||
      label === null ||
      cards.some((card) => card.id === row.id)
    )
      return null;
    cards.push({ id: row.id, label });
  }
  return cards;
}

function object(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

/** 공백이 아닌 한 줄 글이다. */
function text(value: unknown, max: number): string | null {
  return typeof value === "string" &&
    value.trim().length > 0 &&
    [...value].length <= max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(value)
    ? value
    : null;
}

function amount(value: unknown): boolean {
  return (
    Number.isSafeInteger(value) &&
    (value as number) >= 0 &&
    (value as number) < AMOUNT_BOUND
  );
}
