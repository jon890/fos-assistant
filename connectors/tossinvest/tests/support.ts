import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { afterEach, beforeEach, expect, spyOn } from "bun:test";
import {
  CURRENT_OPERATIONS,
  OPERATIONS,
  matchesOperation,
} from "../src/api-contract.ts";
import { clearClientState } from "../src/client.ts";
import { clock } from "../src/rate-limit.ts";
import { isObject, type JsonObject } from "../src/values.ts";

/** 모두 지어낸 값이다. 실제 계정이나 사람과 관계가 없다. */
export const credentials = {
  TOSSINVEST_CLIENT_ID: "fake-client-id-for-tests",
  TOSSINVEST_CLIENT_SECRET: "fake-client-secret-for-tests",
};
export const accountNo = "12345678901";
export const tokenPrefix = "fake-access-token-";
export const upstreamText = "upstream-error-text-for-tests";

/** 공식 필수 필드를 명시한 합성 응답이다. schema를 순회해 성공 fixture를 발명하지 않는다. */
export const emptyHoldings = {
  totalPurchaseAmount: { krw: "0", usd: null },
  marketValue: {
    amount: { krw: "0", usd: null },
    amountAfterCost: { krw: "0", usd: null },
  },
  profitLoss: {
    amount: { krw: "0", usd: null },
    amountAfterCost: { krw: "0", usd: null },
    rate: "0",
    rateAfterCost: "0",
  },
  dailyProfitLoss: { amount: { krw: "0", usd: null }, rate: "0" },
  items: [],
};
export const stockInfo = (symbol: string, name: string) => ({
  symbol,
  name,
  englishName: "Synthetic",
  isinCode: "FAKE00000000",
  market: "NASDAQ",
  securityType: "STOCK",
  isCommonShare: false,
  status: "ACTIVE",
  currency: "USD",
  sharesOutstanding: "100",
  listDate: null,
  delistDate: null,
  leverageFactor: null,
  koreanMarketDetail: null,
});
export const sampleOrder = (id = "synthetic-order") => ({
  orderId: id,
  symbol: "AAPL",
  side: "BUY",
  orderType: "LIMIT",
  timeInForce: "DAY",
  status: "PENDING",
  quantity: "0.9876543210987654321098765432",
  price: "-0.000000000000000000000000001",
  currency: "USD",
  orderedAt: "2026-01-01T00:00:00Z",
  canceledAt: null,
  execution: {
    filledQuantity: "0",
    averageFilledPrice: null,
    filledAmount: null,
    commission: null,
    tax: null,
    filledAt: null,
    settlementDate: null,
  },
});

/** 모양을 모르는 JSON 값이 객체인지 확인하고 돌려준다. 아니면 테스트를 실패시킨다. */
export function record(value: unknown): JsonObject {
  if (!isObject(value)) throw new Error("TEST_VALUE_NOT_OBJECT");
  return value;
}
/** 모양을 모르는 JSON 값이 객체 목록인지 확인하고 돌려준다. */
export function records(value: unknown): JsonObject[] {
  if (!Array.isArray(value)) throw new Error("TEST_VALUE_NOT_ARRAY");
  return value.map(record);
}
/** 도구 결과의 첫 글이다. */
export const resultText = (result: Record<string, unknown>) =>
  (result.content as Array<{ text: string }>)[0]?.text ?? "";

export type RecordedRequest = {
  method: string;
  path: string;
  query: URLSearchParams;
  headers: Headers;
  body: string;
};

export type Route =
  | Response
  | ((request: RecordedRequest) => Response | Promise<Response>);

/** 실제 토스증권 대신 도구가 만든 HTTP 요청만 받는 짧게 사는 대역이다. */
export class FakeToss {
  readonly requests: RecordedRequest[] = [];
  readonly routes = new Map<string, Route>();
  readonly server: ReturnType<typeof Bun.serve>;
  /** 발급할 때마다 번호를 올려 다시 받은 토큰을 구별한다. */
  issued = 0;
  private allowed = true;

  constructor(allowedOperations: ReadonlySet<string> = CURRENT_OPERATIONS) {
    this.server = Bun.serve({
      hostname: "127.0.0.1",
      port: 0,
      fetch: async (request) => {
        const url = new URL(request.url);
        const recorded = {
          method: request.method,
          path: url.pathname,
          query: url.searchParams,
          headers: request.headers,
          body: await request.text(),
        };
        this.requests.push(recorded);
        if (
          !OPERATIONS.some(
            (operation) =>
              allowedOperations.has(operation.id) &&
              matchesOperation(operation, recorded.method, recorded.path),
          )
        )
          this.allowed = false;
        const route = this.routes.get(`${recorded.method} ${recorded.path}`);
        if (!route)
          return json(
            {
              error: {
                requestId: "r",
                code: "not-found",
                message: upstreamText,
              },
            },
            404,
          );
        return route instanceof Response ? route.clone() : route(recorded);
      },
    });
    this.routes.set("POST /oauth2/token", () => {
      this.issued += 1;
      return json({
        access_token: `${tokenPrefix}${this.issued}`,
        token_type: "Bearer",
        expires_in: 3600,
      });
    });
  }

  get url() {
    return this.server.url.toString().replace(/\/$/, "");
  }

  on(method: string, path: string, body: unknown, status = 200) {
    this.routes.set(`${method} ${path}`, json(body, status));
  }

  /** API 오류 본문이다. `message` 는 결과 어디에도 나오면 안 되는 서비스의 글이다. */
  fail(method: string, path: string, status: number, code: string) {
    this.on(
      method,
      path,
      { error: { requestId: "req-1", code, message: upstreamText } },
      status,
    );
  }

  /** 받은 순서대로 다른 응답을 준다. 목록이 끝나면 마지막 것을 되풀이한다. */
  sequence(method: string, path: string, responses: Array<() => Response>) {
    let index = 0;
    this.routes.set(`${method} ${path}`, () => {
      const make = responses[Math.min(index, responses.length - 1)]!;
      index += 1;
      return make();
    });
  }

  seen(method?: string, path?: string) {
    return this.requests.filter(
      (request) =>
        (!method || request.method === method) &&
        (!path || request.path === path),
    );
  }

  stop() {
    this.server.stop(true);
    clearClientState(this.url);
    expect(this.allowed).toBe(true);
  }
}

export function json(body: unknown, status = 200, headers?: HeadersInit) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", ...headers },
  });
}

export const apiError = (status: number, code: string) => () =>
  json({ error: { requestId: "req-2", code, message: upstreamText } }, status);

export async function withMcp(
  server: McpServer,
  work: (client: Client) => Promise<void>,
) {
  const client = new Client({ name: "tossinvest-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  try {
    await server.connect(serverTransport);
    await client.connect(clientTransport);
    await work(client);
  } finally {
    await client.close();
    await server.close();
  }
}

/** 도구를 부르고, 결과 글에 secret, 토큰, 계좌번호 원문, 서비스의 message 가 없는지 본다. */
export async function tool(
  client: Client,
  name: string,
  arguments_: Record<string, unknown> = {},
) {
  const result = await client.callTool({ name, arguments: arguments_ });
  const text = resultText(result);
  for (const secret of Object.values(credentials)) {
    expect(text).not.toContain(secret);
  }
  expect(text).not.toContain(tokenPrefix);
  expect(text).not.toContain(accountNo);
  expect(text).not.toContain(upstreamText);
  return { result, body: JSON.parse(text) as Record<string, unknown> };
}

export async function expectFailure(
  client: Client,
  code: string,
  name: string,
  arguments_: Record<string, unknown> = {},
) {
  const { result, body } = await tool(client, name, arguments_);
  expect(result.isError).toBe(true);
  expect(body).toEqual({ error: { code } });
}

/**
 * 속도 제한 큐의 대기를 실제로 기다리지 않고 건너뛴다.
 * 건너뛴 시간만큼 `clock.now()` 를 앞당겨 deadline 과 간격 계산은 운영 코드 그대로 돈다.
 * 대기 길이는 `waits` 에 쌓이므로 「얼마나 기다리려 했는가」 는 이 배열로 확인한다.
 * 대역이 `performance.now()` 같은 실제 시계로 도착 간격을 재면 건너뛴 시간이 보이지 않으니 이 helper 를 쓰지 않는다.
 * `frozen` 을 켜면 시계가 테스트 시작 시각에 멈추고 건너뛴 시간만큼만 간다. 대기 길이를 값으로 확인하는 파일이 쓴다.
 * 끄면 요청 사이에 흐른 실제 시간만큼 대기가 짧아져, 바쁜 컴퓨터에서 대기 길이가 달라진다.
 * 파일 맨 위에서 한 번 부르면 그 파일의 모든 테스트에 beforeEach/afterEach 로 걸린다.
 */
export function useSkippedWaits({ frozen = false } = {}) {
  const state = { waits: [] as number[], skipped: 0 };
  let now: { mockRestore(): void } | undefined;
  let sleep: { mockRestore(): void } | undefined;
  beforeEach(() => {
    state.waits = [];
    state.skipped = 0;
    const realNow = clock.now.bind(clock);
    const startedAt = Math.floor(realNow());
    now = spyOn(clock, "now").mockImplementation(
      () => (frozen ? startedAt : realNow()) + state.skipped,
    );
    sleep = spyOn(clock, "sleep").mockImplementation(async (ms: number) => {
      state.waits.push(ms);
      state.skipped += ms;
      // 대기 중에 다른 작업이 진행될 틈은 남긴다.
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
  });
  afterEach(() => {
    now?.mockRestore();
    sleep?.mockRestore();
  });
  return state;
}
