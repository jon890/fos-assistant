/**
 * 모르는 실패와 응답 계약 오류가 모델에게는 선언된 코드만, 표준 오류에는 단계와 상태, 예외 종류를 담은 진단 줄을 남기는지 본다.
 * 줄의 값은 대시보드 plugin 의 `connector_child_log` 가 받는 낱말 모양이어야 하고, 서비스의 글, 토큰, 계좌가 섞이지 않아야 한다.
 */
import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { guard, logStartFailure } from "../src/errors.ts";
import { officialFields } from "../src/official-response.ts";
import { createTossinvestServer } from "../src/server.ts";
import {
  FakeToss,
  accountNo,
  credentials,
  expectFailure,
  tokenPrefix,
  upstreamText,
  withMcp,
} from "./support.ts";

let written: string[] = [];
const originalWrite = process.stderr.write;

beforeEach(() => {
  written = [];
  process.stderr.write = ((chunk: unknown) => {
    written.push(String(chunk));
    return true;
  }) as typeof process.stderr.write;
});

afterEach(() => {
  process.stderr.write = originalWrite;
});

const WORD = /^[a-z0-9_.]{1,60}$/;

function diagnostics() {
  const lines = written
    .join("")
    .split("\n")
    .filter((line) => line.includes("tossinvest_diagnostic"));
  for (const line of lines) {
    for (const leaked of [upstreamText, tokenPrefix, accountNo])
      expect(line).not.toContain(leaked);
    const entry = JSON.parse(line).tossinvest_diagnostic as Record<
      string,
      unknown
    >;
    for (const [key, value] of Object.entries(entry)) {
      expect(key).toMatch(WORD);
      if (value !== null) expect(value as string).toMatch(WORD);
    }
  }
  return lines.map((line) => JSON.parse(line).tossinvest_diagnostic);
}

function setup() {
  const fake = new FakeToss();
  const server = createTossinvestServer({
    apiBase: fake.url,
    env: credentials,
  });
  return { fake, server };
}

describe("토스증권 진단 줄", () => {
  test("계약과 다른 200 응답은 TOSSINVEST_UNAVAILABLE 이고 응답 계약 까닭을 남긴다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/api/v1/accounts", {
      result: [
        { accountNo, accountSeq: 7, accountType: { kind: upstreamText } },
      ],
    });
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "TOSSINVEST_UNAVAILABLE", "list_accounts"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([
      {
        tool: "list_accounts",
        code: "tossinvest_unavailable",
        stage: "api",
        status: "200",
        reason: "malformed",
        error_class: "response_contract",
      },
    ]);
  });

  test("JSON 이 아닌 200 응답은 파싱 예외 종류를 남긴다", async () => {
    const { fake, server } = setup();
    fake.routes.set(
      "GET /api/v1/accounts",
      () => new Response(upstreamText, { status: 200 }),
    );
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "TOSSINVEST_UNAVAILABLE", "list_accounts"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([
      {
        tool: "list_accounts",
        code: "tossinvest_unavailable",
        stage: "api",
        status: "200",
        reason: "malformed",
        error_class: "syntaxerror",
      },
    ]);
  });

  test("API 의 5xx 는 api 단계와 상태를 남긴다", async () => {
    const { fake, server } = setup();
    fake.fail("GET", "/api/v1/accounts", 503, "unavailable");
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "TOSSINVEST_UNAVAILABLE", "list_accounts"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([
      {
        tool: "list_accounts",
        code: "tossinvest_unavailable",
        stage: "api",
        status: "503",
      },
    ]);
  });

  test("닿지 못한 요청은 TOSSINVEST_NETWORK 와 transport 단계, 예외 종류를 남긴다", async () => {
    const closed = new FakeToss();
    const apiBase = closed.url;
    closed.stop();
    const server = createTossinvestServer({ apiBase, env: credentials });
    await withMcp(server, (client) =>
      expectFailure(client, "TOSSINVEST_NETWORK", "list_accounts"),
    );
    const [entry] = diagnostics();
    expect(entry).toMatchObject({
      tool: "list_accounts",
      code: "tossinvest_network",
      stage: "transport",
    });
    expect(typeof entry.error_class).toBe("string");
  });

  test("공식 계약에 없는 응답 구조는 일반 Error 가 아니라 선언된 코드와 response_schema 단계다", async () => {
    const result = await guard("get_stock_statistics", async () =>
      officialFields({ token: upstreamText }, { type: "object" }),
    );
    expect((result as { isError?: boolean }).isError).toBe(true);
    expect(JSON.parse(result.content[0]!.text)).toEqual({
      error: { code: "TOSSINVEST_UNAVAILABLE" },
    });
    expect(diagnostics()).toEqual([
      {
        tool: "get_stock_statistics",
        code: "tossinvest_unavailable",
        stage: "response_schema",
      },
    ]);
  });

  test("모르는 예외는 TOSSINVEST_UNAVAILABLE 로 접고 도구 이름과 예외 종류만 남긴다", async () => {
    const result = await guard("list_accounts", async () => {
      throw new RangeError(upstreamText);
    });
    expect(JSON.parse(result.content[0]!.text)).toEqual({
      error: { code: "TOSSINVEST_UNAVAILABLE" },
    });
    expect(diagnostics()).toEqual([
      { tool: "list_accounts", stage: "unknown", error_class: "rangeerror" },
    ]);
  });

  test.each([
    [
      "Bearer 가 아닌 토큰",
      { token_type: "MAC", expires_in: 3600 },
      "token_shape",
      "200",
    ],
    [
      "수명이 너무 긴 토큰",
      { token_type: "Bearer", expires_in: Number.MAX_SAFE_INTEGER },
      "token_lifetime",
      undefined,
    ],
  ] as const)(
    "%s 응답은 token 단계와 %s 까닭을 남긴다",
    async (_name, body, reason, status) => {
      const { fake, server } = setup();
      fake.routes.set("POST /oauth2/token", () =>
        Response.json({ access_token: `${tokenPrefix}x`, ...body }),
      );
      try {
        await withMcp(server, (client) =>
          expectFailure(client, "TOSSINVEST_UNAVAILABLE", "list_accounts"),
        );
      } finally {
        fake.stop();
      }
      expect(diagnostics()).toEqual([
        {
          tool: "list_accounts",
          code: "tossinvest_unavailable",
          stage: "token",
          ...(status ? { status } : {}),
          reason,
        },
      ]);
    },
  );

  test("다시 받은 토큰도 철회됐다고 하면 token_revoked_again 을 남긴다", async () => {
    const { fake, server } = setup();
    fake.fail("GET", "/api/v1/accounts", 401, "token-revoked");
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "TOSSINVEST_UNAVAILABLE", "list_accounts"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([
      {
        tool: "list_accounts",
        code: "tossinvest_unavailable",
        stage: "api",
        reason: "token_revoked_again",
      },
    ]);
  });

  test("서버 시작 실패는 고정 코드 줄 뒤에 start 단계와 예외 종류만 남긴다", () => {
    logStartFailure(new TypeError(upstreamText));
    expect(written[0]).toBe("TOSSINVEST_MCP_START_FAILED\n");
    expect(diagnostics()).toEqual([
      { tool: "server", stage: "start", error_class: "typeerror" },
    ]);
  });
});
