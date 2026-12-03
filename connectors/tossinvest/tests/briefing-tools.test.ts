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

const waits = useSkippedWaits();

/** Asia/Seoul 2026-12-02 07:00 이다. 미국 동부는 2026-12-01 17:00 이다. */
const NOW = Date.parse("2026-12-01T22:00:00Z");
const HOUR = 60 * 60 * 1000;
/** 결과의 숫자와 겹치지 않는 지어낸 계좌 순번이다. 줄에 나오면 안 된다. */
const ACCOUNT_SEQ = "918273645";
const kst = (time: number) =>
  new Date(time + 9 * HOUR).toISOString().slice(0, 19) + "+09:00";

beforeEach(() => setSystemTime(new Date(NOW)));
afterEach(() => setSystemTime());

const item = (
  symbol: string,
  name: string,
  market: "KR" | "US",
  rate: string,
  amount: string,
) => ({
  symbol,
  name,
  marketCountry: market,
  currency: market === "KR" ? "KRW" : "USD",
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
  dailyProfitLoss: { amount, rate },
  cost: { commission: "0", tax: null },
});

const mixedHoldings = {
  ...emptyHoldings,
  marketValue: {
    amount: { krw: "10000000", usd: "5000" },
    amountAfterCost: { krw: "9990000", usd: "4990" },
  },
  dailyProfitLoss: { amount: { krw: "100000", usd: "-50" }, rate: "0.0101" },
  items: [
    item("005930", "삼성전자", "KR", "0.032", "2100"),
    item("AAPL", "Apple", "US", "-0.021", "-4.10"),
    item("000660", "SK하이닉스", "KR", "0.005", "500"),
    item("035720", "카카오", "KR", "0", "0"),
    item("MSFT", "Microsoft", "US", "0.011", "3.3"),
  ],
};

const session = (start: string, end: string) => ({
  startTime: start,
  endTime: end,
});
const krDay = (date: string, open = true) => ({
  date,
  integrated: open
    ? {
        regularMarket: session(
          `${date}T09:00:00+09:00`,
          `${date}T15:30:00+09:00`,
        ),
      }
    : null,
});
/** 미국 정규장은 현지 날짜의 다음 날 KST 새벽에 끝난다. */
const usDay = (date: string, end: string) => ({
  date,
  regularMarket: session(`${date}T23:30:00+09:00`, end),
});

const order = (
  id: string,
  symbol: string,
  side: "BUY" | "SELL",
  orderedAt: number,
  filled: boolean,
) => ({
  ...sampleOrder(id),
  symbol,
  side,
  quantity: "1",
  price: "1",
  status: filled ? "FILLED" : "PENDING",
  orderedAt: kst(orderedAt),
  execution: {
    ...sampleOrder(id).execution,
    filledQuantity: filled ? "1" : "0",
    filledAt: filled ? kst(orderedAt + 60_000) : null,
  },
});

const condition = (triggeredOrderId: string | null, side = "SELL") => ({
  type: "STOP",
  status: triggeredOrderId ? "ORDERED" : "WATCHING",
  orderSide: side,
  triggerPrice: "1",
  targetProfitRate: null,
  orderPrice: null,
  triggeredOrderId,
});
const conditional = (
  id: string,
  first: string | null,
  second?: string | null,
) => ({
  conditionalOrderId: id,
  type: second === undefined ? "SINGLE" : "OCO",
  status: "ORDERED",
  symbol: "005930",
  market: "KR",
  quantity: "1",
  orderType: "LIMIT",
  first: condition(first),
  second: second === undefined ? null : condition(second, "BUY"),
  createdAt: "2025-01-02T09:00:00+09:00",
});
const page = (conditionalOrders: unknown[], nextCursor: string | null = null) =>
  json({
    result: { conditionalOrders, nextCursor, hasNext: nextCursor !== null },
  });

function server(fake: FakeToss) {
  return createTossinvestServer({
    apiBase: fake.url,
    env: { ...credentials, TOSSINVEST_ACCOUNT_SEQ: ACCOUNT_SEQ },
  });
}

/** 주문 목록을 상태별로 준다. 끝난 주문은 한 쪽이다. */
function orders(fake: FakeToss, open: unknown[], closed: unknown[]) {
  fake.routes.set("GET /api/v1/orders", (request) =>
    json({
      result: {
        orders: request.query.get("status") === "OPEN" ? open : closed,
        nextCursor: null,
        hasNext: false,
      },
    }),
  );
}

function calendars(fake: FakeToss, kr: unknown, us: unknown) {
  fake.routes.set("GET /api/v1/market-calendar/KR", (request) => {
    expect(request.query.get("date")).toBe("2026-12-02");
    return json({ result: kr });
  });
  fake.routes.set("GET /api/v1/market-calendar/US", (request) => {
    // 미국 장 일정은 미국 현지 날짜로 부른다. 날짜 없이 부르면 today 가 어느 나라 날짜인지 정해지지 않는다.
    expect(request.query.get("date")).toBe("2026-12-01");
    return json({ result: us });
  });
}

const exchangeRate = {
  baseCurrency: "USD",
  quoteCurrency: "KRW",
  rate: "1410",
  midRate: "1400",
  basisPoint: "71",
  rateChangeType: "UP",
  validFrom: "2026-12-02T06:59:00+09:00",
  validUntil: "2026-12-02T07:00:00+09:00",
};

async function lines(fake: FakeToss) {
  let body: Record<string, unknown> = {};
  await withMcp(server(fake), async (client) => {
    const called = await tool(client, "get_briefing_lines");
    expect(called.result.isError).toBeFalsy();
    body = called.body;
  });
  return body.lines as Array<string | { text: string; reference: boolean }>;
}

describe("get_briefing_lines", () => {
  test("국내와 미국 종목의 자산 줄은 원화 합계와 종목 통화, 시장마다의 기준 거래일을 담은 참고 줄이다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: mixedHoldings });
      fake.on("GET", "/api/v1/exchange-rate", { result: exchangeRate });
      orders(fake, [], []);
      calendars(
        fake,
        {
          today: krDay("2026-12-02"),
          previousBusinessDay: krDay("2026-12-01"),
          nextBusinessDay: krDay("2026-12-03"),
        },
        {
          today: usDay("2026-12-01", "2026-12-02T06:00:00+09:00"),
          previousBusinessDay: usDay("2026-11-28", "2026-11-29T03:00:00+09:00"),
          nextBusinessDay: usDay("2026-12-02", "2026-12-03T06:00:00+09:00"),
        },
      );

      expect(await lines(fake)).toEqual([
        {
          text:
            "총 평가금액 17,000,000원, 어제 대비 +30,000원(+1.01%) (미국 종목은 참고 환율로 원화 환산). " +
            "많이 오르내린 종목: 삼성전자 +3.20%(+2,100원), Apple -2.10%(-4.10달러), Microsoft +1.10%(+3.30달러). " +
            "기준 거래일: 국내 2026-12-01, 미국 2026-12-01",
          reference: true,
        },
      ]);
      // 24시간 안 주문이 없으면 조건주문 목록을 읽지 않는다.
      expect(fake.seen("GET", "/api/v1/conditional-orders")).toHaveLength(0);
      expect(
        fake.seen("GET", "/api/v1/orders").map((r) => r.query.get("from")),
      ).toEqual(["2026-12-01", "2026-12-01"]);
    } finally {
      fake.stop();
    }
  });

  test("오늘이 휴장일이면 전 영업일을 기준 거래일로 쓰고 자산 줄을 낸다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", {
        result: {
          ...emptyHoldings,
          marketValue: {
            amount: { krw: "1000000", usd: null },
            amountAfterCost: { krw: "1000000", usd: null },
          },
          dailyProfitLoss: {
            amount: { krw: "-20000", usd: null },
            rate: "-0.0196",
          },
          items: [item("005930", "삼성전자", "KR", "-0.0196", "-20000")],
        },
      });
      orders(fake, [], []);
      calendars(
        fake,
        {
          today: krDay("2026-12-02", false),
          previousBusinessDay: krDay("2026-11-28"),
          nextBusinessDay: krDay("2026-12-03"),
        },
        null,
      );

      expect(await lines(fake)).toEqual([
        {
          text:
            "총 평가금액 1,000,000원, 어제 대비 -20,000원(-1.96%). " +
            "많이 오르내린 종목: 삼성전자 -1.96%(-20,000원). 기준 거래일: 국내 2026-11-28",
          reference: true,
        },
      ]);
      // 원화 종목만 있으면 환율을 읽지 않는다.
      expect(fake.seen("GET", "/api/v1/exchange-rate")).toHaveLength(0);
      expect(fake.seen("GET", "/api/v1/market-calendar/US")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("장 일정과 환율을 읽지 못하면 기준 거래일 모름과 통화별 금액으로 낸다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: mixedHoldings });
      fake.fail("GET", "/api/v1/exchange-rate", 500, "internal-error");
      fake.fail("GET", "/api/v1/market-calendar/KR", 500, "internal-error");
      fake.fail("GET", "/api/v1/market-calendar/US", 500, "internal-error");
      orders(fake, [], []);

      const [asset] = await lines(fake);
      expect(asset).toEqual({
        text:
          "총 평가금액 국내 종목 10,000,000원과 미국 종목 5,000.00달러, 어제 대비 국내 +100,000원, 미국 -50.00달러, 전체 +1.01%. " +
          "많이 오르내린 종목: 삼성전자 +3.20%(+2,100원), Apple -2.10%(-4.10달러), Microsoft +1.10%(+3.30달러). " +
          "기준 거래일: 국내 모름, 미국 모름",
        reference: true,
      });
    } finally {
      fake.stop();
    }
  });

  test("직전 24시간에 발동한 조건주문만 체결 여부와 함께 참고 줄이 아닌 줄로 낸다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      const filled = order("o-20h", "005930", "SELL", NOW - 20 * HOUR, true);
      // 어제 날짜라 주문 목록 범위 안이지만 24시간 밖이다.
      const old = order("o-25h", "005930", "SELL", NOW - 25 * HOUR, true);
      const canceled = {
        ...order("o-canceled", "000660", "SELL", NOW - 3 * HOUR, false),
        status: "CANCELED",
        canceledAt: kst(NOW - 2 * HOUR),
      };
      const human = order("o-human", "AAPL", "BUY", NOW - 5 * HOUR, true);
      const pending = order("o-pending", "NVDA", "BUY", NOW - 2 * HOUR, false);
      orders(fake, [pending], [filled, old, human, canceled]);
      // 오래전에 만든 조건주문이 방금 발동한 것은 OPEN 의 둘째 쪽에 있다.
      fake.routes.set("GET /api/v1/conditional-orders", (request) => {
        const status = request.query.get("status");
        expect(request.query.get("limit")).toBe("100");
        if (status === "OPEN" && request.query.get("cursor") === null)
          return page([conditional("c-watch", null)], "p2");
        if (status === "OPEN")
          return page([conditional("c-old", null, "o-pending")]);
        return page([
          conditional("c-20h", "o-20h"),
          conditional("c-25h", "o-25h"),
          conditional("c-canceled", "o-canceled"),
        ]);
      });
      fake.on("GET", "/api/v1/stocks", {
        result: [
          stockInfo("005930", "삼성전자"),
          stockInfo("000660", "SK하이닉스"),
          stockInfo("NVDA", "Fake Nvidia"),
        ],
      });

      const result = await lines(fake);
      expect(result).toEqual([
        "조건주문 발동: 삼성전자 매도 주문(2026-12-01 11:00), 체결됨",
        "조건주문 발동: SK하이닉스 매도 주문(2026-12-02 04:00), 체결되지 않고 끝남",
        "조건주문 발동: Fake Nvidia 매수 주문(2026-12-02 05:00), 아직 체결되지 않음",
      ]);
      // 계좌 헤더로 보낸 계좌 순번이 줄에 들어가지 않는다.
      expect(
        fake
          .seen("GET", "/api/v1/orders")[0]!
          .headers.get("x-tossinvest-account"),
      ).toBe(ACCOUNT_SEQ);
      expect(JSON.stringify(result)).not.toContain(ACCOUNT_SEQ);
      expect(fake.seen("GET", "/api/v1/conditional-orders")).toHaveLength(3);
      expect(fake.seen("GET", "/api/v1/stocks")[0]!.query.get("symbols")).toBe(
        "005930,000660,NVDA",
      );
    } finally {
      fake.stop();
    }
  });

  test("시간 예산 안에 조건주문을 다 찾지 못하면 남은 주문을 확인하지 못함 표시와 함께 낸다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      orders(fake, [], [order("o-late", "005930", "BUY", NOW - HOUR, true)]);
      fake.routes.set("GET /api/v1/conditional-orders", () => {
        // 첫 쪽을 읽는 동안 7초가 지난다. 종목 이름 조회의 마감(8초)은 아직 남았다.
        waits.skipped += 7_500;
        return page([conditional("c-other", null)], "next");
      });
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("005930", "삼성전자")],
      });

      expect(await lines(fake)).toEqual([
        "주문: 삼성전자 매수 주문(2026-12-02 06:00), 체결됨. 조건주문으로 나간 주문인지 확인하지 못함",
      ]);
      expect(fake.seen("GET", "/api/v1/conditional-orders")).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });

  test("예산 직전에 시작한 조건주문 쪽이 느리면 마감에 끊고 확인하지 못함으로 낸다", async () => {
    const saved = { ...BRIEFING_BUDGET };
    BRIEFING_BUDGET.optional = 150;
    BRIEFING_BUDGET.names = 300;
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      orders(fake, [], [order("o-slow", "005930", "BUY", NOW - HOUR, true)]);
      fake.routes.set("GET /api/v1/conditional-orders", async () => {
        await Bun.sleep(1_000);
        return page([conditional("c-slow", "o-slow")]);
      });
      // 종목 이름 조회도 마감을 넘기면 종목 코드를 쓴다.
      fake.routes.set("GET /api/v1/stocks", async () => {
        await Bun.sleep(1_000);
        return json({ result: [stockInfo("005930", "삼성전자")] });
      });

      // 마감에 끊지 않았으면 느린 쪽이 그 주문을 맞춰 「조건주문 발동」 줄이 된다.
      expect(await lines(fake)).toEqual([
        "주문: 005930 매수 주문(2026-12-02 06:00), 체결됨. 조건주문으로 나간 주문인지 확인하지 못함",
      ]);
    } finally {
      Object.assign(BRIEFING_BUDGET, saved);
      fake.stop();
    }
  });

  test("끝난 주문의 다음 쪽이 느리면 마감에 끊고 이미 모은 주문으로 낸다", async () => {
    const saved = { ...BRIEFING_BUDGET };
    BRIEFING_BUDGET.optional = 150;
    BRIEFING_BUDGET.names = 300;
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      // 10주 가운데 2주만 체결되고 나머지가 취소된 주문이다.
      const partial = {
        ...order("o-partial", "005930", "SELL", NOW - HOUR, true),
        quantity: "10",
        status: "CANCELED",
        canceledAt: kst(NOW - HOUR / 2),
      };
      partial.execution = { ...partial.execution, filledQuantity: "2" };
      fake.routes.set("GET /api/v1/orders", async (request) => {
        if (request.query.get("status") === "OPEN")
          return json({
            result: { orders: [], nextCursor: null, hasNext: false },
          });
        if (request.query.get("cursor") === null)
          return json({
            result: { orders: [partial], nextCursor: "c2", hasNext: true },
          });
        await Bun.sleep(1_000);
        return json({
          result: { orders: [], nextCursor: null, hasNext: false },
        });
      });
      fake.on("GET", "/api/v1/stocks", {
        result: [stockInfo("005930", "삼성전자")],
      });

      // 마감에 끊지 않았으면 느린 쪽을 1초 기다린 뒤 조건주문 목록을 읽어 다른 줄이 된다.
      expect(await lines(fake)).toEqual([
        "주문: 삼성전자 매도 주문(2026-12-02 06:00), 일부 체결되고 끝남. 조건주문으로 나간 주문인지 확인하지 못함",
      ]);
      expect(fake.seen("GET", "/api/v1/conditional-orders")).toHaveLength(0);
    } finally {
      Object.assign(BRIEFING_BUDGET, saved);
      fake.stop();
    }
  });

  test("주문 목록을 읽지 못하면 도구가 실패한다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      fake.fail("GET", "/api/v1/orders", 500, "internal-error");
      await withMcp(server(fake), async (client) => {
        const { result } = await tool(client, "get_briefing_lines");
        expect(result.isError).toBe(true);
      });
    } finally {
      fake.stop();
    }
  });

  test("보유 종목도 24시간 안 주문도 없으면 빈 목록이다", async () => {
    const fake = new FakeToss();
    try {
      fake.on("GET", "/api/v1/holdings", { result: emptyHoldings });
      orders(
        fake,
        [],
        [order("o-old", "005930", "SELL", NOW - 30 * HOUR, true)],
      );

      expect(await lines(fake)).toEqual([]);
      expect(fake.seen("GET", "/api/v1/conditional-orders")).toHaveLength(0);
      expect(fake.seen("GET", "/api/v1/market-calendar/KR")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("보유 종목을 읽지 못하면 도구가 실패한다", async () => {
    const fake = new FakeToss();
    try {
      fake.fail("GET", "/api/v1/holdings", 500, "internal-error");
      orders(fake, [], []);
      await withMcp(server(fake), async (client) => {
        const { result } = await tool(client, "get_briefing_lines");
        expect(result.isError).toBe(true);
      });
    } finally {
      fake.stop();
    }
  });
});

describe("fitLines", () => {
  const chars = (lines: ReturnType<typeof fitLines>) =>
    lines.reduce(
      (sum, line) =>
        sum + Array.from(typeof line === "string" ? line : line.text).length,
      0,
    );

  test("줄이 많으면 상한 안에서 확인한 발동 줄을 먼저 넣고 나머지는 건수로 알린다", () => {
    const asset = {
      text: "총 평가금액 1,000,000원. 기준 거래일: 국내 2026-12-01",
      reference: true as const,
    };
    const unconfirmed = Array.from(
      { length: 40 },
      (_, index) =>
        `주문: 삼성전자 매수 주문(2026-12-02 0${index % 10}:00), 체결됨. 조건주문으로 나간 주문인지 확인하지 못함`,
    );
    const confirmed =
      "조건주문 발동: SK하이닉스 매도 주문(2026-12-01 11:00), 체결됨";

    const lines = fitLines(asset, [], [...unconfirmed, confirmed]);

    expect(chars(lines)).toBeLessThanOrEqual(LINES_MAX_CHARS);
    expect(lines[0]).toEqual(asset);
    expect(lines[1]).toBe(confirmed);
    const shown = lines.length - 3;
    expect(lines.at(-1)).toBe(
      `직전 24시간 주문 ${40 - shown}건은 줄이 길어 넣지 못함. 토스증권에서 주문 내역을 확인해야 함`,
    );
  });

  test("상한 안이면 줄을 그대로 둔다", () => {
    expect(
      fitLines(
        null,
        [],
        ["조건주문 발동: 삼성전자 매도 주문(2026-12-01 11:00), 체결됨"],
      ),
    ).toEqual(["조건주문 발동: 삼성전자 매도 주문(2026-12-01 11:00), 체결됨"]);
  });
});

describe("브리핑 선언", () => {
  test("줄 도구는 승인 없는 읽기이고 인자가 없다", async () => {
    const policy = (
      manifest.tools as unknown as Record<string, Record<string, string>>
    ).get_briefing_lines!;
    expect(manifest.briefing.tool).toBe("get_briefing_lines");
    expect([policy.risk, policy.approval]).toEqual(["READ", "none"]);
    const fake = new FakeToss();
    try {
      await withMcp(server(fake), async (client) => {
        const listed = (await client.listTools()).tools.find(
          (t) => t.name === "get_briefing_lines",
        )!;
        expect(listed.annotations?.readOnlyHint).toBe(true);
        expect(Object.keys(listed.inputSchema.properties ?? {})).toEqual([]);
      });
    } finally {
      fake.stop();
    }
  });

  test("안내는 보유 종목 뉴스를 웹 검색으로 찾아 요약하라고 하고 500자 안이다", () => {
    const instruction = manifest.briefing.instruction;
    expect(instruction.trim().length).toBeLessThanOrEqual(500);
    expect(instruction).toContain("get_holdings");
    expect(instruction).toContain("web_search");
    expect(instruction).toContain("직전 24시간");
    expect(instruction).toContain("넣지 않는다");
  });
});
