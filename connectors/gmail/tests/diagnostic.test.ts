/**
 * 모르는 실패와 잠시 뒤 다시 할 실패가 모델에게는 선언된 코드만, 표준 오류에는 단계와 상태, 예외 종류를 담은 진단 줄을 남기는지 본다.
 * 줄의 값은 대시보드 plugin 의 `connector_child_log` 가 받는 낱말 모양이어야 하고, 응답 본문과 토큰이 섞이지 않아야 한다.
 */
import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { guard, logStartFailure } from "../src/errors.ts";
import { Gmail } from "../src/gmail-client.ts";
import { createGmailServer } from "../src/server.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
  expectFailure,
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
    .filter((line) => line.includes("gmail_diagnostic"));
  for (const line of lines) {
    expect(line).not.toContain(upstreamText);
    expect(line).not.toContain(accessToken);
    const entry = JSON.parse(line).gmail_diagnostic as Record<string, unknown>;
    for (const [key, value] of Object.entries(entry)) {
      expect(key).toMatch(WORD);
      if (value !== null) expect(value as string).toMatch(WORD);
    }
  }
  return lines.map((line) => JSON.parse(line).gmail_diagnostic);
}

function setup(tokenUrl?: string) {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  const server = createGmailServer({
    tokenUrl: tokenUrl ?? `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    env: credentials,
  });
  return { fake, server };
}

describe("Gmail 진단 줄", () => {
  test.each([429, 302, 503])(
    "API 상태 %i 는 GMAIL_UNAVAILABLE 이고 진단 줄에 api 단계와 상태를 남긴다",
    async (status) => {
      const { fake, server } = setup();
      fake.on(
        "GET",
        "/gmail/profile",
        { error: { message: upstreamText } },
        status,
      );
      try {
        await withMcp(server, (client) =>
          expectFailure(
            client,
            "GMAIL_UNAVAILABLE",
            "get_profile",
            {},
            status !== 302,
          ),
        );
      } finally {
        fake.stop();
      }
      expect(fake.seen("GET", "/gmail/profile")).toHaveLength(
        status === 302 ? 1 : 2,
      );
      expect(diagnostics()).toEqual([
        {
          tool: "get_profile",
          code: "gmail_unavailable",
          stage: "api",
          status: String(status),
        },
      ]);
    },
  );

  test("token 발급의 5xx 는 token 단계로 남긴다", async () => {
    const { fake, server } = setup();
    fake.on("POST", "/token", { error: upstreamText }, 500);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
    } finally {
      fake.stop();
    }
    expect(fake.seen("POST", "/token")).toHaveLength(1);
    expect(diagnostics()).toEqual([
      {
        tool: "get_profile",
        code: "gmail_unavailable",
        stage: "token",
        status: "500",
      },
    ]);
  });

  test("닿지 못한 token 요청은 transport 까닭과 예외 종류를 남긴다", async () => {
    const closed = new FakeGoogle();
    const tokenUrl = `${closed.url}/token`;
    closed.stop();
    const { fake, server } = setup(tokenUrl);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
    } finally {
      fake.stop();
    }
    const [entry] = diagnostics();
    expect(entry).toMatchObject({
      tool: "get_profile",
      stage: "token",
      reason: "transport",
    });
    expect(typeof entry.error_class).toBe("string");
  });

  test("200 의 손상 JSON 은 malformed_json 까닭을 남긴다", async () => {
    const { fake, server } = setup();
    fake.routes.set(
      "GET /gmail/profile",
      new Response(upstreamText, { status: 200 }),
    );
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([
      {
        tool: "get_profile",
        code: "gmail_unavailable",
        stage: "api",
        status: "200",
        reason: "malformed_json",
      },
    ]);
  });

  test("모르는 예외는 GMAIL_UNAVAILABLE 로 접고 도구 이름과 예외 종류만 남긴다", async () => {
    const result = await guard("get_profile", async () => {
      throw new TypeError(upstreamText);
    });
    expect((result as { isError?: boolean }).isError).toBe(true);
    expect(JSON.parse(result.content[0]!.text)).toEqual({
      error: { code: "GMAIL_UNAVAILABLE" },
    });
    expect(diagnostics()).toEqual([
      { tool: "get_profile", stage: "unknown", error_class: "typeerror" },
    ]);
  });

  test("메일함을 바꾸기 전에 모르는 예외로 멈추면 바뀐 메일이 0통이라고 답하고 예외는 종류만 남긴다", async () => {
    const gmail = new Gmail({ env: credentials });
    const failed = gmail.failure(new RangeError(upstreamText));
    const result = await guard("modify_labels", () => Promise.reject(failed));
    expect(JSON.parse(result.content[0]!.text)).toEqual({
      error: { code: "GMAIL_UNAVAILABLE", changed_count: 0 },
    });
    expect(diagnostics()).toEqual([
      {
        tool: "modify_labels",
        code: "gmail_unavailable",
        stage: "unknown",
        error_class: "rangeerror",
      },
    ]);
    expect(written.join("")).not.toContain(upstreamText);
  });

  test("메일함을 바꿨을 수 있으면 그 뒤의 모르는 예외에 바뀐 수를 적지 않는다", async () => {
    const gmail = new Gmail({
      env: credentials,
      send: () => Promise.reject(new TypeError(upstreamText)),
    });
    await gmail
      .api("/messages/batchModify", "POST", undefined, {}, accessToken)
      .catch(() => undefined);
    const failed = gmail.failure(new RangeError(upstreamText));
    const result = await guard("modify_labels", () => Promise.reject(failed));
    expect(JSON.parse(result.content[0]!.text)).toEqual({
      error: { code: "GMAIL_UNAVAILABLE" },
    });
    expect(written.join("")).not.toContain(upstreamText);
  });

  test("거절된 자격 증명처럼 까닭이 코드로 충분한 실패는 진단 줄을 남기지 않는다", async () => {
    const { fake, server } = setup();
    fake.on("GET", "/gmail/profile", { error: { message: upstreamText } }, 401);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAUTHORIZED", "get_profile"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([]);
  });

  test("access_token 이 없는 토큰 응답은 token 단계와 no_access_token 을 남긴다", async () => {
    const { fake, server } = setup();
    fake.on("POST", "/token", { token_type: "Bearer" });
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile"),
      );
    } finally {
      fake.stop();
    }
    expect(diagnostics()).toEqual([
      {
        tool: "get_profile",
        code: "gmail_unavailable",
        stage: "token",
        reason: "no_access_token",
      },
    ]);
  });

  test("서버 시작 실패는 고정 코드 줄 뒤에 start 단계와 예외 종류만 남긴다", () => {
    logStartFailure(new TypeError(upstreamText));
    expect(written[0]).toBe("GMAIL_MCP_START_FAILED\n");
    expect(diagnostics()).toEqual([
      { tool: "server", stage: "start", error_class: "typeerror" },
    ]);
  });
});
