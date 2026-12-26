import type { ChoiceCandidate } from "./contract.ts";

/** 금액을 아직 모르는 후보다. 자리를 골라야 금액이 나오는 예매 회차이고, 고를 수만 있다(스펙 「금액을 모르는 회차」) */
export function unpriced(
  candidate: Pick<ChoiceCandidate, "priceKrw">,
): boolean {
  return candidate.priceKrw === undefined;
}

/** 금액을 모르는 회차를 비서가 적은 묶음 이름별로 나눈다. 이름에서 극장이나 시각을 뽑지 않는다. 차례는 처음 나온 차례다 */
export function showtimeGroups(candidates: readonly ChoiceCandidate[]) {
  const groups = new Map<string, ChoiceCandidate[]>();
  for (const row of candidates.filter(unpriced)) {
    const name = row.slotGroup ?? row.store;
    groups.set(name, [...(groups.get(name) ?? []), row]);
  }
  return [...groups].map(([name, times]) => ({ name, times }));
}
