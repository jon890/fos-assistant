import {
  candidateTotal,
  chargeOf,
  combinationOf,
  initialPick,
  needsOptionStep,
  pointsBlocked,
  readPoints,
  selectableOption,
  usablePoints,
  variantGroups,
  won,
  type ChoiceCandidate,
  type ChoiceComparison,
  type ChoicePick,
  type LastChoice,
} from "./last-choice.ts";

/**
 * 마지막 선택 카드의 할인, 적립, 체감가다(docs/features/connectors/purchase-flow/design.md 의 「할인, 적립과 기본 결제수단」).
 * 비서가 읽은 값이 지금 수량과 구성, 카드와 포인트에 맞을 때만 쓰고 다른 조합의 값으로 짐작하지 않는다. 여기서 계산한 값은 보여 주기만 하고
 * 서버로 보내지 않는다. Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */

/** 후보에서 지금 고른 구성이다. 옵션을 아직 고르지 않았으면 `optionIds` 가 비어 있다 */
export type ChoiceConfiguration = {
  optionIds: readonly string[];
  quantity: number;
};

/** 후보 옆에 보이는 값이다 */
export type CandidateOffer = {
  /** 결제 예상액이다. 맞는 비교가 없으면 단가, 수량, 배송비로 계산한다. 금액을 모르는 회차는 없다 */
  totalKrw: number | undefined;
  /** 지금 수량과 구성에 맞는 비교다. 없으면 적립과 체감가를 확인하지 못한 것이다 */
  comparison: ChoiceComparison | null;
};

/** 값이 하나뿐인 묶음은 고를 것이 없으므로 그 옵션을 채워 비교한다. 서버도 조건을 읽을 때 같은 옵션을 채운다 */
function filledOptions(
  candidate: ChoiceCandidate,
  optionIds: readonly string[],
): Set<string> {
  const filled = new Set(optionIds);
  for (const group of variantGroups(candidate))
    if (group.values.length === 1) filled.add(group.values[0].id);
  return filled;
}

function sameOptions(left: Set<string>, right: Set<string>): boolean {
  return left.size === right.size && [...left].every((id) => right.has(id));
}

/** 비교한 때와 수량이 같은가. 예전 카드는 비교한 수량을 모른다 */
export function comparedQuantity(
  choice: Pick<LastChoice, "requestedQuantity">,
  quantity: number,
): boolean {
  return choice.requestedQuantity === quantity;
}

/**
 * 지금 구성에 맞는 비교다. 옵션을 모두 골랐으면 옵션이 같은 비교만 쓴다. 고르기 전에는 추천한 옵션의 비교를, 추천이 없는 후보는
 * 결제 예상액이 가장 낮은 비교를 쓴다(스펙 「할인, 적립과 체감가」).
 */
function comparisonOf(
  choice: LastChoice,
  candidate: ChoiceCandidate,
  { optionIds, quantity }: ChoiceConfiguration,
): ChoiceComparison | null {
  if (!comparedQuantity(choice, quantity)) return null;
  const rows = (choice.comparisons ?? []).filter(
    (row) => row.candidateId === candidate.id,
  );
  const ids = (row: ChoiceComparison) =>
    filledOptions(candidate, row.optionIds ?? []);
  const exact = (selected: Set<string>) =>
    rows.find((row) => sameOptions(ids(row), selected)) ?? null;
  const selected = filledOptions(candidate, optionIds);
  if (selected.size === variantGroups(candidate).length) return exact(selected);
  const before = representative(choice, candidate, rows, exact);
  // 옵션을 일부만 골랐으면 그 옵션이 든 구성의 값일 때만 보인다.
  return before && optionIds.every((id) => ids(before).has(id)) ? before : null;
}

function representative(
  choice: LastChoice,
  candidate: ChoiceCandidate,
  rows: ChoiceComparison[],
  exact: (selected: Set<string>) => ChoiceComparison | null,
): ChoiceComparison | null {
  if (choice.recommendation?.candidateId === candidate.id)
    return exact(filledOptions(candidate, choice.recommendation.optionIds));
  const pickable = rows.filter(
    (row) =>
      row.excludedReason === undefined &&
      candidate.options.every(
        (option) =>
          !row.optionIds?.includes(option.id) || selectableOption(option),
      ),
  );
  const cost = (row: ChoiceComparison) => row.expectedTotalKrw ?? Infinity;
  return pickable.reduce<ChoiceComparison | null>(
    (best, row) => (best === null || cost(row) < cost(best) ? row : best),
    null,
  );
}

/**
 * 후보의 결제 예상액과 맞는 비교다. 수량이나 옵션이 비교한 때와 다르면 단가로 다시 계산하고 비교를 비운다. 비교의 합계를 읽지 못했으면 화면에
 * 이름을 보이는 그 비교의 옵션으로 추가 금액을 더한다.
 */
export function candidateOffer(
  choice: LastChoice,
  candidate: ChoiceCandidate,
  configuration: ChoiceConfiguration,
  { productOnly = false }: { productOnly?: boolean } = {},
): CandidateOffer {
  const comparison = comparisonOf(choice, candidate, configuration);
  const shown = filledOptions(
    candidate,
    comparison?.optionIds ?? configuration.optionIds,
  );
  const extra = candidate.options
    .filter((option) => shown.has(option.id))
    .reduce((sum, option) => sum + (option.extraKrw ?? 0), 0);
  const unit = candidateTotal(candidate, configuration.quantity);
  return {
    totalKrw:
      unit === undefined
        ? undefined
        : ((productOnly ? undefined : comparison?.expectedTotalKrw) ??
          unit + extra * configuration.quantity),
    comparison,
  };
}

/** 후보에 보이는 합계가 예산을 넘는가. 넘는 후보는 고를 수 없다(스펙 REQ3). 금액을 모르는 회차는 금액이 적힌 카드에서 본다 */
export function overBudget(
  choice: Pick<LastChoice, "budgetKrw">,
  totalKrw: number | undefined,
): boolean {
  return (
    choice.budgetKrw !== undefined &&
    totalKrw !== undefined &&
    totalKrw > choice.budgetKrw
  );
}

/** 어느 구성의 값인지 알리는 이름이다. 구성이 하나뿐인 후보는 이름을 붙이지 않는다 */
export function comparedName(
  candidate: ChoiceCandidate,
  comparison: ChoiceComparison,
): string | null {
  if (!needsOptionStep(candidate)) return null;
  const labels = candidate.options
    .filter((option) => comparison.optionIds?.includes(option.id))
    .map((option) => option.label);
  return labels.length > 0
    ? labels.join(", ")
    : (comparison.configuration ?? null);
}

/** 확인한 결제 예상액에서 확인한 적립만 뺀 체감가다. 하나라도 읽지 못했으면 없다 */
export function effectivePrice(
  totalKrw: number | undefined,
  rewardKrw: number | undefined,
): number | undefined {
  return totalKrw === undefined || rewardKrw === undefined
    ? undefined
    : Math.max(0, totalKrw - rewardKrw);
}

/**
 * 후보와 연결하지 못한 비교만 있는 예전 카드다. 후보 옆에 보일 값이 없으므로 비교 목록을 접지 않고 전처럼 보인다. 비교에서 뺀 상품뿐이면
 * 예전 카드로 보지 않는다.
 */
export function unlinkedComparisons(choice: LastChoice): boolean {
  const rows = choice.comparisons ?? [];
  return (
    rows.some((row) => row.excludedReason === undefined) &&
    rows.every((row) => row.candidateId === undefined)
  );
}

/** 접힌 목록에 두는 비교다. 비교에서 뺀 상품과 후보에 붙이지 못한 비교만 남긴다 */
export function foldedComparisons(choice: LastChoice): ChoiceComparison[] {
  return (choice.comparisons ?? []).filter(
    (row) => row.excludedReason !== undefined || row.candidateId === undefined,
  );
}

/**
 * 고른 카드와 포인트 조합에서 읽은 적립이다. 카드의 줄은 어느 카드로나 받는 적립까지 더한 전체라 두 줄을 더하지 않는다. 포인트로 전액을 내면
 * 카드를 쓰지 않으므로 카드의 줄을 보지 않는다. 읽지 않은 조합이면 없다.
 */
export function rewardOf(choice: LastChoice, pick: ChoicePick) {
  const rows = (choice.conditions?.rewards ?? []).filter(
    (row) => row.pointsKrw === pick.pointsKrw,
  );
  const cardId = chargeOf(choice, pick) === 0 ? null : pick.cardId;
  return (
    (cardId === null ? undefined : rows.find((row) => row.cardId === cardId)) ??
    rows.find((row) => row.cardId === undefined) ??
    null
  );
}

/**
 * 사람이 직접 바꾼 결제수단이다. 조건을 다시 읽으면 카드 번호가 새로 생기므로 카드는 이름으로 기억한다. 바꾸지 않은 칸은 없다.
 */
export type ChangedPick = { pointsKrw?: number; cardLabel?: string };

/**
 * 서버의 기본값에 사람이 바꾼 값을 얹는다. 바꾼 카드가 새 목록에 없으면 다른 카드를 대신 고르지 않고 비워 둔다. 고른 카드와 함께 쓸 수 없는
 * 포인트는 0원으로 두고, 쓸 수 있는 카드로 바꾸면 정한 값으로 돌아온다.
 */
export function pickOf(choice: LastChoice, changed: ChangedPick): ChoicePick {
  const initial = initialPick(choice);
  const { cardLabel, pointsKrw } = changed;
  const cardId =
    cardLabel === undefined
      ? initial.cardId
      : (choice.conditions?.cards.find((card) => card.label === cardLabel)
          ?.id ?? null);
  return {
    pointsKrw: usablePoints(choice, pointsKrw ?? choice.pointsKrw, cardId),
    cardId,
  };
}

/** 비서가 기본값을 고른 까닭이다. 사람이 다른 값으로 바꾸거나 함께 쓸 수 없는 포인트를 비웠으면 화면의 값과 어긋나므로 보이지 않는다 */
export function defaultReason(
  choice: LastChoice,
  pick: ChoicePick,
): string | null {
  const initial = initialPick(choice);
  return pick.pointsKrw === choice.pointsKrw &&
    pick.pointsKrw === initial.pointsKrw &&
    pick.cardId === initial.cardId
    ? (choice.conditions?.defaultReason ?? null)
    : null;
}

/**
 * 고른 카드와 포인트를 함께 쓸 수 없는 까닭이다. 서버가 함께 쓸 수 없는 기본 포인트를 0원으로 비웠으면(`refusedPointsKrw`) 고른 값에는 까닭이
 * 없으므로 비운 금액과 그 까닭을 준다.
 */
export function conflictReason(
  choice: LastChoice,
  pick: ChoicePick,
): string | null {
  const reasonAt = (pointsKrw: number) =>
    combinationOf(choice, { pointsKrw, cardId: pick.cardId })
      ?.unavailableReason;
  const picked = reasonAt(pick.pointsKrw);
  if (picked !== undefined) return picked;
  const refused = choice.conditions?.refusedPointsKrw;
  if (pick.pointsKrw > 0 || refused === undefined) return null;
  const reason = reasonAt(refused);
  return reason === undefined ? null : `포인트 ${won(refused)}: ${reason}`;
}

/** 고른 카드와 포인트를 함께 쓸 수 없을 때 보일, 합계를 읽은 다른 조합이다 */
export type OtherCombination = {
  label: string;
  pointsKrw: number;
  orderTotalKrw: number;
  chargeKrw: number;
};

/**
 * 고른 카드와 포인트가 함께 되지 않으면 가능한 조합을 카드마다 하나씩 보인다. 예산 안에서 읽은 조합 가운데 포인트를 가장 많이 쓰는 것이다.
 * 지금 고른 금액이 안 되는 것이면 포인트를 쓰지 않는 조합도 넣는다. 포인트로 전액을 내는 조합은 카드를 쓰지 않으므로 카드 이름 없이 한 번만 둔다.
 */
export function otherCombinations(
  choice: LastChoice,
  pick: ChoicePick,
): OtherCombination[] {
  if (
    pointsBlocked(choice, pick.cardId) === null &&
    conflictReason(choice, pick) === null
  )
    return [];
  const rejected = combinationOf(choice, pick)?.unavailableReason !== undefined;
  const best = (cardId: string | null, label: string) => {
    for (const pointsKrw of [
      ...readPoints(choice, cardId),
      ...(rejected && cardId !== null ? [0] : []),
    ]) {
      const total = combinationOf(choice, { pointsKrw, cardId })?.orderTotalKrw;
      if (
        total !== undefined &&
        !overBudget(choice, total) &&
        (total === pointsKrw) === (cardId === null)
      )
        return [
          {
            label,
            pointsKrw,
            orderTotalKrw: total,
            chargeKrw: total - pointsKrw,
          },
        ];
    }
    return [];
  };
  return [
    ...(choice.conditions?.cards ?? []).flatMap(({ id, label }) =>
      best(id, label),
    ),
    ...best(null, "카드 없이"),
  ];
}

/** 고른 조합에서 받는 할인이다. 합계를 읽지 않은 조합이면 없다. 준비만 맡긴 일과 다 읽지 못한 카드는 조합이 없어 읽은 할인이다 */
export function discountOf(
  choice: LastChoice,
  pick: ChoicePick,
): number | undefined {
  return choice.intent === "PREPARE" || choice.conditions?.ready === false
    ? choice.conditions?.discountKrw
    : combinationOf(choice, pick)?.discountKrw;
}

export type ChoiceConsent = NonNullable<LastChoice["consents"]>[number];

/** 비서가 대신 한 소식 받기 동의 한 줄이다. 쿠폰 이름은 비서가 읽은 글이라 조사를 붙이지 않는다 */
export function consentText({ store, coupon, state }: ChoiceConsent): string {
  switch (state) {
    case "RECEIVED":
      return `${store} 소식 받기에 동의하고 쿠폰을 받았어요 (${coupon})`;
    case "NOT_RECEIVED":
      return `${store} 소식 받기에 동의했지만 쿠폰은 받지 못했어요 (${coupon})`;
    case "TRYING":
      return `${store} 소식 받기에 동의했을 수 있어요`;
  }
}

/** 이번 주문서의 할인 아래에 보일 동의다. 지금 고른 판매처에서 받은 쿠폰만 이 할인과 관련된다 */
export function discountConsents(
  choice: LastChoice,
  pick: ChoicePick,
): ChoiceConsent[] {
  const store = choice.candidates.find(
    (row) => row.id === choice.candidateId,
  )?.store;
  return choice.stage === "READY" &&
    choice.orderTotalKrw !== undefined &&
    (discountOf(choice, pick) ?? 0) > 0
    ? (choice.consents ?? []).filter(
        (row) => row.state === "RECEIVED" && row.store === store,
      )
    : [];
}
