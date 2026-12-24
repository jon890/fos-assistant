import { describe, expect, test } from "bun:test";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { Tossinvest } from "../src/client.ts";
import { GROUP_LIMITS } from "../src/rate-limit.ts";
import { createToolRegistration } from "../src/tool-registration.ts";
import { registerTransactionTools } from "../src/transaction-tools.ts";
import type { PaginatedTransactionResponse } from "../src/api-contract.ts";
import { successExamples } from "./official-document.ts";
import { official } from "./official-fixture.ts";
import {
  FakeToss,
  apiError,
  credentials,
  record,
  expectFailure,
  tool,
  withMcp,
} from "./support.ts";

const accountSeq = "7";
const path = "/api/v1/transactions";
const sentinel = "synthetic-sensitive-extension";

async function run(
  work: (
    fake: FakeToss,
    client: Parameters<Parameters<typeof withMcp>[1]>[0],
  ) => Promise<void>,
) {
  const fake = new FakeToss(new Set(["issueOAuth2Token", "getTransactions"]));
  const server = new McpServer({ name: "transaction-test", version: "1.0.0" });
  registerTransactionTools(
    createToolRegistration(server),
    new Tossinvest({
      apiBase: fake.url,
      env: { ...credentials, TOSSINVEST_ACCOUNT_SEQ: accountSeq },
    }),
  );
  try {
    await withMcp(server, (client) => work(fake, client));
  } finally {
    try {
      expect(fake.seen("POST").every((r) => r.path === "/oauth2/token")).toBe(
        true,
      );
      expect(fake.seen("DELETE")).toHaveLength(0);
    } finally {
      fake.stop();
    }
  }
}

const examples = successExamples<PaginatedTransactionResponse>(official, path);

/** 공식 칸 밖의 확장키를 객체마다 넣는다. 도구 결과에 남으면 안 된다. */
function contaminated(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(contaminated);
  if (value && typeof value === "object")
    return {
      ...Object.fromEntries(
        Object.entries(value).map(([key, child]) => [key, contaminated(child)]),
      ),
      accountNo: sentinel,
    };
  return value;
}

const onlyRequest = (fake: FakeToss) => {
  const rows = fake.seen("GET", path);
  expect(rows).toHaveLength(1);
  const row = rows[0]!;
  expect(row.body).toBe("");
  expect(row.headers.get("x-tossinvest-account")).toBe(accountSeq);
  return row.query;
};

describe("list_transactions", () => {
  test("공식 1.2.32 거래내역 응답 예시를 모두 칸 그대로 돌려준다", async () => {
    expect(Object.keys(examples).length).toBeGreaterThan(0);
    for (const [name, example] of Object.entries(examples))
      await run(async (fake, client) => {
        fake.on("GET", path, contaminated(example.value));
        const { result, body } = await tool(client, "list_transactions");
        expect(result.isError, name).toBeUndefined();
        expect(result.structuredContent).toEqual(body);
        expect(body).toEqual({
          result: example.value.result,
          count: example.value.result.transactions.length,
          metadata: {},
        });
        expect(JSON.stringify(body)).not.toContain(sentinel);
        const query = onlyRequest(fake);
        expect(query.has("transactionTypes")).toBe(false);
        expect(query.get("limit")).toBe("50");
      });
  });

  test("유형은 겹침 없이 쉼표 하나로 가고 기간, 커서, 쪽 크기를 그대로 보낸다", async () =>
    run(async (fake, client) => {
      fake.on("GET", path, {
        result: { transactions: [], nextCursor: "next-2", hasNext: true },
      });
      const { result, body } = await tool(client, "list_transactions", {
        transactionTypes: ["DIVIDEND", "INTEREST", "DIVIDEND"],
        from: "2026-09-01",
        to: "2026-09-30",
        cursor: "opaque/cursor+1",
        limit: 100,
      });
      expect(result.isError).toBeUndefined();
      // 다음 쪽 여부와 커서는 받은 그대로이고 전체 건수는 없다.
      expect(body).toEqual({
        result: { transactions: [], nextCursor: "next-2", hasNext: true },
        count: 0,
        metadata: {},
      });
      const query = onlyRequest(fake);
      expect(query.getAll("transactionTypes")).toEqual(["DIVIDEND,INTEREST"]);
      expect(query.get("from")).toBe("2026-09-01");
      expect(query.get("to")).toBe("2026-09-30");
      expect(query.get("cursor")).toBe("opaque/cursor+1");
      expect(query.get("limit")).toBe("100");
    }));

  test("빈 유형 목록은 query 에서 빠져 전체 유형이다", async () =>
    run(async (fake, client) => {
      fake.on("GET", path, examples.empty!.value);
      await tool(client, "list_transactions", { transactionTypes: [] });
      expect(onlyRequest(fake).has("transactionTypes")).toBe(false);
    }));

  test("틀린 유형, 날짜, 순서, 쪽 크기는 HTTP 전에 거절한다", async () =>
    run(async (fake, client) => {
      for (const args of [
        { transactionTypes: ["STOCK_DIVIDEND"] },
        { from: "2026-02-30" },
        { to: "2026/09/30" },
        { from: "2026-10-01", to: "2026-09-30" },
        { limit: 0 },
        { limit: 101 },
        { limit: 1.5 },
        { account: "8" },
      ]) {
        // 공식 enum 밖의 유형과 모르는 칸은 MCP 입력 schema 가, 나머지는 도구가 거절한다.
        const result = await client.callTool({
          name: "list_transactions",
          arguments: args,
        });
        expect(result.isError, JSON.stringify(args)).toBe(true);
      }
      await expectFailure(
        client,
        "TOSSINVEST_INVALID_INPUT",
        "list_transactions",
        {
          from: "2026-10-01",
          to: "2026-09-30",
        },
      );
      expect(fake.seen("GET")).toHaveLength(0);
    }));

  test("같은 날의 from 과 to 는 받는다", async () =>
    run(async (fake, client) => {
      fake.on("GET", path, examples.empty!.value);
      const { result } = await tool(client, "list_transactions", {
        from: "2026-09-15",
        to: "2026-09-15",
      });
      expect(result.isError).toBeUndefined();
    }));

  test("커서 오류 400 은 TOSSINVEST_INVALID_INPUT 이다", async () =>
    run(async (fake, client) => {
      fake.routes.set(`GET ${path}`, apiError(400, "invalid-request"));
      await expectFailure(
        client,
        "TOSSINVEST_INVALID_INPUT",
        "list_transactions",
        {
          cursor: "stale",
        },
      );
    }));

  test("알 수 없는 유형과 통화도 버리지 않는다", async () =>
    run(async (fake, client) => {
      const row = {
        ...examples.dividendAndInterest!.value.result.transactions[0],
        transactionType: "FUTURE_TYPE",
        currency: "FUTURE_CURRENCY",
        marketCountry: "FUTURE_MARKET",
      };
      fake.on("GET", path, {
        result: { transactions: [row], nextCursor: null, hasNext: false },
      });
      const { body } = await tool(client, "list_transactions");
      expect(record(body.result).transactions).toEqual([row]);
      expect(body.count).toBe(1);
    }));

  test("거래내역은 TRANSACTION 그룹의 초당 5회 한도를 쓴다", () => {
    expect(GROUP_LIMITS.TRANSACTION).toBe(5);
  });
});
