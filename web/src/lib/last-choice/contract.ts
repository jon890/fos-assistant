import type { components } from "@/lib/contracts/generated/control-plane";

/** 마지막 선택 카드가 쓰는 계약 타입의 이름과, 받은 글자를 견줄 값 목록이다 */

type S = components["schemas"];
export type LastChoice = S["LastChoiceView"];
export type ChoiceCandidate = S["OfferCandidate"];
export type ChoiceVariant = S["OfferVariant"];
export type ChoiceRecommendation = S["OfferRecommendation"];
export type ChoiceComparison = S["OfferComparison"];
export type ChoiceStage = S["ChoiceStage"];
export type ChoiceIntent = S["ChoiceIntent"];
/** 카드와 포인트 조합마다 읽은 할인과 합계, 또는 함께 쓸 수 없는 까닭이다 */
export type ChoiceCombination = S["ChoiceCombination"];
export type ChoiceConditions = S["ChoiceConditions"];
export type ChoiceReward = S["ChoiceReward"];
export type ChoicePriceChange = S["ChoicePriceChange"];
export type ChoiceShowtimeChange = S["ChoiceShowtimeChange"];
export type ChoiceConsentView = S["ChoiceConsentView"];
export type ChoiceConsentState = S["ChoiceConsentState"];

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
export const INTENTS = [
  "PREPARE",
  "BUY",
] as const satisfies readonly ChoiceIntent[];

export const CONSENT_STATES = [
  "TRYING",
  "RECEIVED",
  "NOT_RECEIVED",
] as const satisfies readonly ChoiceConsentState[];
