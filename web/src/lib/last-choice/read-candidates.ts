import type {
  ChoiceCandidate,
  ChoiceComparison,
  ChoiceRecommendation,
  ChoiceVariant,
} from "./contract.ts";
import {
  amount,
  https,
  line,
  list,
  need,
  num,
  object,
  signedAmount,
  soft,
  softAmount,
  text,
} from "./fields.ts";
import { CANDIDATES_MAX, TEXT_MAX, VARIANTS_MAX } from "./limits.ts";

export function safeCandidate(value: unknown): ChoiceCandidate {
  const item = need(object(value));
  if (typeof item.available !== "boolean") throw new Error();
  const options = list(item.options, VARIANTS_MAX).map(safeVariant);
  return {
    id: need(text(item.id, 200) ? (item.id as string) : null),
    title: need(text(item.title, 200) ? (item.title as string) : null),
    store: need(text(item.store, 200) ? (item.store as string) : null),
    url: need(https(item.url) ? (item.url as string) : null),
    ...soft("imageUrl", item.imageUrl, https),
    ...soft("compareUrl", item.compareUrl, https),
    ...safePrice(item, options),
    ...num("shippingKrw", item.shippingKrw),
    ...(item.noShipping === true ? { noShipping: true } : {}),
    ...soft("arrival", item.arrival, line(TEXT_MAX)),
    ...soft("difference", item.difference, line(200)),
    ...num("lastPriceKrw", item.lastPriceKrw),
    ...soft("lastPaidAt", item.lastPaidAt, line(TEXT_MAX)),
    available: item.available,
    options,
  };
}

/** 금액이다. 모르는 금액은 배송과 옵션이 없고 묶음과 단추 글이 있는 예매 회차만 받는다. 그 밖의 후보에 금액이 없으면 던진다 */
function safePrice(
  item: Record<string, unknown>,
  options: ChoiceVariant[],
): Pick<ChoiceCandidate, "priceKrw" | "slotGroup" | "slotLabel"> {
  if (item.priceKrw != null)
    return {
      priceKrw: need(amount(item.priceKrw) ? (item.priceKrw as number) : null),
      ...soft("slotGroup", item.slotGroup, line(200)),
      ...soft("slotLabel", item.slotLabel, line(200)),
    };
  if (item.noShipping !== true || options.length > 0) throw new Error();
  return {
    slotGroup: need(
      text(item.slotGroup, 200) ? (item.slotGroup as string) : null,
    ),
    slotLabel: need(
      text(item.slotLabel, 200) ? (item.slotLabel as string) : null,
    ),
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

/** 추천은 표시용이다. 이전 카드에 없거나 후보와 맞지 않으면 추천 표시만 생략한다. */
export function safeRecommendation(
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
export function safeComparisons(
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
