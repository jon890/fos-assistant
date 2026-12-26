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

/** 후보 이름에서 단추에 이미 쓰는 `slotLabel` 의 낱말을 뺀다. 비서가 이름에 시각까지 적으면 같은 영화도 회차마다 이름이 달라진다 */
function nameBesideSlot(row: ChoiceCandidate): string {
  const words = (value: string) => value.split(/\s+/).filter(Boolean);
  const bare = (word: string) => word.replace(/^[([,·]+|[)\],·]+$/g, "");
  const slot = new Set(words(row.slotLabel ?? "").map(bare));
  return words(row.title)
    .filter((word) => !slot.has(bare(word)))
    .join(" ");
}

/** 묶음 안에 이름이 다른 회차가 있을 때만 단추에 함께 보일 이름을 후보 번호별로 준다. 모두 같은 영화면 비어 있다. 단추 글에 이미 이름이 있는 회차에는 주지 않는다 */
export function showtimeNames(
  times: readonly ChoiceCandidate[],
): ReadonlyMap<string, string> {
  const names = times.map((row) => [row.id, nameBesideSlot(row)] as const);
  return new Set(names.map(([, name]) => name)).size > 1
    ? new Map(names.filter(([, name]) => name !== ""))
    : new Map();
}
