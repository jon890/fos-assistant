import { describe, expect, spyOn, test } from "bun:test";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { Tossinvest } from "../src/client.ts";
import {
  operationFor,
  type SectorDetailResponse,
  type SectorRankingResponse,
  type SectorStocksResponse,
} from "../src/api-contract.ts";
import type { JsonObject } from "../src/values.ts";
import { registerSectorTools } from "../src/sector-tools.ts";
import { apiErrorCode } from "../src/transport.ts";
import { createToolRegistration } from "../src/tool-registration.ts";
import {
  FakeToss,
  apiError,
  credentials,
  expectFailure,
  json,
  tool,
  withMcp,
  useSkippedWaits,
} from "./support.ts";
import { successExamples } from "./official-document.ts";
import { official as fixture } from "./official-fixture.ts";

const skipped = useSkippedWaits({ frozen: true });

const example = <Result = unknown>(path: string, name: string) =>
  structuredClone(successExamples<Result>(fixture, path)[name]!.value);

const operations = new Set([
  "issueOAuth2Token",
  "listSectors",
  "getSectorRankings",
  "getSector",
  "getSectorStocks",
  "getSectorEtfs",
]);
const cases = [
  {
    name: "list_sectors",
    path: "/api/v1/sectors",
    template: "/api/v1/sectors",
    args: {},
    sample: "sectors",
    id: "listSectors",
  },
  {
    name: "get_sector_rankings",
    path: "/api/v1/sectors/rankings",
    template: "/api/v1/sectors/rankings",
    args: { type: "TOP_GAINERS", marketCountry: "KR", duration: "1d" },
    sample: "topGainers",
    id: "getSectorRankings",
  },
  {
    name: "get_sector",
    path: "/api/v1/sectors/100",
    template: "/api/v1/sectors/{sectorId}",
    args: { sectorId: "100", marketCountry: "KR" },
    sample: "sector",
    id: "getSector",
  },
  {
    name: "get_sector_stocks",
    path: "/api/v1/sectors/100/stocks",
    template: "/api/v1/sectors/{sectorId}/stocks",
    args: { sectorId: "100", marketCountry: "KR" },
    sample: "krStocks",
    id: "getSectorStocks",
  },
  {
    name: "get_sector_etfs",
    path: "/api/v1/sectors/100/etfs",
    template: "/api/v1/sectors/{sectorId}/etfs",
    args: { sectorId: "100", marketCountry: "KR" },
    sample: "krEtfs",
    id: "getSectorEtfs",
  },
] as const;

async function session(
  work: (
    fake: FakeToss,
    client: Parameters<Parameters<typeof withMcp>[1]>[0],
  ) => Promise<void>,
  timeoutMs = 4000,
) {
  const fake = new FakeToss(operations);
  try {
    const server = new McpServer({
      name: "sector-module-test",
      version: "1.0.0",
    });
    registerSectorTools(
      createToolRegistration(server),
      new Tossinvest({ apiBase: fake.url, env: credentials, timeoutMs }),
    );
    await withMcp(server, (client) => work(fake, client));
  } finally {
    fake.stop();
  }
}

describe("섹터 조회 모듈의 SDK와 HTTP", () => {
  test("404 상태와 공식 원인 코드가 함께 맞을 때만 입력 오류로 분류한다", () => {
    for (const [status, code, expected] of [
      [404, "sector-not-found", "TOSSINVEST_INVALID_INPUT"],
      [404, "stock-not-found", "TOSSINVEST_INVALID_INPUT"],
      [404, "not-found", "TOSSINVEST_UNAVAILABLE"],
      [500, "sector-not-found", "TOSSINVEST_UNAVAILABLE"],
      [401, "sector-not-found", "TOSSINVEST_UNAUTHORIZED"],
      [403, "sector-not-found", "TOSSINVEST_FORBIDDEN"],
      [429, "sector-not-found", "TOSSINVEST_RATE_LIMITED"],
    ] as const) {
      expect(
        apiErrorCode({
          status,
          data: { error: { code } },
          ok: false,
          empty: false,
          retryAfterMs: 0,
        }),
      ).toBe(expected);
    }
  });
  test("공식 5개 operation에 도달하고 전체 결과와 읽기 권한을 보존한다", async () => {
    await session(async (fake, client) => {
      const listed = await client.listTools();
      expect(listed.tools.map((item) => item.name).sort()).toEqual(
        cases.map((item) => item.name).sort(),
      );
      for (const item of listed.tools) {
        expect(item.annotations?.readOnlyHint).toBe(true);
        expect(item.inputSchema.additionalProperties).toBe(false);
      }
      for (const item of cases) {
        const body = example<JsonObject>(item.template, item.sample);
        fake.on("GET", item.path, body);
        const reply = await tool(client, item.name, item.args);
        expect(reply.result.isError).not.toBe(true);
        expect(reply.body).toEqual({ result: body.result, metadata: {} });
        expect(reply.result.structuredContent).toEqual(reply.body);
        const received = fake.seen("GET", item.path);
        expect(received).toHaveLength(1);
        const request = received[0]!;
        const { sectorId: _sectorId, ...query } = item.args as Record<
          string,
          string
        >;
        expect(Object.fromEntries(request.query)).toEqual(query);
        expect(request.body).toBe("");
        expect(request.headers.get("authorization")).toMatch(
          /^Bearer fake-access-token-/,
        );
        expect(request.headers.has("x-tossinvest-account")).toBe(false);
        expect(operationFor(request.method, request.path).id).toBe(item.id);
        expect(fixture.paths[item.template]!.get!.operationId).toBe(item.id);
      }
      expect(
        new Set(
          fake
            .seen("GET")
            .map((request) => operationFor(request.method, request.path).id),
        ),
      ).toEqual(new Set(cases.map((item) => item.id)));
      expect(fake.seen("GET")).toHaveLength(5);
      expect(fake.seen("POST", "/oauth2/token")).toHaveLength(1);
      expect(
        fake.requests.filter(
          (request) =>
            ["POST", "DELETE"].includes(request.method) &&
            request.path !== "/oauth2/token",
        ),
      ).toHaveLength(0);
    });
  });

  test("두 시장·두 랭킹 기준·6개 기간의 모든 조합을 전달한다", async () => {
    await session(async (fake, client) => {
      const path = "/api/v1/sectors/rankings";
      fake.on("GET", path, example(path, "emptyRankings"));
      for (const marketCountry of ["KR", "US"])
        for (const type of ["TOP_GAINERS", "MARKET_TRADING_AMOUNT"])
          for (const duration of ["1d", "1w", "1mo", "3mo", "6mo", "1y"]) {
            expect(
              (
                await tool(client, "get_sector_rankings", {
                  type,
                  marketCountry,
                  duration,
                })
              ).body,
            ).toEqual({ result: { rankings: [] }, metadata: {} });
            expect(Object.fromEntries(fake.seen("GET").at(-1)!.query)).toEqual({
              type,
              marketCountry,
              duration,
            });
          }
      expect(fake.seen("GET")).toHaveLength(24);
    });
  }, 10000);

  test("공식 예시 전부의 계층·null·decimal·ETF와 빈 배열을 보존한다", async () => {
    await session(async (fake, client) => {
      for (const item of cases) {
        for (const [name, value] of Object.entries(
          successExamples(fixture, item.template),
        )) {
          const body = structuredClone(value.value);
          fake.on("GET", item.path, body);
          const args = {
            ...item.args,
            ...(item.name === "list_sectors"
              ? {}
              : {
                  marketCountry:
                    name.startsWith("us") || name === "marketTradingAmount"
                      ? "US"
                      : "KR",
                }),
          };
          const reply = await tool(client, item.name, args);
          expect(reply.body).toEqual({ result: body.result, metadata: {} });
        }
      }
      const detail = example<SectorDetailResponse>(
        "/api/v1/sectors/{sectorId}",
        "sector",
      );
      detail.result.summary = null;
      detail.result.depth = 0;
      detail.result.parentSectorId = null;
      fake.on("GET", "/api/v1/sectors/100", detail);
      expect(
        (
          await tool(client, "get_sector", {
            sectorId: "100",
            marketCountry: "US",
          })
        ).body.result,
      ).toEqual(detail.result);
      const stocks = example<SectorStocksResponse>(
        "/api/v1/sectors/{sectorId}/stocks",
        "krStocks",
      );
      stocks.result.stocks[0]!.volume = "0.9876543210987654321098765432";
      stocks.result.stocks[0]!.marketCapitalization = null;
      fake.on("GET", "/api/v1/sectors/100/stocks", stocks);
      fake.on("GET", "/api/v1/sectors/42/stocks", stocks);
      for (const sectorId of ["100", "42"])
        expect(
          (
            await tool(client, "get_sector_stocks", {
              sectorId,
              marketCountry: "KR",
            })
          ).body.result,
        ).toEqual(stocks.result);
      const rankings = example<SectorRankingResponse>(
        "/api/v1/sectors/rankings",
        "topGainers",
      );
      // 설명에는 항상 값이 있다고 쓰였지만 공식 schema는 null을 허용한다.
      rankings.result.rankings[0]!.changeRate = null;
      fake.on("GET", "/api/v1/sectors/rankings", rankings);
      expect(
        (await tool(client, "get_sector_rankings", cases[1].args)).body.result,
      ).toEqual(rankings.result);
    });
  }, 10000);

  test("40자 식별자를 한 path segment로 보낸다", async () => {
    await session(async (fake, client) => {
      const sectorId = "Ab_9-".repeat(8);
      for (const item of cases.slice(2)) {
        const path = item.path.replace("100", sectorId);
        fake.on("GET", path, example(item.template, item.sample));
        expect(
          (await tool(client, item.name, { sectorId, marketCountry: "US" }))
            .result.isError,
        ).not.toBe(true);
        expect(fake.seen("GET", path)).toHaveLength(1);
        expect(Object.fromEntries(fake.seen("GET", path)[0]!.query)).toEqual({
          marketCountry: "US",
        });
      }
    });
  });

  test("상세의 rankings 충돌만 거절하고 주식과 ETF 경로는 허용한다", async () => {
    await session(async (fake, client) => {
      await expectFailure(client, "TOSSINVEST_INVALID_INPUT", "get_sector", {
        sectorId: "rankings",
        marketCountry: "KR",
      });
      expect(fake.requests).toHaveLength(0);
      expect(fake.issued).toBe(0);
      for (const item of cases.slice(3)) {
        const path = item.path.replace("100", "rankings");
        expect(operationFor("GET", path).id).toBe(item.id);
        fake.on("GET", path, example(item.template, item.sample));
        expect(
          (
            await tool(client, item.name, {
              sectorId: "rankings",
              marketCountry: "KR",
            })
          ).result.isError,
        ).toBeUndefined();
        expect(fake.seen("GET", path)).toHaveLength(1);
      }
    });
  });

  test("잘못된 입력은 인증과 HTTP 전송 전에 거절한다", async () => {
    await session(async (fake, client) => {
      for (const item of cases.slice(2)) {
        for (const sectorId of [
          "",
          "x".repeat(41),
          "../100",
          "100/stocks",
          "%2F",
          "a?x=1",
          "a#b",
          "가",
          " x",
        ])
          expect(
            (
              await client.callTool({
                name: item.name,
                arguments: { sectorId, marketCountry: "KR" },
              })
            ).isError,
          ).toBe(true);
        for (const marketCountry of ["JP", "kr", "", null])
          expect(
            (
              await client.callTool({
                name: item.name,
                arguments: { sectorId: "100", marketCountry },
              })
            ).isError,
          ).toBe(true);
        expect(
          (
            await client.callTool({
              name: item.name,
              arguments: { sectorId: "100" },
            })
          ).isError,
        ).toBe(true);
      }
      for (const args of [
        { ...cases[1].args, type: "OTHER" },
        { ...cases[1].args, duration: "1m" },
        { ...cases[1].args, marketCountry: "JP" },
        { type: "TOP_GAINERS", marketCountry: "KR" },
      ])
        expect(
          (
            await client.callTool({
              name: "get_sector_rankings",
              arguments: args,
            })
          ).isError,
        ).toBe(true);
      for (const item of cases)
        expect(
          (
            await client.callTool({
              name: item.name,
              arguments: { ...item.args, page: 1 },
            })
          ).isError,
        ).toBe(true);
      expect(fake.requests).toHaveLength(0);
      expect(fake.issued).toBe(0);
    });
  });

  test("404와 5xx는 안전한 오류로 알리고 재송신하지 않는다", async () => {
    for (const [status, code, expected] of [
      [404, "sector-not-found", "TOSSINVEST_INVALID_INPUT"],
      [404, "not-found", "TOSSINVEST_UNAVAILABLE"],
      [500, "sector-not-found", "TOSSINVEST_UNAVAILABLE"],
      [500, "internal-error", "TOSSINVEST_UNAVAILABLE"],
      [503, "internal-error", "TOSSINVEST_UNAVAILABLE"],
    ] as const) {
      await session(async (fake, client) => {
        fake.fail("GET", "/api/v1/sectors/100", status, code);
        await expectFailure(client, expected, "get_sector", cases[2].args);
        expect(fake.seen("GET")).toHaveLength(1);
      });
    }
  });

  test("429는 한 번만 재송신하고 성공과 계속되는 실패를 구분한다", async () => {
    for (const recovered of [true, false]) {
      await session(async (fake, client) => {
        fake.sequence("GET", "/api/v1/sectors", [
          apiError(429, "rate-limit-exceeded"),
          recovered
            ? () => json(example("/api/v1/sectors", "sectors"))
            : apiError(429, "rate-limit-exceeded"),
        ]);
        if (recovered)
          expect((await tool(client, "list_sectors")).result.isError).not.toBe(
            true,
          );
        else
          await expectFailure(
            client,
            "TOSSINVEST_RATE_LIMITED",
            "list_sectors",
          );
        expect(fake.seen("GET")).toHaveLength(2);
        expect(fake.issued).toBe(1);
      });
    }
  }, 5000);

  test("HTTP timeout과 1 MiB를 넘는 본문을 거절한다", async () => {
    // 제한 시간은 실제 타이머 대신 섹터 요청이 서버에 도착한 순간 끝낸다.
    // 실제 50ms 를 재면 바쁜 컴퓨터에서 토큰 발급이 먼저 시간을 다 써 섹터 요청이 나가지 않는다.
    const limits: number[] = [];
    let expire = () => {};
    const timeout = spyOn(AbortSignal, "timeout").mockImplementation((ms) => {
      const controller = new AbortController();
      limits.push(ms);
      expire = () =>
        controller.abort(new DOMException("timed out", "TimeoutError"));
      return controller.signal;
    });
    try {
      await session(async (fake, client) => {
        const issueToken = fake.routes.get(
          "POST /oauth2/token",
        ) as () => Response;
        fake.routes.set("POST /oauth2/token", () => {
          // 토큰 발급에 20ms 가 걸린 것으로 한다.
          skipped.skipped += 20;
          return issueToken();
        });
        fake.routes.set("GET /api/v1/sectors", () => {
          expire();
          return new Promise<Response>(() => {});
        });
        await expectFailure(client, "TOSSINVEST_NETWORK", "list_sectors");
        expect(fake.seen("GET")).toHaveLength(1);
        // 섹터 요청은 새 제한 시간이 아니라 토큰 발급이 쓰고 남은 시간을 받는다.
        expect(limits).toEqual([50, 30]);
      }, 50);
    } finally {
      timeout.mockRestore();
    }
    await session(async (fake, client) => {
      fake.on("GET", "/api/v1/sectors", {
        result: { sectors: [], padding: "x".repeat(1024 * 1024) },
      });
      await expectFailure(client, "TOSSINVEST_UNAVAILABLE", "list_sectors");
      expect(fake.seen("GET")).toHaveLength(1);
    });
  });

  test("잘못된 행이 있으면 정상 행만 남기지 않고 전체 오류를 반환한다", async () => {
    await session(async (fake, client) => {
      for (const item of cases) {
        const body = example<JsonObject>(item.template, item.sample);
        if (item.name === "get_sector") delete body.result.performance;
        else {
          const rows =
            body.result[
              item.name === "list_sectors"
                ? "sectors"
                : item.name === "get_sector_rankings"
                  ? "rankings"
                  : item.name === "get_sector_stocks"
                    ? "stocks"
                    : "etfs"
            ];
          (rows as unknown[]).push({ name: "필수 필드가 빠진 행" });
        }
        fake.on("GET", item.path, body);
        await expectFailure(
          client,
          "TOSSINVEST_UNAVAILABLE",
          item.name,
          item.args,
        );
      }
    });
  });

  test("SECTOR는 큐를 공유하고 SECTOR_RANKING은 독립 큐를 쓴다", async () => {
    await session(async (fake, client) => {
      for (const item of cases)
        fake.routes.set(`GET ${item.path}`, () =>
          json(example(item.template, item.sample)),
        );
      await tool(client, "list_sectors");
      expect(skipped.waits).toEqual([]);
      // 요청을 하나씩 보내 대기가 어느 요청의 것인지 가린다. SECTOR_RANKING 은 방금 쓴 SECTOR 예산과 별개라 기다리지 않는다.
      await tool(client, "get_sector_rankings", cases[1].args);
      expect(skipped.waits).toEqual([]);
      // 같은 SECTOR 그룹의 두 번째 요청은 간격을 기다린다.
      await tool(client, "get_sector", cases[2].args);
      expect(skipped.waits).toEqual([200]);
      expect(operationFor("GET", cases[2].path).group).toBe("SECTOR");
      expect(operationFor("GET", cases[1].path).group).toBe("SECTOR_RANKING");
    });
    await session(async (fake, client) => {
      fake.on("GET", "/api/v1/sectors", example("/api/v1/sectors", "sectors"));
      await tool(client, "list_sectors");
      await expectFailure(
        client,
        "TOSSINVEST_NETWORK",
        "get_sector",
        cases[2].args,
      );
      expect(fake.seen("GET", "/api/v1/sectors/100")).toHaveLength(0);
    }, 100);
  });
});
