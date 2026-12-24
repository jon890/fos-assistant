import type { components } from "./contracts/generated/control-plane.ts";
import { callConnectorApi } from "./connector-action.ts";

/**
 * 주문서 최종 구매 승인 카드다(docs/features/connectors/purchase-flow/design.md 의 「PR4b 구매 승인 카드」).
 * 금액은 서버가 봉인한 주문서로 계산한 값만 그린다. 화면은 포인트 선택과 카드만 보내고, 서버가 같은 개정의 값으로 다시 계산한다.
 * 카드는 사이트와 무관한 두 묶음 `facts` 와 `choices` 로 그린다(같은 설계의 「승인 카드의 칸 계약」, 「PR7 카드 한 장(웹)」).
 */

type ApprovalView = components["schemas"]["PurchaseApprovalView"];
export type PurchasePointsMode = components["schemas"]["PurchasePointsMode"];
export type PurchaseDecisionBody =
  components["schemas"]["PurchaseApprovalDecision"];
export type PurchaseFact = components["schemas"]["PurchaseFact"];

/** 포인트 묶음(`points`)의 선택지다. 금액을 바꾸는 묶음은 이것 하나다 */
export type PurchasePointOption = {
  id: PurchasePointsMode;
  label: string;
  pointsKrw: number;
  chargeKrw: number;
  enabled: boolean;
};
/** 결제 수단 묶음(`payment_method`)의 선택지다. 서버가 부여한 카드 번호와 가린 이름이다 */
export type PurchaseMethodOption = { id: string; label: string };

/**
 * 승인 카드의 고를 묶음이다. 화면은 묶음 종류로만 그리고 사이트 이름을 모른다. 선택지 id 는 승인 요청의 `pointsMode` 와 `cardId` 에
 * 그대로 쓴다.
 */
export type PurchaseChoiceGroup =
  | {
      kind: "points";
      selected: PurchasePointsMode | null;
      options: PurchasePointOption[];
    }
  | {
      kind: "payment_method";
      selected: string | null;
      options: PurchaseMethodOption[];
    };

/**
 * 화면이 그리는 승인 카드다. 계약의 옛 칸(`pointChoices`, `cards`, `defaultCardId`, `defaultPointsMode`)은 읽지 않고 `facts` 와
 * `choices` 두 묶음만 옮긴다.
 */
export type PurchaseApproval = Omit<
  ApprovalView,
  | "pointChoices"
  | "cards"
  | "defaultCardId"
  | "defaultPointsMode"
  | "facts"
  | "choices"
> & {
  facts: PurchaseFact[];
  choices: PurchaseChoiceGroup[];
};

const POINTS_MODES = ["ALL", "NONE"] as const;
const STATUSES = [
  "READY",
  "WAITING",
  "EXECUTING",
  "FINISHED",
  "EXPIRED",
] as const;
const DECISIONS = ["APPROVE", "MANUAL", "STOP"] as const;
const AMOUNT_BOUND = 1_000_000_000;
const CARDS_MAX = 20;
const FACTS_MAX = 10;
const GROUPS_MAX = 10;
const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** 승인 칸에서 고른 포인트 선택과 카드다. */
export type PurchasePick = {
  pointsMode: PurchasePointsMode | null;
  cardId: string | null;
};

/** 포인트 묶음의 선택지다. 읽을 때 포인트 묶음이 늘 있게 걸렀다 */
export function pointOptions(
  approval: PurchaseApproval,
): PurchasePointOption[] {
  for (const group of approval.choices)
    if (group.kind === "points") return group.options;
  return [];
}

/** 결제 수단 묶음의 선택지다. 등록 카드가 없으면 빈 목록이다 */
export function methodOptions(
  approval: PurchaseApproval,
): PurchaseMethodOption[] {
  for (const group of approval.choices)
    if (group.kind === "payment_method") return group.options;
  return [];
}

/** 그 포인트 선택의 금액이다. 서버가 낸 포인트 묶음에서 찾는다. */
export function pointChoice(
  approval: PurchaseApproval,
  mode: PurchasePointsMode,
): PurchasePointOption | null {
  return pointOptions(approval).find((option) => option.id === mode) ?? null;
}

/**
 * 처음 고른 값이다. 포인트는 서버가 고른 선택지(`selected`)를 쓰되 고를 수 없으면 고를 수 있는 다른 선택지를 쓴다.
 * 카드는 서버가 마지막 카드로 확인한 것만 미리 고른다. 확인하지 못했으면 사람이 고른다.
 */
export function initialPurchaseChoice(
  approval: PurchaseApproval,
): PurchasePick {
  let selectedPoints: PurchasePointsMode | null = null;
  let cardId: string | null = null;
  for (const group of approval.choices) {
    if (group.kind === "points") selectedPoints = group.selected;
    else cardId = group.selected;
  }
  const enabled = pointOptions(approval).filter((option) => option.enabled);
  const pointsMode =
    enabled.find((option) => option.id === selectedPoints)?.id ??
    enabled[0]?.id ??
    null;
  return { pointsMode, cardId };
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
  if (
    cardId === null ||
    !methodOptions(approval).some((option) => option.id === cardId)
  )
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

/** 화면에 보일 상태다. 승인 전이거나 다른 결제를 기다리는 카드는 수명이 지나면 만료로 본다. */
export function purchaseApprovalStatus(
  approval: PurchaseApproval,
  now: number,
): PurchaseApproval["status"] {
  const pending = approval.status === "READY" || approval.status === "WAITING";
  return pending && Date.parse(approval.expiresAt) <= now
    ? "EXPIRED"
    : approval.status;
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
 * 금액이 맞지 않는 카드는 그리지 않는다. 결제 단추에 틀린 금액이 보이지 않게 한다. 고를 묶음은 `choices` 만 읽는다.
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
    !STATUSES.includes(item.status as (typeof STATUSES)[number])
  )
    return null;
  const total = item.orderTotalKrw as number;
  const choices = safeChoices(item.choices, total);
  if (!choices) return null;
  return {
    offerId: item.offerId,
    revision: item.revision as number,
    expiresAt,
    title,
    options: item.options as string[],
    quantity: item.quantity as number,
    orderTotalKrw: total,
    usablePointsKrw: item.usablePointsKrw as number,
    status: item.status as PurchaseApproval["status"],
    facts: safeFacts(item.facts),
    choices,
  };
}

/** 읽기 전용 확인 줄이다. 결제 직전 대조에 쓰지 않으므로 틀린 줄만 빼고 카드는 그린다. */
function safeFacts(value: unknown): PurchaseFact[] {
  if (!Array.isArray(value)) return [];
  return value.slice(0, FACTS_MAX).flatMap((raw) => {
    const row = object(raw);
    const kind = row && text(row.kind, 40);
    const line = row && text(row.text, 200);
    return kind && line ? [{ kind, text: line }] : [];
  });
}

/**
 * 고를 묶음이다. 포인트 묶음은 꼭 있어야 하고 같은 종류가 둘이면 틀린 카드다. 화면이 모르는 종류는 승인 요청에 넣을 칸이 없어 빼고 그린다.
 * 서버가 고른 값(`selected`)이 선택지에 없으면 고르지 않은 것으로 본다.
 */
function safeChoices(
  value: unknown,
  total: number,
): PurchaseChoiceGroup[] | null {
  if (!Array.isArray(value) || value.length > GROUPS_MAX) return null;
  const groups: PurchaseChoiceGroup[] = [];
  const kinds = new Set<string>();
  for (const raw of value) {
    const row = object(raw);
    if (!row || typeof row.kind !== "string" || kinds.has(row.kind))
      return null;
    kinds.add(row.kind);
    if (row.kind === "points") {
      const options = safePointOptions(row.options, total);
      if (!options) return null;
      groups.push({
        kind: "points",
        selected:
          options.find((option) => option.id === row.selected)?.id ?? null,
        options,
      });
    } else if (row.kind === "payment_method") {
      const options = safeMethodOptions(row.options);
      if (!options) return null;
      groups.push({
        kind: "payment_method",
        selected:
          options.find((option) => option.id === row.selected)?.id ?? null,
        options,
      });
    }
  }
  return kinds.has("points") ? groups : null;
}

/** 선택지마다 사용액과 청구액의 합이 주문 금액과 같아야 한다. */
function safePointOptions(value: unknown, total: number) {
  if (!Array.isArray(value) || value.length > POINTS_MODES.length) return null;
  const options: PurchasePointOption[] = [];
  for (const raw of value) {
    const row = object(raw);
    const label = row && text(row.label, 40);
    if (
      !row ||
      !label ||
      !POINTS_MODES.includes(row.id as PurchasePointsMode) ||
      options.some((option) => option.id === row.id) ||
      !amount(row.pointsKrw) ||
      !amount(row.chargeKrw) ||
      (row.pointsKrw as number) + (row.chargeKrw as number) !== total ||
      typeof row.enabled !== "boolean"
    )
      return null;
    options.push({
      id: row.id as PurchasePointsMode,
      label,
      pointsKrw: row.pointsKrw as number,
      chargeKrw: row.chargeKrw as number,
      enabled: row.enabled,
    });
  }
  return options;
}

function safeMethodOptions(value: unknown) {
  if (!Array.isArray(value) || value.length > CARDS_MAX) return null;
  const options: PurchaseMethodOption[] = [];
  for (const raw of value) {
    const row = object(raw);
    const label = row && text(row.label, 80);
    if (
      !row ||
      typeof row.id !== "string" ||
      !UUID_PATTERN.test(row.id) ||
      !label ||
      options.some((option) => option.id === row.id)
    )
      return null;
    options.push({ id: row.id, label });
  }
  return options;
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
