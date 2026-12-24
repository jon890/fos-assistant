import { isObject, objectResult, type JsonObject } from "./values.ts";
import type { Tossinvest } from "./client.ts";
import { clock } from "./rate-limit.ts";
import { dividendLine, type DividendEntry } from "./briefing-dividends.ts";
import {
  BRIEFING_BUDGET,
  DAY_MS,
  LINES_MAX_CHARS,
  PAGE_LIMIT,
  kstDate,
  kstMinute,
  numberOf,
  optional,
  rows,
  timeOf,
  type Line,
} from "./briefing-common.ts";

/** 직전 24시간에 조건주문이 낸 주문을 찾아 브리핑 줄로 만든다(docs/features/connectors/tossinvest-connector/README.md 의 「브리핑 줄」). */

const UNCONFIRMED = "조건주문으로 나간 주문인지 확인하지 못함";

/** 어제와 오늘(Asia/Seoul)에 낸 주문 가운데 주문 시각이 직전 24시간 안인 것이다. */
export async function recentOrders(
  client: Tossinvest,
  now: number,
  started: number,
): Promise<JsonObject[]> {
  const range = { from: kstDate(now - DAY_MS), to: kstDate(now) };
  const open = client.request("/api/v1/orders", {
    account: true,
    query: new URLSearchParams({ status: "OPEN", ...range }),
  });
  const closed = (async () => {
    const found: JsonObject[] = [];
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
      const envelope: JsonObject | null =
        cursor === null
          ? await request
          : await optional(request, started + BRIEFING_BUDGET.optional);
      if (envelope === null) break;
      const page = objectResult(envelope);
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
  return [...rows(objectResult(openPage)?.orders), ...closedOrders].filter(
    (order) => {
      const time = timeOf(order.orderedAt);
      if (typeof order.orderId !== "string" || seen.has(order.orderId))
        return false;
      seen.add(order.orderId);
      return Number.isFinite(time) && time > now - DAY_MS && time <= now;
    },
  );
}

/**
 * 조건주문 목록을 쪽마다 읽어 주문 번호를 낸 조건주문을 찾는다. 예산이 다하거나 쪽 읽기가 실패하면 멈추고 `exhausted` 가 거짓이다.
 * 목록의 정렬 순서는 공식 문서가 정하지 않아 순서에 기대지 않는다.
 */
async function triggeredBy(
  client: Tossinvest,
  orderIds: Set<unknown>,
  started: number,
): Promise<{ matched: Set<unknown>; exhausted: boolean }> {
  const matched = new Set<unknown>();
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
      const page = objectResult(envelope);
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
const ENDED = new Set<unknown>(["CANCELED", "REJECTED", "REPLACED"]);

function fillState(order: JsonObject): string {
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

/** 조건주문으로 확인한 주문과, 끝까지 확인하지 못했을 때 남은 주문이다. 주문 시각 차례다. */
export type TriggeredOrders = { shown: JsonObject[]; matched: Set<unknown> };

export async function triggeredOrders(
  client: Tossinvest,
  orders: JsonObject[],
  started: number,
): Promise<TriggeredOrders> {
  if (orders.length === 0) return { shown: [], matched: new Set() };
  const { matched, exhausted } = await triggeredBy(
    client,
    new Set(orders.map((order) => order.orderId)),
    started,
  );
  const shown = orders
    .filter((order) => matched.has(order.orderId) || !exhausted)
    .sort((left, right) => timeOf(left.orderedAt) - timeOf(right.orderedAt));
  return { shown, matched };
}

/** 주문마다 한 줄이다. 이름은 `names`, 없으면 종목 코드다. */
export function conditionalLines(
  { shown, matched }: TriggeredOrders,
  names: Map<string, string>,
): string[] {
  return shown.map((order) => {
    const symbol = String(order.symbol);
    const name = names.get(symbol) ?? symbol;
    const side = order.side === "SELL" ? "매도" : "매수";
    const at = kstMinute(timeOf(order.orderedAt));
    return matched.has(order.orderId)
      ? `조건주문 발동: ${name} ${side} 주문(${at}), ${fillState(order)}`
      : `주문: ${name} ${side} 주문(${at}), ${fillState(order)}. ${UNCONFIRMED}`;
  });
}

/**
 * 줄 글자 수(코드 포인트)의 합이 Control Plane 의 플러그인당 상한을 넘지 않게 고른다. 넘으면 그 플러그인의 줄이 모두 버려진다.
 * 자산 줄, 배당 줄, 조건주문으로 확인한 줄, 확인하지 못한 줄 차례로 넣는다.
 * 배당 줄은 주문 생략 줄이 들어갈 자리를 남기고 줄이며, 넣지 못한 주문은 건수만 한 줄로 알린다.
 */
export function fitLines(
  asset: Line | null,
  dividends: DividendEntry[],
  orderLines: string[],
): Line[] {
  const size = (line: Line) =>
    Array.from(typeof line === "string" ? line : line.text).length;
  const confirmed = orderLines.filter((line) =>
    line.startsWith("조건주문 발동"),
  );
  const rest = orderLines.filter((line) => !line.startsWith("조건주문 발동"));
  const ordered = [...confirmed, ...rest];
  const lines: Line[] = asset ? [asset] : [];
  let used = asset ? size(asset) : 0;
  const dividend = dividendLine(
    dividends,
    LINES_MAX_CHARS -
      used -
      (ordered.length ? size(omittedLine(ordered.length)) : 0),
  );
  if (dividend !== null) {
    lines.push(dividend);
    used += size(dividend);
  }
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
