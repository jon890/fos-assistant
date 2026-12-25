import type { ChoiceStage, LastChoice } from "./contract.ts";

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

export function personStage(choice: Pick<LastChoice, "stage">): boolean {
  return PERSON_STAGES.includes(choice.stage);
}

export function liveStage(choice: Pick<LastChoice, "stage">): boolean {
  return LIVE_STAGES.includes(choice.stage);
}
