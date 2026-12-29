import type { ChoiceCandidate } from "./contract.ts";

/** 금액을 아직 모르는 후보다. 자리를 골라야 금액이 나오는 예매 회차이고, 고를 수만 있다(스펙 「금액을 모르는 회차」) */
export function unpriced(
  candidate: Pick<ChoiceCandidate, "priceKrw">,
): boolean {
  return candidate.priceKrw === undefined;
}

// "2 시사회"와 "14:30 : 12관"은 붙이지 않는다. 서버 ShowtimeName과 같은 규칙이다.
const clock =
  /(?<!\d)(\d{1,2})\s*(?::\s*(\d{2})|시(?:\s*(\d{1,2})\s*분)?)(?=(?:으로|로|에서|에|부터|까지|와|과|랑|하고|보다|이나|나|은|는|이|가|을|를|도|만|의|쯤|께)*(?![\p{L}\d]))/gu;
const wordPattern = new RegExp("(?:" + clock.source + "|\\S)+", "gu");
// 시각을 한 낱말로 읽되 제목에 남길 때는 원문을 쓴다.
const split = (value: string) => value.match(wordPattern) ?? [];
const bare = (word: string) =>
  word
    .replace(clock, (_, hour, colon, korean) => {
      const minute = colon ?? korean;
      return minute ? hour + ":" + minute.padStart(2, "0") : hour + "시";
    })
    .replace(/^[([,·]+|[)\],·]+$/g, "");
const bareWords = (value: string) => split(value).map(bare).filter(Boolean);
const same = (left: readonly string[], right: readonly string[]) =>
  left.length === right.length &&
  left.every((word, index) => word === right[index]);
const includes = (all: readonly string[], part: readonly string[]) =>
  all.some((_, index) => same(all.slice(index, index + part.length), part));
const edge = (words: readonly string[], size: number, atEnd: boolean) =>
  atEnd ? words.slice(words.length - size) : words.slice(0, size);

/** 시각과 상영관의 차례만 바꿨는가. 글자뿐인 상영관은 영화 이름의 낱말일 수 있어 차례대로 적었을 때만 되풀이로 본다 */
const reordered = (part: readonly string[], label: readonly string[]) =>
  part.every((word) => /\d/.test(word) && /\D/.test(word)) &&
  same(part.toSorted(), label.toSorted());

/** 극장과 날짜는 두 낱말 이상을 차례대로 모두 적었을 때만 되풀이로 본다 */
const repeatedGroup = (
  rest: readonly string[],
  group: readonly string[],
  atEnd: boolean,
) =>
  group.length > 1 && same(edge(rest, group.length, atEnd), group)
    ? group.length
    : 0;

/**
 * 되풀이한 시각과 상영관의 낱말 수다. 시각이 든 가장 긴 글을 찾는다. 이름과 맞닿은 숫자는 "영화 2" 의 2 일 수 있고, 맨 앞의 시각 하나는
 * 영화 이름일 수 있어 빼지 않는다
 */
function repeatedLabel(
  rest: readonly string[],
  label: readonly string[],
  atEnd: boolean,
): number {
  const least = atEnd ? 1 : 2;
  for (
    let size = Math.min(rest.length, label.length);
    size >= least;
    size -= 1
  ) {
    const part = edge(rest, size, atEnd);
    const beside = part[atEnd ? 0 : size - 1];
    if (
      !/^\d+$/.test(beside) &&
      part.some((word) => /\d:\d\d|\d시/.test(word)) &&
      (includes(label, part) || reordered(part, label))
    )
      return size;
  }
  return 0;
}

/**
 * 후보 이름의 끝이나 앞에 되풀이한 회차 글을 빼고 영화 이름만 남긴다. 낱말이 우연히 같은 것은 빼지 않고, 어느 쪽인지 알 수 없으면 이름을
 * 남긴다. 회차 글뿐이면 비어 있다. 서버 `ShowtimeName` 과 같은 규칙이라 함께 고치고, `test/fixtures/showtime-names.json` 으로 맞춘다
 */
function withoutShowtime(title: string, slotGroup: string, slotLabel: string) {
  const words = split(title);
  // 이름과 회차 글 사이의 가운뎃점은 견주지 않는다
  const places = [...words.keys()].filter((index) => bare(words[index]));
  const rest = places.map((index) => bare(words[index]));
  const parts = {
    label: { words: bareWords(slotLabel), find: repeatedLabel, left: true },
    group: { words: bareWords(slotGroup), find: repeatedGroup, left: true },
  };
  let from = 0;
  let to = rest.length;
  for (const atEnd of [true, false])
    // 두 글의 차례는 어느 쪽이 먼저여도 된다. 하나를 뺀 뒤에 다른 하나가 드러난다
    for (const part of [parts.label, parts.group, parts.label]) {
      const repeated = part.left
        ? part.find(rest.slice(from, to), part.words, atEnd)
        : 0;
      if (repeated === 0) continue;
      part.left = false;
      if (atEnd) to -= repeated;
      else from += repeated;
    }
  if (from >= to) return "";
  if (parts.label.left && parts.group.left) return words.join(" ");
  return words.slice(places[from], places[to - 1] + 1).join(" ");
}

/** 회차 글에 이 이름이 이미 들어 있는가. 한 낱말은 극장, 날짜, 상영관과 우연히 같을 수 있어 들어 있다고 보지 않는다 */
function within(showtime: string, name: string): boolean {
  const words = bareWords(name);
  return words.length !== 1 && includes(bareWords(showtime), words);
}

/** 단추 글에 덧붙일 영화 이름이다. 회차 글뿐이거나 회차 글에 이미 든 이름이면 비어 있다. 서버 `ShowtimeName.of` 와 같다 */
function nameBesideSlot({
  title,
  slotGroup = "",
  slotLabel = "",
}: ChoiceCandidate) {
  const name = withoutShowtime(title, slotGroup, slotLabel);
  return within(`${slotGroup} ${slotLabel}`, name) ? "" : name;
}

/** 극장, 날짜, 시각, 상영관이다. 금액이 있어도 비서가 두 값을 넣었으면 결제를 승인하기 전과 뒤에 보인다. 예매가 아니면 없다 */
export function showtimeText(row: ChoiceCandidate): string | undefined {
  return row.slotGroup && row.slotLabel
    ? `${row.slotGroup} ${row.slotLabel}`
    : undefined;
}

/** 회차 줄과 함께 보일 후보 이름이다. 회차 글뿐이면 후보 이름을 그대로 준다 */
export function nameBesideShowtime(row: ChoiceCandidate): string {
  return row.slotGroup && row.slotLabel
    ? withoutShowtime(row.title, row.slotGroup, row.slotLabel) || row.title
    : row.title;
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

/** 묶음 안에 이름이 다른 회차가 있을 때만 단추에 함께 보일 이름을 후보 번호별로 준다. 모두 같은 영화면 비어 있다. 이름이 따로 없거나 회차 글에 이미 있는 회차에는 주지 않는다 */
export function showtimeNames(
  times: readonly ChoiceCandidate[],
): ReadonlyMap<string, string> {
  const names = times.map((row) => [row.id, nameBesideSlot(row)] as const);
  return new Set(names.map(([, name]) => name)).size > 1
    ? new Map(names.filter(([, name]) => name !== ""))
    : new Map();
}
