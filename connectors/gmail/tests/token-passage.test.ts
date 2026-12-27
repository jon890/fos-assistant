/**
 * 단추로 만든 연결은 실행기가 넣은 토큰 통로 주소(`GMAIL_OAUTH_TOKEN_URL`)에서 토큰을 받는지 본다.
 * 통로 주소가 빈 값이면 붙여 넣은 세 칸으로 스스로 갱신한다(docs/features/connectors/connector-oauth/spec.md REQ10).
 */
import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { createGmailServer } from "../src/server.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
  expectFailure,
  json,
  tool,
  withMcp,
} from "./support.ts";

const MARK = "k7.signature-for-tests";
const PASSAGE = `/internal/connector-token/${MARK}`;
const profile = {
  emailAddress: "me@example.com",
  messagesTotal: 3,
  threadsTotal: 2,
};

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

/** 통로 주소만 env 로 받은 단추 연결의 서버다. 세 칸은 비어 있다. */
function buttonSetup() {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: "must-not-be-used" });
  fake.on("GET", "/gmail/profile", profile);
  const server = createGmailServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    env: { GMAIL_OAUTH_TOKEN_URL: `${fake.url}${PASSAGE}` },
  });
  return { fake, server };
}

describe("Gmail 토큰 통로", () => {
  test("통로 주소가 있으면 도구마다 통로에서 토큰을 받고 Google 토큰 주소를 부르지 않는다", async () => {
    const { fake, server } = buttonSetup();
    fake.on("GET", PASSAGE, {
      access_token: accessToken,
      expires_at: 1_900_000_000,
    });
    try {
      await withMcp(server, async (client) => {
        expect((await tool(client, "get_profile")).body).toEqual({
          email: "me@example.com",
          messages_total: 3,
          threads_total: 2,
        });
        await tool(client, "get_profile");
      });
      expect(fake.seen("GET", PASSAGE)).toHaveLength(2);
      expect(fake.seen("POST", "/token")).toHaveLength(0);
      expect(
        fake.seen("GET", "/gmail/profile")[0]!.headers.get("authorization"),
      ).toBe(`Bearer ${accessToken}`);
    } finally {
      fake.stop();
    }
  });

  test.each([401, 404, 409])(
    "통로가 %i 로 답하면 다시 연결할 일인 GMAIL_UNAUTHORIZED 다",
    async (status) => {
      const { fake, server } = buttonSetup();
      fake.routes.set(`GET ${PASSAGE}`, new Response(null, { status }));
      try {
        await withMcp(server, (client) =>
          expectFailure(client, "GMAIL_UNAUTHORIZED", "get_profile"),
        );
        expect(fake.seen("GET", "/gmail/profile")).toHaveLength(0);
      } finally {
        fake.stop();
      }
      expect(written.join("")).not.toContain(MARK);
    },
  );

  test("통로가 503 으로 답하면 잠시 뒤 다시 할 GMAIL_UNAVAILABLE 이다", async () => {
    const { fake, server } = buttonSetup();
    fake.routes.set(`GET ${PASSAGE}`, new Response(null, { status: 503 }));
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_UNAVAILABLE", "get_profile", {}, true),
      );
    } finally {
      fake.stop();
    }
  });

  test("통로가 토큰 없는 본문을 주면 GMAIL_UNAVAILABLE 이다", async () => {
    const { fake, server } = buttonSetup();
    fake.routes.set(`GET ${PASSAGE}`, json({ expires_at: 1 }));
    try {
      await withMcp(server, (client) =>
        expectFailure(
          client,
          "GMAIL_UNAVAILABLE",
          "get_profile",
          {},
          false,
          false,
        ),
      );
    } finally {
      fake.stop();
    }
  });

  test("통로 주소가 빈 값이면 붙여 넣은 refresh token 으로 갱신한다", async () => {
    const fake = new FakeGoogle();
    fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
    fake.on("GET", "/gmail/profile", profile);
    const server = createGmailServer({
      tokenUrl: `${fake.url}/token`,
      apiBase: `${fake.url}/gmail`,
      env: { ...credentials, GMAIL_OAUTH_TOKEN_URL: "" },
    });
    try {
      await withMcp(server, async (client) => {
        await tool(client, "get_profile");
      });
      expect(fake.seen("POST", "/token")).toHaveLength(1);
      expect(fake.seen("GET", PASSAGE)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });
});
