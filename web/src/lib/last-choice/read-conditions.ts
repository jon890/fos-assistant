import type {
  ChoiceCombination,
  ChoiceConditions,
  ChoiceReward,
} from "./contract.ts";
import {
  amount,
  line,
  list,
  need,
  num,
  object,
  soft,
  softAmount,
  text,
  uuid,
} from "./fields.ts";
import { CARDS_MAX, TEXT_MAX } from "./limits.ts";

export function safeConditions(value: unknown): ChoiceConditions {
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

/** 카드와 포인트 조합마다 읽은 적립이다. 목록에 없는 카드의 줄은 어느 카드로나 받는 적립으로 바꾸지 않고 버린다. */
function safeRewards(
  value: unknown,
  cards: ChoiceConditions["cards"],
): ChoiceReward[] {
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
  cards: ChoiceConditions["cards"],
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
