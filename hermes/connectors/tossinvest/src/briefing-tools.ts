import { NAME_MAX_CHARS } from "./constants.ts";
import type { Tossinvest } from "./client.ts";
import { clock, withDeadline } from "./rate-limit.ts";
import type { RegisterTool } from "./tool-registration.ts";
import { truncateCodePoints } from "./values.ts";

/**
 * 아침 브리핑 줄 도구다(docs/features/proactive/briefing-lines/design.md 의 「토스증권의 줄 도구와 안내(PR2)」).
 * 자산 변동은 참고 줄 하나, 직전 24시간에 발동한 조건주문은 주문마다 참고 줄이 아닌 줄 하나다.
 * 계좌번호와 바깥 사람이 쓴 글(뉴스 등)은 넣지 않는다.
 */

const DAY_MS = 24 * 60 * 60 * 1000;
const KST_OFFSET_MS = 9 * 60 * 60 * 1000;
/**
 * 도구가 불린 뒤의 시간 예산(ms)이다. 대시보드가 도구 하나를 10초 기다리고, 넘기면 이 플러그인의 줄을 모두 버린다.
 * `optional` 은 장 일정, 환율, 조건주문 쪽 읽기의 마감이다. 진행 중인 요청도 이 시각에 끊고 대신 쓸 값으로 넘어간다.
 * `names` 는 종목 이름 조회의 마감이다. 넘기면 종목 코드를 쓴다. 테스트가 짧게 바꾼다.
 */
export const BRIEFING_BUDGET = { optional: 7_000, names: 8_000 };
const PAGE_LIMIT = "100";
/** Control Plane 이 플러그인 하나의 줄에 두는 글자 수 상한이다(hermes/connectors/README.md 의 「브리핑 선언」). */
export const LINES_MAX_CHARS = 2_000;
const MOVERS_MAX = 3;
const UNCONFIRMED = "조건주문으로 나간 주문인지 확인하지 못함";

type Line = string | { text: string; reference: true };
type Row = Record<string, any>;

const isObject = (value: unknown): value is Row =>
  Boolean(value) && typeof value === "object" && !Array.isArray(value);
const rows = (value: unknown): Row[] =>
  Array.isArray(value) ? value.filter(isObject) : [];
const numberOf = (raw: unknown): number | null => {
  const parsed = typeof raw === "string" ? Number(raw) : raw;
  return typeof parsed === "number" && Number.isFinite(parsed) ? parsed : null;
};

/** 서비스가 준 종목 이름을 한 줄 글로 다듬는다. */
const label = (raw: unknown, fallback: string) =>
  typeof raw === "string" && raw.trim() !== ""
    ? truncateCodePoints(raw.replace(/\s+/g, " ").trim(), NAME_MAX_CHARS)
    : fallback;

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

/** epoch ms 의 Asia/Seoul 날짜(YYYY-MM-DD)다. */
export const kstDate = (time: number) =>
  new Date(time + KST_OFFSET_MS).toISOString().slice(0, 10);
/** epoch ms 의 미국 동부 현지 날짜(YYYY-MM-DD)다. 미국 장 일정의 `date` 인자가 이 날짜다. */
export const usDate = (time: number) =>
  new Intl.DateTimeFormat("en-CA", {
    timeZone: "America/New_York",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date(time));
const kstMinute = (time: number) =>
  new Date(time + KST_OFFSET_MS).toISOString().slice(0, 16).replace("T", " ");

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

/** 실패하거나 마감을 넘기면 null 이다. 마감은 도구가 불린 시각(`clock`)부터 잰다. */
async function optional<T>(
  work: Promise<T>,
  deadline: number,
): Promise<T | null> {
  try {
    return await withDeadline(work, deadline);
  } catch {
    return null;
  }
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

/** 어제와 오늘(Asia/Seoul)에 낸 주문 가운데 주문 시각이 직전 24시간 안인 것이다. */
async function recentOrders(
  client: Tossinvest,
  now: number,
  started: number,
): Promise<Row[]> {
  const range = { from: kstDate(now - DAY_MS), to: kstDate(now) };
  const open = client.request("/api/v1/orders", {
    account: true,
    query: new URLSearchParams({ status: "OPEN", ...range }),
  });
  const closed = (async () => {
    const found: Row[] = [];
    let cursor: string | null = null;
    do {
      const query = new URLSearchParams({
        status: "CLOSED",
        ...range,
        limit: PAGE_LIMIT,
      });
      if (cursor !== null) query.set("cursor", cursor);
      const request = client.request("/api/v1/orders", {
        account: true,
        query,
      });
      // 첫 쪽은 실패하면 도구가 실패한다. 다음 쪽은 예산 마감에 끊고 이미 모은 주문으로 넘어간다.
      const envelope: any =
        cursor === null
          ? await request
          : await optional(request, started + BRIEFING_BUDGET.optional);
      if (envelope === null) break;
      const page: any = envelope.result;
      found.push(...rows(page?.orders));
      cursor =
        page?.hasNext === true && typeof page.nextCursor === "string"
          ? page.nextCursor
          : null;
    } while (
      cursor !== null &&
      clock.now() - started < BRIEFING_BUDGET.optional
    );
    return found;
  })();
  const [openPage, closedOrders] = await Promise.all([open, closed]);
  const seen = new Set<string>();
  return [...rows(openPage.result?.orders), ...closedOrders].filter((order) => {
    const time = Date.parse(order.orderedAt);
    if (typeof order.orderId !== "string" || seen.has(order.orderId))
      return false;
    seen.add(order.orderId);
    return Number.isFinite(time) && time > now - DAY_MS && time <= now;
  });
}

/**
 * 조건주문 목록을 쪽마다 읽어 주문 번호를 낸 조건주문을 찾는다. 예산이 다하거나 쪽 읽기가 실패하면 멈추고 `exhausted` 가 거짓이다.
 * 목록의 정렬 순서는 공식 문서가 정하지 않아 순서에 기대지 않는다.
 */
async function triggeredBy(
  client: Tossinvest,
  orderIds: Set<string>,
  started: number,
): Promise<{ matched: Set<string>; exhausted: boolean }> {
  const matched = new Set<string>();
  for (const status of ["OPEN", "CLOSED"]) {
    let cursor: string | null = null;
    do {
      const query = new URLSearchParams({ status, limit: PAGE_LIMIT });
      if (cursor !== null) query.set("cursor", cursor);
      const envelope =
        clock.now() - started < BRIEFING_BUDGET.optional
          ? await optional(
              client.request("/api/v1/conditional-orders", {
                account: true,
                query,
              }),
              started + BRIEFING_BUDGET.optional,
            )
          : null;
      if (envelope === null) return { matched, exhausted: false };
      const page = envelope.result;
      for (const conditional of rows(page?.conditionalOrders))
        for (const leg of [conditional.first, conditional.second])
          if (isObject(leg) && orderIds.has(leg.triggeredOrderId))
            matched.add(leg.triggeredOrderId);
      if (matched.size === orderIds.size) return { matched, exhausted: true };
      cursor =
        page?.hasNext === true && typeof page.nextCursor === "string"
          ? page.nextCursor
          : null;
    } while (cursor !== null);
  }
  return { matched, exhausted: true };
}

/** 주문을 끝낸 상태다. 이 상태의 부분 체결은 체결 수량으로만 알 수 있다(공식 `OrderStatus` 설명). */
const ENDED = new Set(["CANCELED", "REJECTED", "REPLACED"]);

function fillState(order: Row): string {
  const execution = isObject(order.execution) ? order.execution : {};
  const filled = numberOf(execution.filledQuantity) ?? 0;
  const quantity = numberOf(order.quantity);
  const ended = ENDED.has(order.status);
  if (
    order.status === "FILLED" ||
    (quantity !== null && quantity > 0 && filled >= quantity)
  )
    return "체결됨";
  if (filled > 0 || execution.filledAt)
    return ended ? "일부 체결되고 끝남" : "일부 체결됨";
  return ended ? "체결되지 않고 끝남" : "아직 체결되지 않음";
}

async function conditionalLines(
  client: Tossinvest,
  holdings: Row,
  orders: Row[],
  started: number,
): Promise<string[]> {
  if (orders.length === 0) return [];
  const { matched, exhausted } = await triggeredBy(
    client,
    new Set(orders.map((order) => order.orderId)),
    started,
  );
  const shown = orders
    .filter((order) => matched.has(order.orderId) || !exhausted)
    .sort(
      (left, right) => Date.parse(left.orderedAt) - Date.parse(right.orderedAt),
    );
  if (shown.length === 0) return [];

  const names = new Map<string, string>();
  for (const item of rows(holdings.items))
    if (typeof item.symbol === "string")
      names.set(item.symbol, label(item.name, item.symbol));
  const unknown = [...new Set(shown.map((order) => order.symbol))].filter(
    (symbol) => typeof symbol === "string" && !names.has(symbol),
  );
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

  return shown.map((order) => {
    const name = names.get(order.symbol) ?? String(order.symbol);
    const side = order.side === "SELL" ? "매도" : "매수";
    const at = kstMinute(Date.parse(order.orderedAt));
    return matched.has(order.orderId)
      ? `조건주문 발동: ${name} ${side} 주문(${at}), ${fillState(order)}`
      : `주문: ${name} ${side} 주문(${at}), ${fillState(order)}. ${UNCONFIRMED}`;
  });
}

export function registerBriefingTools(
  register: RegisterTool,
  client: Tossinvest,
) {
  register("get_briefing_lines", {}, { readOnlyHint: true }, async () => {
    const started = clock.now();
    const now = Date.now();
    const [holdingsEnvelope, orders] = await Promise.all([
      client.request("/api/v1/holdings", { account: true }),
      recentOrders(client, now, started),
    ]);
    const holdings = isObject(holdingsEnvelope.result)
      ? holdingsEnvelope.result
      : {};
    const [asset, conditional] = await Promise.all([
      assetLine(client, holdings, now, started),
      conditionalLines(client, holdings, orders, started),
    ]);
    return { lines: fitLines(asset, conditional) };
  });
}

/**
 * 줄 글자 수(코드 포인트)의 합이 Control Plane 의 플러그인당 상한을 넘지 않게 고른다. 넘으면 그 플러그인의 줄이 모두 버려진다.
 * 자산 줄, 조건주문으로 확인한 줄, 확인하지 못한 줄 차례로 넣고, 넣지 못한 주문은 건수만 한 줄로 알린다.
 */
export function fitLines(asset: Line | null, orderLines: string[]): Line[] {
  const size = (line: Line) =>
    Array.from(typeof line === "string" ? line : line.text).length;
  const confirmed = orderLines.filter((line) =>
    line.startsWith("조건주문 발동"),
  );
  const rest = orderLines.filter((line) => !line.startsWith("조건주문 발동"));
  const ordered = [...confirmed, ...rest];
  const lines: Line[] = asset ? [asset] : [];
  let used = asset ? size(asset) : 0;
  for (const [index, line] of ordered.entries()) {
    const left = ordered.length - index - 1;
    const reserve = left > 0 ? size(omittedLine(left + 1)) : 0;
    if (used + size(line) + reserve > LINES_MAX_CHARS) {
      lines.push(omittedLine(ordered.length - index));
      return lines;
    }
    lines.push(line);
    used += size(line);
  }
  return lines;
}

const omittedLine = (count: number) =>
  `직전 24시간 주문 ${count}건은 줄이 길어 넣지 못함. 토스증권에서 주문 내역을 확인해야 함`;
