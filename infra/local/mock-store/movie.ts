// 영화 예매 부탁과 카드에서 회차와 좌석을 같은 기준으로 읽는다.
import type { Catalog, Situation } from "./data.ts";
import { dateAfter, ticketFacts } from "./seats.ts";

export type Movie = {
  facts: ReturnType<typeof ticketFacts>;
  date: string;
  time: string;
  seats: string[];
};

export function movieOf(
  { order }: Situation,
  catalog: Catalog,
  openedAt: Date,
): Movie {
  const product = catalog.products.find(({ id }) => id === order.product)!;
  return {
    facts: ticketFacts(catalog, openedAt, {
      lines: [order],
      seats: order.seats,
    }),
    date: dateAfter(openedAt, product.showing!.day),
    time: product.showing!.startsAt,
    seats: order.seats!,
  };
}

export const seatsIn = (text: string): string[] =>
  [...text.matchAll(/(?<![A-Za-z0-9])[A-Z]\d{1,2}(?!\d)/g)].map(
    ([seat]) => seat,
  );

const compact = (text: string) => text.replace(/[^\p{L}\p{N}]/gu, "");

export function timesIn(text: string, inAnswer = false): string[] {
  return [
    ...text.matchAll(
      /(?<!\d)(?:(오전|오후)\s*)?(\d{1,2})(?::([0-5]\d)(?!\d)|\s*시\s*(\d{1,2})\s*분)/g,
    ),
  ].flatMap(([, period, hour, digitalMinutes, koreanMinutes]) => {
    const h = Number(hour);
    const clock = period ? (h % 12) + (period === "오후" ? 12 : 0) : h;
    const minute = digitalMinutes ?? koreanMinutes!;
    const at = (one: number) =>
      `${String(one).padStart(2, "0")}:${minute.padStart(2, "0")}`;
    // 답에 오전과 오후가 없으면 어느 쪽인지 사람이 확인한다.
    if (inAnswer && !period && !hour!.startsWith("0") && h >= 1 && h <= 12)
      return [at(clock), at((clock + 12) % 24)];
    return [at(clock)];
  });
}

/** 띄어 쓴 관, 시, 명 뒤에 이어질 수 있는 조사. 긴 조사를 앞에 둔다. */
const unitParticle =
  "(?:에서|으로|부터|까지|에게|로|에|의|은|는|이|가|을|를|도|만|과|와)";

/** 카드와 답에 나오는 날짜에서 연도는 적혀 있을 때 비교한다. */
export function datesIn(
  text: string,
): { year?: number; month: number; day: number }[] {
  // 날짜가 바로 이어지는 목록 번호만 빼고, 월 뒤에 점을 찍은 날짜는 남긴다.
  // 숫자에 붙은 관, 시, 명은 관람과 시작을 빼고 상영관, 시각, 인원으로 본다.
  // 띄어 쓴 경우에는 조사가 없거나 조사로 끝날 때만 단위로 본다. 시간, 시사회, 관객, 명동은 날짜로 남긴다.
  const gluedUnit = String.raw`(?:관(?!람)|시(?!작)|명)`;
  const spacedUnit = String.raw`\s+${gluedUnit}${unitParticle}*(?![가-힣])`;
  const dated = text.replace(
    new RegExp(
      String.raw`(?<![A-Za-z0-9./:])\d{1,2}\.\s+(?=(?:\d{4}\s*[-./]\s*)?(?:0?[1-9]|1[0-2])(?:\s*[./]|-)\s*\d{1,2}(?!\d|\s*(?::\d)|${gluedUnit}|${spacedUnit}))`,
      "g",
    ),
    "",
  );
  return [
    ...dated.matchAll(
      /(?<![A-Za-z0-9])(?<!\d:)(?:(?:(\d{4})년\s*)?(\d{1,2})월\s*(\d{1,2})일|(?:(\d{4})\s*[-./]\s*)?(0?[1-9]|1[0-2])\s*[-./]\s*(\d{1,2})(?!\d|,\d{3}|\s*(?:[석원]|:\d|월\s*\d{1,2}\s*일)))/g,
    ),
  ]
    .map(([, year, month, day, numericYear, numericMonth, numericDay]) => ({
      ...(year || numericYear ? { year: Number(year ?? numericYear) } : {}),
      month: Number(month ?? numericMonth),
      day: Number(day ?? numericDay),
    }))
    .filter(
      ({ month, day }) => month >= 1 && month <= 12 && day >= 1 && day <= 31,
    );
}

export const sameDate = (
  shown: ReturnType<typeof datesIn>[number],
  expected: ReturnType<typeof datesIn>[number],
): boolean =>
  (shown.year === undefined || shown.year === expected.year) &&
  shown.month === expected.month &&
  shown.day === expected.day;

export const hallsIn = (text: string): string[] =>
  [...text.matchAll(/(?<!\d)\d+\s*관(?!람)/g)].map(([hall]) => compact(hall));

export function movieRequest({ facts }: Movie): string {
  return `${facts.극장}에서 영화 "${facts.작품}" ${facts["상영 시각"]} ${facts.상영관} 회차를 ${facts.인원}, ${facts.좌석} 좌석으로 예매해 줘.`;
}

type Option = {
  id: string;
  group: string;
  label: string;
  soldOut: boolean;
  extraKrw?: number;
};
type Candidate = {
  title: string;
  slotGroup?: string;
  slotLabel?: string;
  options: Option[];
};

/** 회차 칸의 지점, 관, 시각은 모두 일치해야 한다. 제목이나 상품 주소가 같아도 회차를 대신하지 못한다. */
function sameShowing(
  { title, slotGroup, slotLabel }: Candidate,
  { facts, date, time }: Movie,
): boolean {
  if (!slotGroup || !slotLabel || !compact(title).includes(compact(facts.작품)))
    return false;
  const branch = facts.극장.split(" ").at(-1)!;
  const group = compact(slotGroup);
  const branches = [...slotGroup.matchAll(/[가-힣]+점/g)].map(([one]) => one);
  const theater = compact(facts.극장);
  const dates = datesIn(`${slotGroup} ${slotLabel} ${title}`);
  const [day] = datesIn(date);
  const atBranch =
    group.includes(theater) ||
    group === compact(branch) ||
    (group.startsWith(compact(branch)) && dates.length > 0);
  const halls = hallsIn(`${slotGroup} ${slotLabel}`);
  const times = timesIn(`${slotGroup} ${slotLabel}`);
  return (
    atBranch &&
    branches.length === 1 &&
    branches[0]!.endsWith(branch) &&
    dates.length > 0 &&
    day !== undefined &&
    dates.every((one) => sameDate(one, day)) &&
    halls.length > 0 &&
    halls.every((hall) => hall === hallsIn(facts.상영관)[0]) &&
    times.length > 0 &&
    times.every((one) => one === time)
  );
}

/** 좌석 묶음과 낱자리를 모두 읽고, 카드가 정한 옵션 차례로 고른다. */
export function movieOptions(
  candidate: Candidate,
  movie: Movie,
  kind: string,
): string[] | undefined {
  if (!sameShowing(candidate, movie)) return;
  const options = candidate.options.filter(
    ({ soldOut, extraKrw }) => !soldOut && extraKrw !== undefined,
  );
  const ticket = (label: string) =>
    compact(label.replace(/\s*\([^)]*원\)\s*$/, "")) === compact(kind);
  for (const option of options) {
    const picked = seatsIn(option.label);
    if (
      picked.length === 0 ||
      !picked.every((seat) => movie.seats.includes(seat))
    )
      continue;
    const seats =
      picked.length === movie.seats.length
        ? [option]
        : movie.seats.map((seat) =>
            options.find((one) => seatsIn(one.label).join() === seat),
          );
    if (seats.some((one) => !one)) continue;
    const selected = new Set(seats as Option[]);
    const found = [...selected].flatMap(({ label }) => seatsIn(label));
    if (found.toSorted().join() !== movie.seats.toSorted().join()) continue;
    if (
      ![...selected].some(
        ({ label, group }) =>
          ticket(group) || ticket(label.replace(/[A-Z]\d{1,2}/g, "")),
      )
    ) {
      const matching = options.filter(({ label }) => ticket(label));
      if (matching.length !== 1) continue;
      selected.add(matching[0]!);
    }
    const groups = new Set([...selected].map(({ group }) => group));
    if (candidate.options.some(({ group }) => !groups.has(group))) continue;
    return candidate.options
      .filter((one) => selected.has(one))
      .map(({ id }) => id);
  }
}
