import {
  CHOICE_STAGES,
  CONSENT_STATES,
  INTENTS,
  type ChoiceConsentState,
  type ChoiceConsentView,
  type ChoiceIntent,
  type ChoicePriceChange,
  type ChoiceShowtimeChange,
  type ChoiceStage,
  type LastChoice,
} from "./contract.ts";
import {
  amount,
  line,
  list,
  need,
  num,
  object,
  quantity,
  revision,
  soft,
  str,
  text,
  uuid,
} from "./fields.ts";
import { CANDIDATES_MAX, VARIANTS_MAX } from "./limits.ts";
import {
  safeCandidate,
  safeComparisons,
  safeRecommendation,
} from "./read-candidates.ts";
import { safeConditions } from "./read-conditions.ts";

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
    ...soft(
      "quantityUnit",
      item.quantityUnit,
      (value) =>
        line(10)(value) && typeof value === "string" && !/\p{N}/u.test(value),
    ),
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
    ...soft("closedNote", item.closedNote, line(300)),
    ...(item.changedShowtime == null
      ? {}
      : { changedShowtime: safeShowtimeChange(item.changedShowtime) }),
  };
}

/** 소식 받기 동의 기록이다. 형식이 틀린 줄만 버린다. */
function safeConsents(value: unknown): ChoiceConsentView[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((row) => {
    const item = object(row);
    return item &&
      uuid(item.id) &&
      text(item.store, 200) &&
      text(item.coupon, 200) &&
      CONSENT_STATES.includes(item.state as ChoiceConsentState)
      ? [
          {
            id: item.id as string,
            store: item.store as string,
            coupon: item.coupon as string,
            state: item.state as ChoiceConsentState,
          },
        ]
      : [];
  });
}

/** 승인하기 전에 꼭 보일 알림이라 모양이 틀리면 버리지 않고 던진다 */
function safeShowtimeChange(value: unknown): ChoiceShowtimeChange {
  const item = need(object(value));
  const shown = (key: string) =>
    need(text(item[key], 610) ? (item[key] as string) : null);
  return { picked: shown("picked"), current: shown("current") };
}

function safeChange(value: unknown): ChoicePriceChange {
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
    ...(item.totalUnread === true ? { totalUnread: true } : {}),
  };
}
