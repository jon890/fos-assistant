import type { components } from "./contracts/generated/control-plane.ts";
import { withParticle } from "./korean-particle.ts";

/**
 * 맡긴 구매의 마지막 선택 카드다(docs/features/connectors/purchase-flow/design.md 의 「선택과 미리 읽기」, 「화면과 서버의 계약」).
 * 서버가 봉인한 후보, 미리 읽은 조건, 합계와 청구액만 그린다. 화면은 후보와 옵션 번호, 수량, 포인트 사용액, 카드 번호만 보내고
 * 서버가 같은 개정의 값으로 다시 확인한다. Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */

type S = components["schemas"];
export type LastChoice = S["LastChoiceView"];
export type ChoiceCandidate = S["OfferCandidate"];
export type ChoiceVariant = S["OfferVariant"];
export type ChoiceRecommendation = S["OfferRecommendation"];
export type ChoiceComparison = S["OfferComparison"];
export type ChoiceStage = S["ChoiceStage"];
export type ChoiceIntent = S["ChoiceIntent"];

export const CHOICE_STAGES = [
  "CANDIDATES",
  "OPTIONS",
  "READING",
  "READY",
  "CHOSEN",
  "PRICE",
  "DECLINED",
  "EXPIRED",
  "CLOSED",
] as const satisfies readonly ChoiceStage[];
const INTENTS = ["PREPARE", "BUY"] as const satisfies readonly ChoiceIntent[];

const CONSENT_STATES = [
  "TRYING",
  "RECEIVED",
  "NOT_RECEIVED",
] as const satisfies readonly S["ChoiceConsentState"][];

/** 사람이 고르거나 확인할 차례인 단계다. 확인할 일로 센다. 시간이 지난 단계는 세지 않는다(스펙 REQ15) */
const PERSON_STAGES: readonly ChoiceStage[] = [
  "CANDIDATES",
  "OPTIONS",
  "READY",
  "PRICE",
];
/** 카드가 아직 끝나지 않아 단계 안에 펼쳐 둘 단계다. 시간이 지난 단계는 「다시 찾기」 가 남아 펼친다 */
const LIVE_STAGES: readonly ChoiceStage[] = [
  ...PERSON_STAGES,
  "READING",
  "EXPIRED",
];

/**
 * 개수 한도는 서버의 후보 검증(`ChoiceReports`)과 도구 정의(`McpToolCatalog`)와 같다. 이름과 식별자 글은 서버 도메인(`LastChoice`)처럼
 * 200자이고, 보여 주기만 하는 글은 서버가 받는 2048자까지 받는다
 */
const QUANTITY_MAX = 99;
const TEXT_MAX = 2048;
const AMOUNT_BOUND = 1_000_000_000;
const CANDIDATES_MAX = 20;
const VARIANTS_MAX = 100;
const CARDS_MAX = 20;
const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export function personStage(choice: Pick<LastChoice, "stage">): boolean {
  return PERSON_STAGES.includes(choice.stage);
}

export function liveStage(choice: Pick<LastChoice, "stage">): boolean {
  return LIVE_STAGES.includes(choice.stage);
}

/** 후보의 옵션을 묶음 이름별로 나눈다. 차례는 처음 나온 차례다 */
export function variantGroups(candidate: ChoiceCandidate) {
  const groups = new Map<string, ChoiceVariant[]>();
  for (const option of candidate.options)
    groups.set(option.group, [...(groups.get(option.group) ?? []), option]);
  return [...groups].map(([name, values]) => ({ name, values }));
}

/** 묶음마다 값이 둘 이상이면 옵션 단계에서 사람이 사진을 보고 고른다. 하나뿐이거나 없으면 후보 카드에서 바로 조건을 읽는다(스펙 REQ11) */
export function needsOptionStep(candidate: ChoiceCandidate): boolean {
  return variantGroups(candidate).some((group) => group.values.length > 1);
}

export function selectableOption(option: ChoiceVariant): boolean {
  return !option.soldOut && option.extraKrw !== undefined;
}

/** 옵션 묶음마다 추가 금액을 확인한 값이 있어야 가격을 계산할 수 있다. */
export function hasSelectableOptions(candidate: ChoiceCandidate): boolean {
  return variantGroups(candidate).every((group) =>
    group.values.some(selectableOption),
  );
}

/**
 * 옵션 단계를 열 때 미리 골라 둘 옵션이다. 묶음 이름마다 옵션 번호를 준다. 값이 하나뿐인 묶음은 그 값을, 추천한 후보는 추천한 옵션을 고른다.
 * 추천한 옵션 가운데 하나라도 고를 수 없거나 이 후보의 묶음과 맞지 않으면 추천은 쓰지 않는다. 사람이 단추를 누르기 전에는 서버로 보내지 않는다.
 */
export function prefilledOptions(
  candidate: ChoiceCandidate,
  recommendation: ChoiceRecommendation | undefined,
): Record<string, string> {
  const picked: Record<string, string> = {};
  for (const { name, values } of variantGroups(candidate))
    if (values.length === 1 && selectableOption(values[0]))
      picked[name] = values[0].id;
  if (recommendation?.candidateId !== candidate.id) return picked;
  const options = candidate.options.filter((option) =>
    recommendation.optionIds.includes(option.id),
  );
  const usable =
    options.length === recommendation.optionIds.length &&
    options.every(selectableOption) &&
    new Set(options.map((option) => option.group)).size === options.length;
  if (usable) for (const option of options) picked[option.group] = option.id;
  return picked;
}

/** 아직 고르지 않은 옵션 묶음을 알리는 글이다. 모두 골랐으면 `null` 이다 */
export function missingOptionText(
  candidate: ChoiceCandidate,
  picked: Readonly<Record<string, string>>,
): string | null {
  const missing = variantGroups(candidate).filter(
    ({ name, values }) =>
      !values.some(
        (option) => option.id === picked[name] && selectableOption(option),
      ),
  );
  return missing.length === 0
    ? null
    : `${withParticle(missing.map((group) => group.name).join(", "), "을", "를")} 골라 주세요`;
}

/** 요청한 수량만큼 산 값에 배송비를 더한 후보의 합계다. 옵션 추가 금액은 옵션을 고른 뒤 조건 읽기로 정한다. 배송비를 모르면 상품 값만이다 */
export function candidateTotal(
  candidate: ChoiceCandidate,
  quantity: number,
): number {
  return candidate.priceKrw * quantity + (candidate.shippingKrw ?? 0);
}

/**
 * 후보 옆에 보이는 배송비 글이다. 비서가 배송이 없는 상품이라고 알렸으면(`noShipping`) `null` 이다. 화면이 상품 이름으로 짐작하지 않고,
 * 알리지 않은 후보는 배송이 있는 것으로 보아 모르는 배송비도 알린다(스펙 DECISION64)
 */
export function candidateShipping(candidate: ChoiceCandidate): string | null {
  if (candidate.noShipping) return null;
  if (candidate.shippingKrw === undefined)
    return "배송비는 주문서에서 확인돼요";
  return candidate.shippingKrw === 0
    ? "무료배송"
    : `배송비 ${won(candidate.shippingKrw)} 포함`;
}

/**
 * 마지막 확인 카드의 배송비 글이다. 읽지 못했거나 배송이 없는 상품이면 `null` 이다. 배송이 없다고 알린 상품이어도 주문서에 배송비가
 * 붙었으면 낼 돈이므로 숨기지 않는다
 */
export function orderShipping(
  choice: Pick<LastChoice, "candidates" | "candidateId" | "conditions">,
): string | null {
  const fee = choice.conditions?.shippingKrw;
  if (fee === undefined) return null;
  if (fee > 0) return won(fee);
  return choice.candidates.find((row) => row.id === choice.candidateId)
    ?.noShipping
    ? null
    : "무료";
}

/**
 * 이번 구성에서 쓸 수 있는 포인트 상한이다. 잔액이나 허용액을 읽지 못했으면 0 이다. 서버의 `Terms.limit` 와 같은 식이다
 */
export function pointsLimit(
  choice: Pick<LastChoice, "conditions" | "orderTotalKrw">,
): number {
  const terms = choice.conditions;
  if (
    !terms?.pointsSupported ||
    terms.balanceKrw === undefined ||
    terms.usableKrw === undefined ||
    choice.orderTotalKrw === undefined
  )
    return 0;
  return Math.min(choice.orderTotalKrw, terms.balanceKrw, terms.usableKrw);
}

/** 마지막 카드에서 고른 값이다. 서버의 기본값에 사람이 바꾼 값(`ChangedPick`)을 얹은 결과라, 사람이 바꾼 값은 개정이 올라도 남는다 */
export type ChoicePick = { pointsKrw: number; cardId: string | null };

/** 카드와 포인트 조합마다 읽은 할인과 합계, 또는 함께 쓸 수 없는 까닭이다 */
export type ChoiceCombination = S["ChoiceCombination"];

const UNREAD =
  "이 결제수단의 할인과 합계를 아직 읽지 않았어요. 합계를 읽으면 고를 수 있어요.";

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

/** 고른 조합의 주문 합계다. 읽지 않았거나 함께 쓸 수 없으면 없다. 준비만 맡긴 일은 결제수단을 고르지 않아 주문서의 합계를 쓴다 */
export function totalOf(
  choice: Pick<LastChoice, "intent" | "conditions" | "orderTotalKrw">,
  pick: ChoicePick,
): number | null {
  return (
    (choice.intent === "PREPARE"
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

export function won(value: number): string {
  return `${new Intl.NumberFormat("ko-KR").format(value)}원`;
}

/** 미리 읽기 본문이다. 모양이 틀리면 `null` 이다. 서버 라우트가 계약 칸만 옮긴다 */
export function safePreviewBody(value: unknown) {
  const body = object(value);
  if (!body) return null;
  const selection = safeSelection(body);
  return selection && { ...selection };
}

/** 마지막 선택 본문이다. 모양이 틀리면 `null` 이다 */
export function safeCommitBody(value: unknown) {
  const body = object(value);
  if (!body || !INTENTS.includes(body.intent as ChoiceIntent)) return null;
  const selection = safeSelection(body);
  return selection && { ...selection, intent: body.intent as ChoiceIntent };
}

/** 금액 인상 확인 본문이다. 모양이 틀리면 `null` 이다 */
export function safeConfirmBody(value: unknown) {
  const body = object(value);
  if (!body || !revision(body.revision) || typeof body.accept !== "boolean")
    return null;
  return { revision: body.revision as number, accept: body.accept };
}

function safeSelection(body: Record<string, unknown>) {
  if (
    !revision(body.revision) ||
    !text(body.candidateId, 200) ||
    !Array.isArray(body.optionIds) ||
    body.optionIds.length > VARIANTS_MAX ||
    !body.optionIds.every((id) => text(id, 200)) ||
    !quantity(body.quantity) ||
    !amount(body.pointsKrw) ||
    (body.cardId !== undefined && !uuid(body.cardId))
  )
    return null;
  return {
    revision: body.revision as number,
    candidateId: body.candidateId as string,
    optionIds: [...(body.optionIds as string[])],
    quantity: body.quantity as number,
    pointsKrw: body.pointsKrw as number,
    ...(body.cardId === undefined ? {} : { cardId: body.cardId as string }),
  };
}

/** Control Plane 이 준 마지막 선택에서 계약 칸만 옮긴다. 모양이 틀리면 던진다 */
export function safeLastChoice(value: unknown): LastChoice {
  const item = need(object(value));
  if (!CHOICE_STAGES.includes(item.stage as ChoiceStage)) throw new Error();
  if (!INTENTS.includes(item.intent as ChoiceIntent)) throw new Error();
  if (!text(item.expiresAt, 64)) throw new Error();
  const expiresAt = item.expiresAt as string;
  if (Number.isNaN(Date.parse(expiresAt))) throw new Error();
  const flags = [
    "loading",
    "canPreview",
    "canCommit",
    "canConfirmPrice",
    "canCancel",
    "canRetry",
  ] as const;
  for (const flag of flags)
    if (typeof item[flag] !== "boolean") throw new Error();
  if (!revision(item.revision) || !quantity(item.quantity)) throw new Error();
  if (!amount(item.pointsKrw)) throw new Error();
  const optionIds = list(item.optionIds, VARIANTS_MAX).map((id) =>
    need(text(id, 200) ? (id as string) : null),
  );
  const candidates = list(item.candidates, CANDIDATES_MAX).map(safeCandidate);
  const recommendation = safeRecommendation(item.recommendation, candidates);
  const comparisons = safeComparisons(item.comparisons, candidates);
  const consents = safeConsents(item.consents);
  return {
    stage: item.stage as ChoiceStage,
    revision: item.revision as number,
    expiresAt,
    intent: item.intent as ChoiceIntent,
    candidates,
    ...(recommendation ? { recommendation } : {}),
    ...(comparisons.length ? { comparisons } : {}),
    quantity: item.quantity as number,
    ...num("budgetKrw", item.budgetKrw),
    ...str("candidateId", item.candidateId, line(200)),
    optionIds,
    loading: item.loading as boolean,
    ...(item.conditions == null
      ? {}
      : { conditions: safeConditions(item.conditions) }),
    pointsKrw: item.pointsKrw as number,
    ...str("cardId", item.cardId, uuid),
    ...num("orderTotalKrw", item.orderTotalKrw),
    ...num("chargeKrw", item.chargeKrw),
    ...(item.change == null ? {} : { change: safeChange(item.change) }),
    canPreview: item.canPreview as boolean,
    canCommit: item.canCommit as boolean,
    canConfirmPrice: item.canConfirmPrice as boolean,
    canCancel: item.canCancel as boolean,
    canRetry: item.canRetry as boolean,
    ...(quantity(item.requestedQuantity)
      ? { requestedQuantity: item.requestedQuantity as number }
      : {}),
    ...(item.committed === true ? { committed: true } : {}),
    ...(consents.length ? { consents } : {}),
    ...(text(item.closedNote, 300)
      ? { closedNote: item.closedNote as string }
      : {}),
  };
}

/** 추천은 표시용이다. 이전 카드에 없거나 후보와 맞지 않으면 추천 표시만 생략한다. */
function safeRecommendation(
  value: unknown,
  candidates: ChoiceCandidate[],
): ChoiceRecommendation | null {
  const item = object(value);
  if (
    !item ||
    !text(item.reason, 200) ||
    !Array.isArray(item.optionIds) ||
    item.optionIds.length > VARIANTS_MAX ||
    new Set(item.optionIds).size !== item.optionIds.length
  )
    return null;
  const candidate = candidates.find((row) => row.id === item.candidateId);
  if (
    !candidate ||
    !item.optionIds.every((id) =>
      candidate.options.some((option) => option.id === id),
    )
  )
    return null;
  return {
    candidateId: candidate.id,
    optionIds: item.optionIds as string[],
    reason: item.reason as string,
  };
}

/** 비교 값은 표시용이다. 읽지 못했거나 형식이 틀린 칸은 비워 둔다. */
function safeComparisons(
  value: unknown,
  candidates: ChoiceCandidate[],
): ChoiceComparison[] {
  if (!Array.isArray(value) || value.length > CANDIDATES_MAX) return [];
  return value.flatMap((row) => {
    const item = object(row);
    if (!item || !text(item.title, 200)) return [];
    return [
      {
        title: item.title as string,
        ...soft("store", item.store, line(200)),
        ...soft("configuration", item.configuration, line(200)),
        ...(Number.isSafeInteger(item.unitCount) && Number(item.unitCount) > 0
          ? { unitCount: item.unitCount as number }
          : {}),
        ...soft("unitLabel", item.unitLabel, line(200)),
        ...(amount(item.expectedTotalKrw)
          ? { expectedTotalKrw: item.expectedTotalKrw as number }
          : {}),
        ...(amount(item.expectedRewardKrw)
          ? { expectedRewardKrw: item.expectedRewardKrw as number }
          : {}),
        ...(amount(item.conditionalRewardKrw)
          ? { conditionalRewardKrw: item.conditionalRewardKrw as number }
          : {}),
        ...soft("rewardConditions", item.rewardConditions, line(200)),
        ...soft("excludedReason", item.excludedReason, line(200)),
        ...softAmount("discountKrw", item.discountKrw),
        ...softAmount("consentCouponKrw", item.consentCouponKrw),
        ...comparedCandidate(item, candidates),
      },
    ];
  });
}

/** 비교가 가리키는 후보와 옵션이다. 이 카드에 없는 후보나 옵션이면 후보와 연결하지 않은 비교로 둔다. */
function comparedCandidate(
  item: Record<string, unknown>,
  candidates: ChoiceCandidate[],
): Pick<ChoiceComparison, "candidateId" | "optionIds"> {
  const candidate = candidates.find((row) => row.id === item.candidateId);
  if (!candidate) return {};
  if (item.optionIds == null) return { candidateId: candidate.id };
  const known =
    Array.isArray(item.optionIds) &&
    item.optionIds.every((id) =>
      candidate.options.some((option) => option.id === id),
    );
  return known
    ? { candidateId: candidate.id, optionIds: item.optionIds as string[] }
    : {};
}

/** 소식 받기 동의 기록이다. 형식이 틀린 줄만 버린다. */
function safeConsents(value: unknown): S["ChoiceConsentView"][] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((row) => {
    const item = object(row);
    return item &&
      uuid(item.id) &&
      text(item.store, 200) &&
      text(item.coupon, 200) &&
      CONSENT_STATES.includes(item.state as S["ChoiceConsentState"])
      ? [
          {
            id: item.id as string,
            store: item.store as string,
            coupon: item.coupon as string,
            state: item.state as S["ChoiceConsentState"],
          },
        ]
      : [];
  });
}

/** 카드와 포인트 조합마다 읽은 적립이다. 목록에 없는 카드의 줄은 어느 카드로나 받는 적립으로 바꾸지 않고 버린다. */
function safeRewards(
  value: unknown,
  cards: S["ChoiceConditions"]["cards"],
): S["ChoiceReward"][] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((row) => {
    const item = object(row);
    if (
      !item ||
      !amount(item.pointsKrw) ||
      (item.cardId != null && !cards.some((card) => card.id === item.cardId))
    )
      return [];
    return [
      {
        ...(item.cardId == null ? {} : { cardId: item.cardId as string }),
        pointsKrw: item.pointsKrw as number,
        ...softAmount("expectedRewardKrw", item.expectedRewardKrw),
        ...softAmount("conditionalRewardKrw", item.conditionalRewardKrw),
        ...soft("rewardConditions", item.rewardConditions, line(200)),
      },
    ];
  });
}

/**
 * 조합마다 읽은 합계다. 이 값으로 구매를 맡기므로 모양이 틀린 줄은 고치지 않고 버린다. 버린 조합은 합계를 읽지 않은 것이 된다. 목록에 없는
 * 카드의 줄을 카드 없는 줄로 바꾸지 않는다.
 */
function safeCombinations(
  value: unknown,
  cards: S["ChoiceConditions"]["cards"],
): ChoiceCombination[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap<ChoiceCombination>((row) => {
    const item = object(row);
    if (
      !item ||
      (item.cardId != null && !cards.some((card) => card.id === item.cardId)) ||
      (item.pointsKrw != null && !amount(item.pointsKrw))
    )
      return [];
    const key = {
      ...(item.cardId == null ? {} : { cardId: item.cardId as string }),
      ...softAmount("pointsKrw", item.pointsKrw),
    };
    const { discountKrw, orderTotalKrw, unavailableReason } = item;
    if (unavailableReason != null)
      return discountKrw == null &&
        orderTotalKrw == null &&
        text(unavailableReason, 200)
        ? [{ ...key, unavailableReason: unavailableReason as string }]
        : [];
    return amount(discountKrw) && amount(orderTotalKrw)
      ? [
          {
            ...key,
            discountKrw: discountKrw as number,
            orderTotalKrw: orderTotalKrw as number,
          },
        ]
      : [];
  });
}

function safeCandidate(value: unknown): ChoiceCandidate {
  const item = need(object(value));
  if (typeof item.available !== "boolean") throw new Error();
  return {
    id: need(text(item.id, 200) ? (item.id as string) : null),
    title: need(text(item.title, 200) ? (item.title as string) : null),
    store: need(text(item.store, 200) ? (item.store as string) : null),
    url: need(https(item.url) ? (item.url as string) : null),
    ...soft("imageUrl", item.imageUrl, https),
    ...soft("compareUrl", item.compareUrl, https),
    priceKrw: need(amount(item.priceKrw) ? (item.priceKrw as number) : null),
    ...num("shippingKrw", item.shippingKrw),
    ...(item.noShipping === true ? { noShipping: true } : {}),
    ...soft("arrival", item.arrival, line(TEXT_MAX)),
    ...num("lastPriceKrw", item.lastPriceKrw),
    ...soft("lastPaidAt", item.lastPaidAt, line(TEXT_MAX)),
    available: item.available,
    options: list(item.options, VARIANTS_MAX).map(safeVariant),
  };
}

function safeVariant(value: unknown): ChoiceVariant {
  const item = need(object(value));
  if (typeof item.soldOut !== "boolean") throw new Error();
  return {
    id: need(text(item.id, 200) ? (item.id as string) : null),
    group: need(text(item.group, 200) ? (item.group as string) : null),
    label: need(text(item.label, 200) ? (item.label as string) : null),
    ...soft("imageUrl", item.imageUrl, https),
    ...num("extraKrw", item.extraKrw, signedAmount),
    soldOut: item.soldOut,
  };
}

function safeConditions(value: unknown): S["ChoiceConditions"] {
  const item = need(object(value));
  for (const flag of ["pointsSupported", "cardsSupported", "ready"] as const)
    if (typeof item[flag] !== "boolean") throw new Error();
  if (item.ready && (!amount(item.shippingKrw) || !amount(item.discountKrw)))
    throw new Error();
  const cards = list(item.cards, CARDS_MAX).map((card) => {
    const row = need(object(card));
    return {
      id: need(uuid(row.id) ? (row.id as string) : null),
      label: need(text(row.label, 100) ? (row.label as string) : null),
    };
  });
  const rewards = safeRewards(item.rewards, cards);
  const combinations = safeCombinations(item.combinations, cards);
  return {
    ...num("shippingKrw", item.shippingKrw),
    ...num("discountKrw", item.discountKrw),
    ...soft("failureReason", item.failureReason, line(200)),
    ...soft("destination", item.destination, line(TEXT_MAX)),
    pointsSupported: item.pointsSupported as boolean,
    ...num("balanceKrw", item.balanceKrw),
    ...num("usableKrw", item.usableKrw),
    cardsSupported: item.cardsSupported as boolean,
    cards,
    ready: item.ready as boolean,
    ...(rewards.length ? { rewards } : {}),
    ...(combinations.length ? { combinations } : {}),
    ...soft("defaultReason", item.defaultReason, line(200)),
    ...(item.leaveCardEmpty === true ? { leaveCardEmpty: true } : {}),
    ...softAmount("refusedPointsKrw", item.refusedPointsKrw),
  };
}

function safeChange(value: unknown): S["ChoicePriceChange"] {
  const item = need(object(value));
  const keys = [
    "previousTotalKrw",
    "previousChargeKrw",
    "orderTotalKrw",
    "chargeKrw",
  ] as const;
  for (const key of keys) if (!amount(item[key])) throw new Error();
  return {
    previousTotalKrw: item.previousTotalKrw as number,
    previousChargeKrw: item.previousChargeKrw as number,
    orderTotalKrw: item.orderTotalKrw as number,
    chargeKrw: item.chargeKrw as number,
  };
}

/** 값이 없으면 칸을 빼고, 있으면 검사를 지난 값만 둔다. 틀리면 던진다 */
function optional<K extends string, T>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean,
): Partial<Record<K, T>> {
  if (value == null) return {};
  if (!check(value)) throw new Error();
  return { [key]: value } as Partial<Record<K, T>>;
}

const num = <K extends string>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean = amount,
) => optional<K, number>(key, value, check);
const str = <K extends string>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean,
) => optional<K, string>(key, value, check);
const line = (max: number) => (value: unknown) => text(value, max);

/** 보여 주기만 하는 칸은 모양이 틀리면 그 칸만 버리고 카드는 그린다 */
const soft = <K extends string>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean,
): Partial<Record<K, string>> =>
  value != null && check(value)
    ? ({ [key]: value } as Partial<Record<K, string>>)
    : {};

const softAmount = <K extends string>(
  key: K,
  value: unknown,
): Partial<Record<K, number>> =>
  amount(value) ? ({ [key]: value } as Partial<Record<K, number>>) : {};

function need<T>(value: T | null): T {
  if (value === null) throw new Error();
  return value;
}

function object(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function list(value: unknown, max: number): unknown[] {
  if (!Array.isArray(value) || value.length > max) throw new Error();
  return value;
}

/** 공백이 아닌 한 줄 글이다 */
function text(value: unknown, max: number): boolean {
  return (
    typeof value === "string" &&
    value.trim().length > 0 &&
    [...value].length <= max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(value)
  );
}

function amount(value: unknown): boolean {
  return (
    Number.isSafeInteger(value) &&
    (value as number) >= 0 &&
    (value as number) < AMOUNT_BOUND
  );
}

/** 옵션 추가 금액은 할인 옵션이면 음수일 수 있다 */
function signedAmount(value: unknown): boolean {
  return (
    Number.isSafeInteger(value) && Math.abs(value as number) < AMOUNT_BOUND
  );
}

function revision(value: unknown): boolean {
  return Number.isSafeInteger(value) && (value as number) >= 1;
}

function quantity(value: unknown): boolean {
  return (
    Number.isInteger(value) &&
    (value as number) >= 1 &&
    (value as number) <= QUANTITY_MAX
  );
}

function uuid(value: unknown): boolean {
  return typeof value === "string" && UUID_PATTERN.test(value);
}

/** 링크와 사진은 https 주소만 그린다 */
function https(value: unknown): boolean {
  return typeof value === "string" && /^https:\/\/\S{1,2040}$/.test(value);
}
