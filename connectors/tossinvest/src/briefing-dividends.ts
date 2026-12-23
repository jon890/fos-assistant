import type { JsonObject } from "./values.ts";
import type { Tossinvest } from "./client.ts";
import { clock } from "./rate-limit.ts";
import {
  BRIEFING_BUDGET,
  DAY_MS,
  PAGE_LIMIT,
  kstDate,
  label,
  optional,
  rows,
  isObject,
  type Row,
} from "./briefing-common.ts";

/**
 * 직전 24시간에 처리된 배당을 찾아 브리핑 줄 하나로 만든다
 * (docs/features/connectors/tossinvest-connector/README.md 의 「브리핑 줄」).
 * 금액은 공식 실수령액(`netAmount`)을 그 통화 그대로 쓰고, 세전 금액과 세금, 원화 환산은 넣지 않는다.
 */

export type DividendEntry = {
  name: string;
  currency: string;
  amount: string;
  cancellation: boolean;
};

/** 배당 거래내역을 읽는 쪽 수 상한이다. 이틀 범위의 배당이 500건을 넘는 일은 드물고, 같은 커서가 되풀이돼도 호출이 늘지 않게 한다. */
const MAX_PAGES = 5;
const DECIMAL = /^(\d+)(?:\.(\d+))?$/;
/** 공식 종목 조회의 `symbols` 한 항목이 받는 글자다. */
const SYMBOL = /^[A-Za-z0-9.\-]+$/;

/**
 * 부호 없는 decimal 글을 부동소수로 바꾸지 않고 정확히 더한다.
 * 소수 자릿수는 가장 긴 값에 맞춘다. 하나라도 decimal 글이 아니면 null 이다.
 */
export function addDecimals(values: string[]): string | null {
  const parsed = values.map((value) => DECIMAL.exec(value));
  if (parsed.length === 0 || parsed.some((match) => match === null))
    return null;
  const scale = Math.max(...parsed.map((match) => match![2]?.length ?? 0));
  const sum = parsed.reduce(
    (total, match) =>
      total + BigInt(match![1]! + (match![2] ?? "").padEnd(scale, "0")),
    0n,
  );
  const digits = sum.toString().padStart(scale + 1, "0");
  const whole = digits.slice(0, digits.length - scale);
  return scale === 0 ? whole : `${whole}.${digits.slice(-scale)}`;
}

/** 정수 부분에만 자릿점을 넣고 소수 부분은 받은 자릿수 그대로 둔다. */
function amountText(amount: string, currency: string) {
  const [whole, fraction] = amount.split(".");
  const grouped =
    whole!.replace(/\B(?=(\d{3})+(?!\d))/g, ",") +
    (fraction === undefined ? "" : `.${fraction}`);
  if (currency === "KRW") return `${grouped}원`;
  if (currency === "USD") return `${grouped}달러`;
  return `${grouped} ${currency}`;
}

/**
 * 어제와 오늘(Asia/Seoul 결제일)의 배당 가운데 처리 시각이 직전 24시간 안인 것이다. 취소 내역도 든다.
 * 첫 쪽을 읽지 못하거나 예산 마감에 끊기면 null 이라 배당 줄을 내지 않는다.
 * 다음 쪽이 끊기거나 쪽 수 상한(`MAX_PAGES`)에 닿으면 이미 읽은 건만 쓴다.
 */
export async function recentDividends(
  client: Tossinvest,
  now: number,
  started: number,
): Promise<Row[] | null> {
  const deadline = started + BRIEFING_BUDGET.optional;
  const found: Row[] = [];
  let cursor: string | null = null;
  let pages = 0;
  do {
    pages += 1;
    const query = new URLSearchParams({
      transactionTypes: "DIVIDEND",
      from: kstDate(now - DAY_MS),
      to: kstDate(now),
      limit: PAGE_LIMIT,
    });
    if (cursor !== null) query.set("cursor", cursor);
    const envelope: JsonObject | null = await optional(
      client.request("/api/v1/transactions", { account: true, query }),
      deadline,
    );
    if (envelope === null) {
      if (cursor === null) return null;
      break;
    }
    const page: Row | undefined = isObject(envelope.result)
      ? envelope.result
      : undefined;
    found.push(...rows(page?.transactions));
    cursor =
      page?.hasNext === true && typeof page.nextCursor === "string"
        ? page.nextCursor
        : null;
  } while (cursor !== null && pages < MAX_PAGES && clock.now() < deadline);
  return found.filter((transaction) => {
    const time = Date.parse(transaction.transactionTime);
    return (
      transaction.transactionType === "DIVIDEND" &&
      Number.isFinite(time) &&
      time > now - DAY_MS &&
      time <= now
    );
  });
}

/**
 * 종목 기호 조회(`/api/v1/stocks`)에 넣을 주식 기호다. 옵션 기호는 다른 API 에 넣을 수 없고,
 * 꼴이 어긋난 기호가 하나라도 섞이면 조회 전체가 실패해 조건주문 줄의 이름까지 잃는다.
 */
export const dividendSymbols = (transactions: Row[]) =>
  transactions
    .filter(
      (transaction) =>
        transaction.assetClass === "STOCK" &&
        typeof transaction.symbol === "string" &&
        SYMBOL.test(transaction.symbol),
    )
    .map((transaction) => transaction.symbol as string);

/**
 * 종목과 통화, 취소 여부가 같은 배당의 실수령액을 더한다. 입금을 먼저, 취소를 뒤에 두고 처음 나온 순서를 지킨다.
 * 이름은 `names`, 없으면 종목 기호, 기호가 없으면 ISIN 이다. 실수령액이 decimal 글이 아닌 건은 뺀다.
 */
export function dividendEntries(
  transactions: Row[],
  names: Map<string, string>,
): DividendEntry[] {
  const groups = new Map<
    string,
    { name: string; currency: string; cancellation: boolean; amounts: string[] }
  >();
  for (const transaction of transactions) {
    const amount = transaction.netAmount;
    if (typeof amount !== "string" || !DECIMAL.test(amount)) continue;
    const symbol =
      typeof transaction.symbol === "string" ? transaction.symbol : null;
    const id = symbol ?? transaction.isinCode;
    const name =
      (symbol !== null ? names.get(symbol) : undefined) ??
      label(id, "종목 정보 없음");
    const currency = label(transaction.currency, "통화 모름");
    const cancellation = transaction.isCancellation === true;
    const key = JSON.stringify([cancellation, id ?? null, currency]);
    const group = groups.get(key) ?? {
      name,
      currency,
      cancellation,
      amounts: [],
    };
    group.amounts.push(amount);
    groups.set(key, group);
  }
  const entries = [...groups.values()].map((group) => ({
    name: group.name,
    currency: group.currency,
    cancellation: group.cancellation,
    amount: addDecimals(group.amounts)!,
  }));
  return [
    ...entries.filter((entry) => !entry.cancellation),
    ...entries.filter((entry) => entry.cancellation),
  ];
}

function lineOf(entries: DividendEntry[], omitted: DividendEntry[]) {
  const part = (title: string, items: DividendEntry[]) =>
    items.length
      ? `${title}: ${items.map((item) => `${item.name} ${amountText(item.amount, item.currency)}`).join(", ")}`
      : null;
  const text = [
    part(
      "배당 입금",
      entries.filter((entry) => !entry.cancellation),
    ),
    part(
      "배당 취소",
      entries.filter((entry) => entry.cancellation),
    ),
  ]
    .filter(Boolean)
    .join(". ");
  if (omitted.length === 0) return text;
  // 잘린 항목에 취소가 있으면 밝힌다. 남은 항목이 모두 입금이라고 읽히지 않게 한다.
  return omitted.some((entry) => entry.cancellation)
    ? `${text} 외 ${omitted.length}종목(배당 취소 포함)`
    : `${text} 외 ${omitted.length}종목`;
}

/**
 * 배당 줄 하나다. 글자 수(코드 포인트)가 `maxChars` 를 넘으면 앞 항목부터 넣고 남은 항목은 `외 N종목` 으로 줄인다.
 * N 은 입금과 취소 항목을 함께 센다.
 * 배당이 없거나 한 항목도 넣지 못하면 null 이다.
 */
export function dividendLine(
  entries: DividendEntry[],
  maxChars: number,
): string | null {
  for (let shown = entries.length; shown > 0; shown -= 1) {
    const text = lineOf(entries.slice(0, shown), entries.slice(shown));
    if (Array.from(text).length <= maxChars) return text;
  }
  return null;
}
