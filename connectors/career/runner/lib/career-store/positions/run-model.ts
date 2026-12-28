/**
 * `prepare`, `commit-company-tiers`, `commit-analyses` 가 받는 실행 모델이다.
 * 값은 `--run-model` 인자의 `단계:이름` 이고, 멱등 영수증 본문에는 넣지 않는다.
 */

/** 단계를 모르면 분석에 남기는 모델 이름이다. 아직 적지 않은 빈 칸(null)과는 다르다. */
export const UNKNOWN_RUN_MODEL_LABEL = "기록 없음";

export type StoredRunModel = {
  /** 읽기 쉬운 이름. `단계:` 처럼 이름만 비면 빈 문자열이고, "기록 없음" 이 아니다. */
  model: string;
  tier: string | null;
};

/** commit-analyses 가 반영 전에 실행 줄의 모델과 견준 결과다. */
export type RunModelSync = "finished" | "same" | "recorded" | "changed";

/**
 * `--run-model` 인자만 본다.
 * 인자가 없거나 비었거나, 바꾸지 않은 `$FOS_RUN_MODEL` 이면 빈 문자열을 돌려준다.
 */
export function resolveRunModel(argument: string | undefined): string {
  if (
    argument === undefined ||
    argument === "" ||
    argument === "$FOS_RUN_MODEL" ||
    argument === '"$FOS_RUN_MODEL"'
  ) {
    return "";
  }
  return argument;
}

/**
 * `단계:이름` 을 저장 값으로 나눈다.
 * 값 전체가 비면 모델은 "기록 없음" 이고 단계는 없다.
 * 콜론이 없으면 단계가 없고 모델은 값 전체다.
 * 이름은 앞뒤 공백을 자르지 않는다. `단계:` 는 단계를 두고 이름만 빈 문자열이다.
 */
export function parseRunModel(value: string): StoredRunModel {
  if (value === "") {
    return { model: UNKNOWN_RUN_MODEL_LABEL, tier: null };
  }
  const colon = value.indexOf(":");
  if (colon < 0) return { model: value, tier: null };
  const tier = value.slice(0, colon).trim();
  return {
    model: value.slice(colon + 1),
    tier: tier === "" ? null : tier,
  };
}

export function sameStoredRunModel(
  left: StoredRunModel,
  right: StoredRunModel,
): boolean {
  return left.model === right.model && left.tier === right.tier;
}
