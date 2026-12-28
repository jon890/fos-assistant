/**
 * 실행 기록의 모델 단계 순서다. 원본은 `ModelTier` enum 의 선언 순서다.
 * `test/repo/model-tier-order.test.ts` 가 둘을 맞춘다.
 */
export const MODEL_TIER_ORDER = [
  "INSTANT",
  "MEDIUM",
  "HIGH",
  "EXTRA_HIGH",
  "PRO",
] as const;

export type ModelTierName = (typeof MODEL_TIER_ORDER)[number];

/** 단계를 모르면 null 이다. 옛 이름(FAST, BALANCED, DEEP)도 모른다. */
export function tierRank(tier: string | null | undefined): number | null {
  if (tier == null || tier.trim() === "") return null;
  const index = MODEL_TIER_ORDER.indexOf(tier.trim() as ModelTierName);
  return index < 0 ? null : index;
}

/**
 * 이번 단계가 분석한 단계보다 높은가.
 * 한쪽을 모르거나 같으면 높지 않다. 같은 단계에서 모델 이름만 바뀐 것은 여기 두지 않는다.
 */
export function isHigherTier(
  current: string | null | undefined,
  analyzed: string | null | undefined,
): boolean {
  const left = tierRank(current);
  const right = tierRank(analyzed);
  if (left === null || right === null) return false;
  return left > right;
}
