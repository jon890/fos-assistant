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

const words = (value: string) => value.split(/\s+/).filter(Boolean);
/** 낱말의 앞뒤에 붙은 괄호와 쉼표를 뺀다 */
const bare = (word: string) => word.replace(/^[([,·]+|[)\],·]+$/g, "");

/** 낱말을 뺀 자리에 남은 구분 기호와 빈 괄호를 정리한다 */
const tidy = (value: string) =>
  value
    .replace(/\([\s,·]*\)|\[[\s,·]*\]/g, "")
    .replace(/([(\[])[\s,·]+/g, "$1")
    .replace(/[\s,·]+([)\]])/g, "$1")
    .replace(/([,·])(?:\s*[,·])+/g, "$1")
    .replace(/^[\s,·)\]]+|[\s,·(\[]+$/g, "")
    .replace(/\s+/g, " ");

/** 겹치는 낱말을 뺀다. 그 낱말에 붙은 괄호는 남겨 짝을 지키고, 뺀 낱말이 없으면 기호를 건드리지 않는다. 서버 `LastChoice` 와 같은 규칙이다 */
function without(value: string, drop: string): string {
  const dropped = new Set(words(drop).map(bare).filter(Boolean));
  const all = words(value);
  if (!all.some((word) => dropped.has(bare(word)))) return all.join(" ");
  return tidy(
    all
      .map((word) =>
        dropped.has(bare(word)) ? word.replace(/[^()[\]]/g, "") : word,
      )
      .join(" "),
  );
}

/** 후보 이름에서 단추에 이미 쓰는 `slotLabel` 의 낱말을 뺀다. 비서가 이름에 시각까지 적으면 같은 영화도 회차마다 이름이 달라진다 */
const nameBesideSlot = (row: ChoiceCandidate) =>
  without(row.title, row.slotLabel ?? "");

/** 극장, 날짜, 시각, 상영관이다. 금액이 있어도 비서가 두 값을 넣었으면 결제를 승인하기 전과 뒤에 보인다. 예매가 아니면 없다 */
export function showtimeText(row: ChoiceCandidate): string | undefined {
  return row.slotGroup && row.slotLabel
    ? `${row.slotGroup} ${row.slotLabel}`
    : undefined;
}

/**
 * 회차 줄과 함께 보일 후보 이름이다. 회차 줄에 있는 시각과 상영관을 빼고, 극장과 날짜는 이름에 모두 있을 때만 뺀다. 일부만 같으면
 * 영화 이름의 낱말일 수 있어 그대로 둔다. 남는 이름이 없으면 후보 이름을 그대로 준다. 서버가 넘기기 카드의 회차에 붙이는 이름과 같은 규칙이다
 */
export function nameBesideShowtime(row: ChoiceCandidate): string {
  if (!showtimeText(row)) return row.title;
  const name = nameBesideSlot(row);
  const inName = new Set(words(name).map(bare));
  const repeated = words(row.slotGroup ?? "").every((word) =>
    inName.has(bare(word)),
  );
  return (repeated ? without(name, row.slotGroup ?? "") : name) || row.title;
}

/**
 * 금액을 모르는 회차가 있거나 서로 다른 회차가 여럿인 카드에서 고르기 전에 보일 제목이다. 이미 고른 것처럼 읽히지 않게 모든 후보에 공통인
 * 이름이나 물음을 준다. 상품 카드와, 금액을 읽은 회차 하나만 있는 카드에서는 비어 있다
 */
export function showtimeTitle(
  candidates: readonly ChoiceCandidate[],
): string | undefined {
  const times = new Set(candidates.flatMap((row) => showtimeText(row) ?? []));
  if (!candidates.some(unpriced) && times.size < 2) return undefined;
  const [first, ...rest] = new Set(candidates.map(nameBesideShowtime));
  return rest.length === 0 && first ? first : "어느 회차로 볼까요?";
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
