import {
  afterEach,
  beforeEach,
  describe,
  expect,
  setSystemTime,
  test,
} from "bun:test";
import manifest from "../assistant.json";
import {
  addDecimals,
  dividendLine,
  type DividendEntry,
} from "../src/briefing-dividends.ts";
import {
  BRIEFING_BUDGET,
  LINES_MAX_CHARS,
  fitLines,
} from "../src/briefing-tools.ts";
import { createTossinvestServer } from "../src/server.ts";
import {
  FakeToss,
  credentials,
  emptyHoldings,
  json,
  sampleOrder,
  stockInfo,
  tool,
  useSkippedWaits,
  withMcp,
} from "./support.ts";

useSkippedWaits();

/** Asia/Seoul 2026-12-02 07:00 이다. */
const NOW = Date.parse("2026-12-01T22:00:00Z");
const HOUR = 60 * 60 * 1000;
/** 결과의 숫자와 겹치지 않는 지어낸 계좌 순번이다. 줄에 나오면 안 된다. */
const ACCOUNT_SEQ = "918273645";
const kst = (time: number) =>
  new Date(time + 9 * HOUR).toISOString().slice(0, 19) + "+09:00";

beforeEach(() => setSystemTime(new Date(NOW)));
afterEach(() => setSystemTime());

/** 공식 `Transaction` 꼴의 배당 한 건이다. */
const dividend = (
  symbol: string | null,
  currency: "KRW" | "USD",
  netAmount: string,
  at: number,
  extra: Record<string, unknown> = {},
) => ({
  transactionType: "DIVIDEND",
  marketCountry: currency === "KRW" ? "KR" : "US",
  currency,
  symbol,
  assetClass: "STOCK",
  isinCode: "KR0000000000",
  quantity: null,
  filledPrice: null,
  amount: netAmount,
  commission: "0",
  tax: "0",
  netAmount,
  exchangeRate: currency === "USD" ? "1400.00" : null,
  settlementDate: kst(at).slice(0, 10),
  settled: true,
  transactionTime: kst(at),
  isCancellation: false,
  ...extra,
});

const holdingItem = (symbol: string, name: string) => ({
  symbol,
  name,
  marketCountry: "KR",
  currency: "KRW",
  quantity: "1",
  lastPrice: "1",
  averagePurchasePrice: "1",
  marketValue: { purchaseAmount: "1", amount: "1", amountAfterCost: "1" },
  profitLoss: {
    amount: "0",
    amountAfterCost: "0",
    rate: "0",
    rateAfterCost: "0",
  },
  dailyProfitLoss: { amount: "0", rate: "0" },
  cost: { commission: "0", tax: null },
});
const samsungHoldings = {
  ...emptyHoldings,
  items: [holdingItem("005930", "삼성전자")],
};

function server(fake: FakeToss) {
  return createTossinvestServer({
    apiBase: fake.url,
    env: { ...credentials, TOSSINVEST_ACCOUNT_SEQ: ACCOUNT_SEQ },
  });
}

function noOrders(fake: FakeToss) {
  fake.on("GET", "/api/v1/orders", {
    result: { orders: [], nextCursor: null, hasNext: false },
  });
}

/** 거래내역 한 쪽이다. */
const transactions = (items: unknown[], nextCursor: string | null = null) =>
  json({
    result: {
      transactions: items,
      nextCursor,
      hasNext: nextCursor !== null,
    },
  });

/** 한 시간 전 조건주문이 낸 NVDA 매수 주문 하나를 주문 목록과 조건주문 목록에 둔다. */
function triggeredNvda(fake: FakeToss) {
  const order = {
    ...sampleOrder("o-1"),
    symbol: "NVDA",
    side: "BUY",
    quantity: "1",
    price: "1",
    status: "FILLED",
    orderedAt: kst(NOW - HOUR),
    execution: {
      ...sampleOrder("o-1").execution,
      filledQuantity: "1",
      filledAt: kst(NOW - HOUR),
    },
  };
  fake.routes.set("GET /api/v1/orders", (request) =>
    json({
      result: {
        orders: request.query.get("status") === "CLOSED" ? [order] : [],
        nextCursor: null,
        hasNext: false,
      },
    }),
  );
  fake.routes.set("GET /api/v1/conditional-orders", (request) =>
    json({
      result: {
        conditionalOrders:
          request.query.get("status") === "OPEN"
            ? [
                {
                  conditionalOrderId: "c-1",
                  type: "SINGLE",
                  status: "ORDERED",
                  symbol: "NVDA",
                  market: "US",
                  quantity: "1",
                  orderType: "LIMIT",
                  first: {
                    type: "STOP",
                    status: "ORDERED",
                    orderSide: "BUY",
                    triggerPrice: "1",
                    targetProfitRate: null,
                    orderPrice: null,
                    triggeredOrderId: "o-1",
                  },
                  second: null,
                  createdAt: "2025-01-02T09:00:00+09:00",
                },
              ]
            : [],
        nextCursor: null,
        hasNext: false,
      },
    }),
  );
}

async function lines(fake: FakeToss) {
  let body: Record<string, unknown> = {};
  await withMcp(server(fake), async (client) => {
    const called = await tool(client, "get_briefing_lines");
    expect(called.result.isError).toBeFalsy();
    body = called.body;
  });
  return body.lines as Array<string | { text: string; reference: boolean }>;
}

describe("get_briefing_lines 의 배당 줄", () => {
  test("직전 24시간에 처리된 배당만 종목 이름과 그 통화의 실수령액으로 참고 줄이 아닌 한 줄에 낸다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: samsungHoldings });
      noOrders(fake);
      fake.routes.set("GET /api/v1/transactions", () =>
        transactions([
          dividend("AAPL", "USD", "10.49", NOW - 3 * HOUR),
          dividend("005930", "KRW", "3054", NOW - 20 * HOUR),
          // 어제 결제일이지만 처리 시각이 24시간 밖이다.
          dividend("MSFT", "USD", "1.00", NOW - 25 * HOUR),
        ]),
      );
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("AAPL", "애플")],
      });

      const result = await lines(fake);
      expect(result.filter((line) => typeof line === "string")).toEqual([
        "배당 입금: 애플 10.49달러, 삼성전자 3,054원",
      ]);
      const [request] = fake.seen("GET", "/api/v1/transactions");
      expect(request!.query.get("transactionTypes")).toBe("DIVIDEND");
      expect(request!.query.get("from")).toBe("2026-12-01");
      expect(request!.query.get("to")).toBe("2026-12-02");
      expect(request!.query.get("limit")).toBe("100");
      expect(request!.headers.get("x-tossinvest-account")).toBe(ACCOUNT_SEQ);
      expect(JSON.stringify(result)).not.toContain(ACCOUNT_SEQ);
      // 보유 종목에 있는 이름은 다시 읽지 않는다.
      expect(fake.seen("GET", "/api/v1/stocks")[0]!.query.get("symbols")).toBe(
        "AAPL",
      );
    } finally {
      fake.stop();
    }
  });

  test("같은 종목의 입금은 실수령액을 정확히 더하고, 이름이 없으면 기호나 ISIN 을 쓰며, 취소는 뒤에 붙인다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      noOrders(fake);
      fake.routes.set("GET /api/v1/transactions", () =>
        transactions([
          dividend("AAPL", "USD", "0.1", NOW - HOUR),
          dividend("AAPL", "USD", "0.2", NOW - 2 * HOUR),
          dividend("ZZZZ", "USD", "1234.5", NOW - 3 * HOUR),
          dividend(null, "KRW", "1000000", NOW - 4 * HOUR, {
            assetClass: "BOND",
            isinCode: "KR6000001234",
          }),
          dividend("005930", "KRW", "3054", NOW - 5 * HOUR, {
            isCancellation: true,
          }),
        ]),
      );
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("AAPL", "애플"), stockInfo("005930", "삼성전자")],
      });

      expect(await lines(fake)).toEqual([
        "배당 입금: 애플 0.3달러, ZZZZ 1,234.5달러, KR6000001234 1,000,000원. 배당 취소: 삼성전자 3,054원",
      ]);
      // 기호가 없는 채권은 종목 조회에 넣지 않는다.
      expect(fake.seen("GET", "/api/v1/stocks")[0]!.query.get("symbols")).toBe(
        "AAPL,ZZZZ,005930",
      );
    } finally {
      fake.stop();
    }
  });

  test("배당이 없으면 줄이 없다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      noOrders(fake);
      fake.routes.set("GET /api/v1/transactions", () => transactions([]));

      expect(await lines(fake)).toEqual([]);
      expect(fake.seen("GET", "/api/v1/stocks")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("거래내역 첫 쪽을 읽지 못하면 배당 줄만 빼고 다른 줄은 낸다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: samsungHoldings });
      noOrders(fake);
      fake.fail("GET", "/api/v1/transactions", 500, "internal-error");

      const result = await lines(fake);
      expect(result).toHaveLength(1);
      expect(result[0]).toMatchObject({ reference: true });
      expect(String((result[0] as { text: string }).text)).toStartWith(
        "총 평가금액",
      );
    } finally {
      fake.stop();
    }
  });

  test("다음 쪽을 읽지 못하면 이미 읽은 배당으로 줄을 내고 일부만 읽었다는 표시는 붙이지 않는다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: samsungHoldings });
      noOrders(fake);
      fake.routes.set("GET /api/v1/transactions", (request) =>
        request.query.get("cursor") === null
          ? transactions([dividend("005930", "KRW", "3054", NOW - HOUR)], "t2")
          : json({ error: { code: "internal-error" } }, 500),
      );

      const result = await lines(fake);
      expect(result.filter((line) => typeof line === "string")).toEqual([
        "배당 입금: 삼성전자 3,054원",
      ]);
      expect(
        fake
          .seen("GET", "/api/v1/transactions")
          .map((r) => r.query.get("cursor")),
      ).toEqual([null, "t2"]);
    } finally {
      fake.stop();
    }
  });

  test("다음 쪽이 끝나지 않아도 다섯 쪽까지만 읽는다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      noOrders(fake);
      // 같은 커서를 되풀이해 돌려주는 응답이다.
      fake.routes.set("GET /api/v1/transactions", () =>
        transactions([dividend("005930", "KRW", "1", NOW - HOUR)], "same"),
      );
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("005930", "삼성전자")],
      });

      expect(await lines(fake)).toEqual(["배당 입금: 삼성전자 5원"]);
      expect(fake.seen("GET", "/api/v1/transactions")).toHaveLength(5);
    } finally {
      fake.stop();
    }
  });

  test("거래내역 첫 쪽이 마감을 넘기면 배당 줄 없이 다른 줄을 낸다", async () => {
    const saved = { ...BRIEFING_BUDGET };
    BRIEFING_BUDGET.optional = 150;
    BRIEFING_BUDGET.names = 300;
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      noOrders(fake);
      fake.routes.set("GET /api/v1/transactions", async () => {
        await Bun.sleep(1_000);
        return transactions([dividend("005930", "KRW", "3054", NOW - HOUR)]);
      });

      // 마감에 끊지 않았으면 느린 첫 쪽을 기다려 배당 줄이 생긴다.
      expect(await lines(fake)).toEqual([]);
    } finally {
      Object.assign(BRIEFING_BUDGET, saved);
      fake.stop();
    }
  });

  test("거래내역 읽기가 마감까지 걸려도 자산 줄과 조건주문 맞추기는 먼저 끝낸다", async () => {
    const saved = { ...BRIEFING_BUDGET };
    BRIEFING_BUDGET.optional = 1_000;
    BRIEFING_BUDGET.names = 2_000;
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: samsungHoldings });
      fake.on("GET", "/api/v1/market-calendar/KR", {
        result: {
          today: { date: "2026-12-02", integrated: null },
          previousBusinessDay: { date: "2026-12-01", integrated: null },
          nextBusinessDay: { date: "2026-12-03", integrated: null },
        },
      });
      triggeredNvda(fake);
      fake.routes.set("GET /api/v1/transactions", async () => {
        await Bun.sleep(3_000);
        return transactions([dividend("005930", "KRW", "3054", NOW - HOUR)]);
      });
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("NVDA", "엔비디아")],
      });

      // 배당 읽기를 먼저 기다렸으면 장 일정은 모름, 주문은 확인하지 못함으로 나온다.
      const result = await lines(fake);
      expect((result[0] as { text: string }).text).toEndWith(
        "기준 거래일: 국내 2026-12-01",
      );
      expect(result.slice(1)).toEqual([
        "조건주문 발동: 엔비디아 매수 주문(2026-12-02 06:00), 체결됨",
      ]);
    } finally {
      Object.assign(BRIEFING_BUDGET, saved);
      fake.stop();
    }
  });

  test("조건주문 줄과 배당 줄의 모르는 기호를 모아 이름 조회를 한 번만 부르고 배당 줄을 먼저 둔다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      triggeredNvda(fake);
      fake.routes.set("GET /api/v1/transactions", () =>
        transactions([dividend("AAPL", "USD", "10.49", NOW - HOUR)]),
      );
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("NVDA", "엔비디아"), stockInfo("AAPL", "애플")],
      });

      expect(await lines(fake)).toEqual([
        "배당 입금: 애플 10.49달러",
        "조건주문 발동: 엔비디아 매수 주문(2026-12-02 06:00), 체결됨",
      ]);
      expect(fake.seen("GET", "/api/v1/stocks")).toHaveLength(1);
      expect(fake.seen("GET", "/api/v1/stocks")[0]!.query.get("symbols")).toBe(
        "NVDA,AAPL",
      );
    } finally {
      fake.stop();
    }
  });
});

describe("배당 줄의 길이", () => {
  const entries = (count: number): DividendEntry[] =>
    Array.from({ length: count }, (_, index) => ({
      name: `종목${String(index).padStart(3, "0")}`,
      currency: "KRW",
      amount: "1000",
      cancellation: false,
    }));
  const chars = (lines: ReturnType<typeof fitLines>) =>
    lines.reduce(
      (sum, line) =>
        sum + Array.from(typeof line === "string" ? line : line.text).length,
      0,
    );

  test("상한을 넘으면 앞 종목부터 넣고 남은 종목은 외 N종목으로 줄인다", () => {
    const line = dividendLine(entries(5), 40)!;
    expect(Array.from(line).length).toBeLessThanOrEqual(40);
    expect(line).toBe("배당 입금: 종목000 1,000원, 종목001 1,000원 외 3종목");
    expect(dividendLine(entries(2), 1)).toBeNull();
    expect(dividendLine([], 100)).toBeNull();
  });

  test("잘린 항목에 배당 취소가 있으면 그렇다고 밝힌다", () => {
    const withCancel: DividendEntry[] = [
      ...entries(2),
      { name: "삼성전자", currency: "KRW", amount: "3054", cancellation: true },
    ];
    expect(dividendLine(withCancel, 40)).toBe(
      "배당 입금: 종목000 1,000원 외 2종목(배당 취소 포함)",
    );
  });

  test("자산 줄, 배당 줄, 확인한 발동 줄, 확인하지 못한 주문 줄 차례로 넣는다", () => {
    const asset = { text: "총 평가금액 1,000,000원", reference: true as const };
    const unconfirmed =
      "주문: 삼성전자 매수 주문(2026-12-02 06:00), 체결됨. 조건주문으로 나간 주문인지 확인하지 못함";
    const confirmed =
      "조건주문 발동: SK하이닉스 매도 주문(2026-12-01 11:00), 체결됨";

    expect(fitLines(asset, entries(1), [unconfirmed, confirmed])).toEqual([
      asset,
      "배당 입금: 종목000 1,000원",
      confirmed,
      unconfirmed,
    ]);
  });

  test("배당 줄이 길어도 전체가 상한 안이고 주문 줄이나 생략 줄이 들어갈 자리가 남는다", () => {
    const asset = { text: "총 평가금액 1,000,000원", reference: true as const };
    const order =
      "조건주문 발동: SK하이닉스 매도 주문(2026-12-01 11:00), 체결됨";

    const lines = fitLines(asset, entries(300), [order]);

    expect(chars(lines)).toBeLessThanOrEqual(LINES_MAX_CHARS);
    expect(lines[0]).toEqual(asset);
    expect(String(lines[1])).toStartWith("배당 입금: 종목000 1,000원");
    expect(String(lines[1])).toMatch(/외 \d+종목$/);
    // 배당 줄은 주문 생략 줄 길이만큼 자리를 남기므로 그보다 짧은 발동 줄은 들어간다.
    expect(lines.at(-1)).toBe(order);

    const many = Array.from({ length: 40 }, () => order);
    const crowded = fitLines(asset, entries(300), many);
    expect(chars(crowded)).toBeLessThanOrEqual(LINES_MAX_CHARS);
    expect(String(crowded[1])).toStartWith("배당 입금:");
    expect(crowded.at(-1)).toBe(
      "직전 24시간 주문 40건은 줄이 길어 넣지 못함. 토스증권에서 주문 내역을 확인해야 함",
    );
  });
});

describe("addDecimals", () => {
  test("부동소수로 바꾸지 않고 decimal 글을 정확히 더한다", () => {
    expect(addDecimals(["0.1", "0.2"])).toBe("0.3");
    expect(addDecimals(["1234.5", "0.75"])).toBe("1235.25");
    expect(addDecimals(["999", "1"])).toBe("1000");
    expect(addDecimals(["0.05"])).toBe("0.05");
    expect(addDecimals(["12345678901234567890.01", "0.99"])).toBe(
      "12345678901234567891.00",
    );
    expect(addDecimals(["1", "-1"])).toBeNull();
    expect(addDecimals([])).toBeNull();
  });
});

describe("브리핑 선언의 배당 줄", () => {
  test("줄 도구의 요약과 설명이 배당 입금 줄을 말한다", () => {
    const policy = (
      manifest.tools as unknown as Record<string, Record<string, string>>
    ).get_briefing_lines!;
    expect(policy.summary).toContain("배당");
    expect(policy.description).toContain("배당");
  });
});
