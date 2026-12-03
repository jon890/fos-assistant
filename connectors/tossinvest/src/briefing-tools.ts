import type { Tossinvest } from "./client.ts";
import { clock } from "./rate-limit.ts";
import type { RegisterTool } from "./tool-registration.ts";
import {
  BRIEFING_BUDGET,
  isObject,
  kstDate,
  label,
  numberOf,
  optional,
  rows,
  type Line,
  type Row,
} from "./briefing-common.ts";
import {
  dividendEntries,
  dividendSymbols,
  recentDividends,
} from "./briefing-dividends.ts";
import {
  conditionalLines,
  fitLines,
  recentOrders,
  triggeredOrders,
} from "./briefing-orders.ts";

export { BRIEFING_BUDGET, LINES_MAX_CHARS } from "./briefing-common.ts";
export { fitLines } from "./briefing-orders.ts";

/**
 * 아침 브리핑 줄 도구다(docs/features/proactive/briefing-lines/design.md 의 「토스증권의 줄 도구와 안내(PR2)」).
 * 자산 변동은 참고 줄 하나, 직전 24시간에 입금된 배당은 참고 줄이 아닌 줄 하나,
 * 직전 24시간에 발동한 조건주문은 주문마다 참고 줄이 아닌 줄 하나다.
 * 계좌번호와 바깥 사람이 쓴 글(뉴스 등)은 넣지 않는다.
 */

const MOVERS_MAX = 3;

const signed = (value: number, text: string) =>
  `${value > 0 ? "+" : value < 0 ? "-" : ""}${text}`;
const won = (value: number) =>
  `${Math.round(Math.abs(value)).toLocaleString("ko-KR")}원`;
const dollars = (value: number) =>
  `${Math.abs(value).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}달러`;
const signedWon = (value: number) => signed(value, won(value));
const percent = (rate: number) =>
  signed(rate, `${Math.abs(rate * 100).toFixed(2)}%`);
const money = (value: number, currency: unknown) =>
  signed(value, currency === "USD" ? dollars(value) : won(value));

/** epoch ms 의 미국 동부 현지 날짜(YYYY-MM-DD)다. 미국 장 일정의 `date` 인자가 이 날짜다. */
export const usDate = (time: number) =>
  new Intl.DateTimeFormat("en-CA", {
    timeZone: "America/New_York",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date(time));
/**
 * 오늘 정규장이 이미 끝났으면 오늘, 아니면(휴장이거나 아직 장 전이거나 장중이면) 전 영업일이다.
 * 일정을 읽지 못했거나 날짜가 없으면 null 이다.
 */
export function baseTradingDay(
  calendar: unknown,
  market: "KR" | "US",
  now: number,
): string | null {
  if (!isObject(calendar)) return null;
  const today = isObject(calendar.today) ? calendar.today : {};
  const sessions = market === "KR" ? today.integrated : today;
  const regular = isObject(sessions) ? sessions.regularMarket : null;
  const end = isObject(regular) ? Date.parse(regular.endTime) : NaN;
  if (Number.isFinite(end) && end <= now && typeof today.date === "string")
    return today.date;
  const previous = calendar.previousBusinessDay;
  return isObject(previous) && typeof previous.date === "string"
    ? previous.date
    : null;
}

async function assetLine(
  client: Tossinvest,
  holdings: Row,
  now: number,
  started: number,
): Promise<Line | null> {
  const deadline = started + BRIEFING_BUDGET.optional;
  const items = rows(holdings.items);
  if (items.length === 0) return null;
  const markets = (["KR", "US"] as const).filter((market) =>
    items.some((item) => item.marketCountry === market),
  );
  const marketValue = isObject(holdings.marketValue)
    ? holdings.marketValue.amount
    : null;
  const daily = isObject(holdings.dailyProfitLoss)
    ? holdings.dailyProfitLoss
    : {};
  const valueKrw =
    numberOf(isObject(marketValue) ? marketValue.krw : null) ?? 0;
  const valueUsd = numberOf(isObject(marketValue) ? marketValue.usd : null);
  const dailyKrw =
    numberOf(isObject(daily.amount) ? daily.amount.krw : null) ?? 0;
  const dailyUsd = numberOf(isObject(daily.amount) ? daily.amount.usd : null);
  const dailyRate = numberOf(daily.rate);
  const needsRate = Boolean(valueUsd) || Boolean(dailyUsd);

  // 합계의 krw 는 국내 종목만의 합이다. 미국 종목 합계(usd)는 매매기준율로 원화로 바꿔 더한다.
  const [calendars, exchange] = await Promise.all([
    Promise.all(
      markets.map((market) =>
        optional(
          client.request(`/api/v1/market-calendar/${market}`, {
            query: new URLSearchParams({
              date: market === "KR" ? kstDate(now) : usDate(now),
            }),
          }),
          deadline,
        ),
      ),
    ),
    needsRate
      ? optional(
          client.request("/api/v1/exchange-rate", {
            query: new URLSearchParams({
              baseCurrency: "USD",
              quoteCurrency: "KRW",
            }),
          }),
          deadline,
        )
      : Promise.resolve(null),
  ]);
  const usdKrw = numberOf(
    isObject(exchange?.result) ? exchange.result.midRate : null,
  );

  const rateText = dailyRate === null ? "" : `(${percent(dailyRate)})`;
  let total: string;
  if (!needsRate) {
    total = `총 평가금액 ${won(valueKrw)}, 어제 대비 ${signedWon(dailyKrw)}${rateText}`;
  } else if (usdKrw !== null) {
    total =
      `총 평가금액 ${won(valueKrw + (valueUsd ?? 0) * usdKrw)}, ` +
      `어제 대비 ${signedWon(dailyKrw + (dailyUsd ?? 0) * usdKrw)}${rateText}` +
      " (미국 종목은 참고 환율로 원화 환산)";
  } else {
    total =
      `총 평가금액 국내 종목 ${won(valueKrw)}과 미국 종목 ${dollars(valueUsd ?? 0)}, ` +
      `어제 대비 국내 ${signedWon(dailyKrw)}, 미국 ${money(dailyUsd ?? 0, "USD")}` +
      (dailyRate === null ? "" : `, 전체 ${percent(dailyRate)}`);
  }

  const movers = items
    .map((item) => {
      const change = isObject(item.dailyProfitLoss) ? item.dailyProfitLoss : {};
      return {
        name: label(item.name, String(item.symbol ?? "")),
        currency: item.currency,
        rate: numberOf(change.rate),
        amount: numberOf(change.amount),
      };
    })
    .filter((item) => item.rate !== null && item.rate !== 0)
    .sort((left, right) => Math.abs(right.rate!) - Math.abs(left.rate!))
    .slice(0, MOVERS_MAX)
    .map(
      (item) =>
        `${item.name} ${percent(item.rate!)}` +
        (item.amount === null ? "" : `(${money(item.amount, item.currency)})`),
    );

  const days = markets.map((market, index) => {
    const day = baseTradingDay(calendars[index]?.result, market, now);
    return `${market === "KR" ? "국내" : "미국"} ${day ?? "모름"}`;
  });

  const text = [
    total,
    movers.length ? `많이 오르내린 종목: ${movers.join(", ")}` : null,
    `기준 거래일: ${days.join(", ")}`,
  ]
    .filter(Boolean)
    .join(". ");
  return { text, reference: true };
}

/**
 * 줄에 쓸 종목 이름이다. 보유 종목의 이름을 먼저 쓰고, 모르는 기호만 종목 조회 한 번으로 읽는다.
 * 조회가 실패하거나 마감(`BRIEFING_BUDGET.names`)을 넘기면 그 기호는 이름 없이 둔다.
 */
async function stockNames(
  client: Tossinvest,
  holdings: Row,
  symbols: string[],
  started: number,
): Promise<Map<string, string>> {
  const names = new Map<string, string>();
  for (const item of rows(holdings.items))
    if (typeof item.symbol === "string")
      names.set(item.symbol, label(item.name, item.symbol));
  const unknown = [...new Set(symbols)].filter((symbol) => !names.has(symbol));
  if (unknown.length) {
    const stocks = await optional(
      client.request("/api/v1/stocks", {
        query: new URLSearchParams({ symbols: unknown.join(",") }),
      }),
      started + BRIEFING_BUDGET.names,
    );
    for (const stock of rows(stocks?.result))
      if (typeof stock.symbol === "string")
        names.set(stock.symbol, label(stock.name, stock.symbol));
  }
  return names;
}

export function registerBriefingTools(
  register: RegisterTool,
  client: Tossinvest,
) {
  register("get_briefing_lines", {}, { readOnlyHint: true }, async () => {
    const started = clock.now();
    const now = Date.now();
    // 거래내역은 다른 호출 한도 그룹이라 보유, 주문 읽기와 나란히 돈다. 실패해도 null 이라 도구는 실패하지 않는다.
    // 기다리는 곳은 이름 조회 앞 하나다. 배당 읽기가 마감까지 걸려도 자산 줄과 조건주문 맞추기는 먼저 돈다.
    const dividendsRead = recentDividends(client, now, started);
    const [holdingsEnvelope, orders] = await Promise.all([
      client.request("/api/v1/holdings", { account: true }),
      recentOrders(client, now, started),
    ]);
    const holdings = isObject(holdingsEnvelope.result)
      ? holdingsEnvelope.result
      : {};
    const [asset, { triggered, dividends, names }] = await Promise.all([
      assetLine(client, holdings, now, started),
      (async () => {
        const triggered = await triggeredOrders(client, orders, started);
        const dividends = (await dividendsRead) ?? [];
        // 조건주문 줄과 배당 줄의 모르는 기호를 모아 이름 조회를 한 번만 부른다.
        const names = await stockNames(
          client,
          holdings,
          [
            ...triggered.shown
              .map((order) => order.symbol)
              .filter((symbol): symbol is string => typeof symbol === "string"),
            ...dividendSymbols(dividends),
          ],
          started,
        );
        return { triggered, dividends, names };
      })(),
    ]);
    return {
      lines: fitLines(
        asset,
        dividendEntries(dividends, names),
        conditionalLines(triggered, names),
      ),
    };
  });
}
