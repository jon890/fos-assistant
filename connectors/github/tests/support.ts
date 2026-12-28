import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { expect } from "bun:test";
import { createGithubServer, type GithubOptions } from "../src/server.ts";

export const pastedToken = "github_pat_fake_token_for_tests";
export const accessToken = "ghu_fake_access_token_for_tests";
export const upstreamText = "upstream-error-text-for-tests";
export const MARK = "k7.signature-for-tests";
export const PASSAGE = `/internal/connector-token/${MARK}`;
export const REPO = "octo/demo";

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

/**
 * 서버가 부를 수 있는 메서드와 경로의 전부다. 소스의 허용 목록과 따로 적어, 소스가 목록을 넓히면 이 테스트도 함께 고쳐야 통과한다.
 * Git 쓰기는 소유자와 이름이 같은 프로필 저장소에만 있다. 다른 저장소의 내용 쓰기, branch 만들기와 지우기, PR 머지, 이슈 지우기, 리뷰 승인과 지우기 같은 경로는 여기에 없다.
 */
const ALLOWED = [
  /^GET \/user$/,
  /^GET \/user\/repos$/,
  /^GET \/user\/installations$/,
  /^GET \/user\/installations\/\d+\/repositories$/,
  /^GET \/search\/issues$/,
  /^GET \/repos\/[^/]+\/[^/]+$/,
  /^(GET|POST) \/repos\/[^/]+\/[^/]+\/labels$/,
  /^(GET|POST) \/repos\/[^/]+\/[^/]+\/issues$/,
  /^(GET|PATCH) \/repos\/[^/]+\/[^/]+\/issues\/\d+$/,
  /^(GET|POST) \/repos\/[^/]+\/[^/]+\/issues\/\d+\/comments$/,
  /^GET \/repos\/[^/]+\/[^/]+\/issues\/comments\/\d+$/,
  /^POST \/repos\/[^/]+\/[^/]+\/issues\/\d+\/labels$/,
  /^DELETE \/repos\/[^/]+\/[^/]+\/issues\/\d+\/labels\/[^/]+$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls\/\d+$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls\/\d+\/files$/,
  /^(GET|POST) \/repos\/[^/]+\/[^/]+\/pulls\/\d+\/reviews$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls\/\d+\/reviews\/\d+$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls\/\d+\/reviews\/\d+\/comments$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls\/\d+\/comments$/,
  /^GET \/repos\/[^/]+\/[^/]+\/pulls\/comments\/\d+$/,
  /^POST \/repos\/[^/]+\/[^/]+\/pulls\/\d+\/comments\/\d+\/replies$/,
  /^GET \/repos\/[^/]+\/[^/]+\/contents\/.+$/,
  /^GET \/repos\/([^/]+)\/\1\/git\/ref\/heads\/.+$/,
  /^GET \/repos\/([^/]+)\/\1\/git\/commits\/[0-9a-f]{40}$/,
  /^POST \/repos\/([^/]+)\/\1\/git\/(blobs|trees|commits)$/,
  /^PATCH \/repos\/([^/]+)\/\1\/git\/refs\/heads\/.+$/,
  /^GET \/internal\/connector-token\/[A-Za-z0-9._-]+$/,
];

/** 실제 GitHub 대신 도구가 만든 HTTP 요청만 받는 짧게 사는 대역이다. 길이 없는 요청은 GitHub 처럼 404 로 답한다. */
export class FakeGithub {
  readonly requests: RecordedRequest[] = [];
  readonly routes = new Map<string, Route>();
  readonly server: ReturnType<typeof Bun.serve>;
  private outside: string[] = [];

  constructor() {
    this.server = Bun.serve({
      hostname: "127.0.0.1",
      port: 0,
      fetch: async (request) => {
        const url = new URL(request.url);
        const recorded = {
          method: request.method,
          path: decodeURIComponent(url.pathname),
          query: url.searchParams,
          headers: request.headers,
          body: await request.text(),
        };
        this.requests.push(recorded);
        const call = `${recorded.method} ${url.pathname}`;
        if (!ALLOWED.some((allowed) => allowed.test(call)))
          this.outside.push(call);
        const route = this.routes.get(`${recorded.method} ${recorded.path}`);
        if (!route) return json({ message: upstreamText }, 404);
        return route instanceof Response ? route.clone() : route(recorded);
      },
    });
  }

  get url() {
    return this.server.url.toString().replace(/\/$/, "");
  }

  on(method: string, path: string, body: unknown, status = 200) {
    this.routes.set(`${method} ${path}`, json(body, status));
  }

  handle(method: string, path: string, route: Route) {
    this.routes.set(`${method} ${path}`, route);
  }

  seen(method?: string, path?: string) {
    return this.requests.filter(
      (request) =>
        (!method || request.method === method) &&
        (!path || request.path === path),
    );
  }

  /** 읽기가 아닌 요청이다. 쓰기가 나가지 않았는지 볼 때 쓴다. */
  writes() {
    return this.requests.filter((request) => request.method !== "GET");
  }

  stop() {
    this.server.stop(true);
    expect(this.outside).toEqual([]);
  }
}

export function json(body: unknown, status = 200, headers?: HeadersInit) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", ...headers },
  });
}

/** 직접 입력한 token 으로 만든 연결의 서버다. 토큰 통로 주소가 비어 있다. */
export function tokenServer(fake: FakeGithub, options: GithubOptions = {}) {
  return createGithubServer({
    apiBase: fake.url,
    env: {
      GITHUB_CONNECTOR_TOKEN: pastedToken,
      GITHUB_CONNECTOR_TOKEN_URL: "",
    },
    ...options,
  });
}

/** 단추로 만든 연결의 서버다. 실행기가 토큰 통로 주소만 넣고 token 칸은 비어 있다. */
export function buttonServer(fake: FakeGithub, options: GithubOptions = {}) {
  if (!fake.routes.has(`GET ${PASSAGE}`))
    fake.on("GET", PASSAGE, {
      access_token: accessToken,
      expires_at: 1_900_000_000,
    });
  return createGithubServer({
    apiBase: fake.url,
    env: { GITHUB_CONNECTOR_TOKEN_URL: `${fake.url}${PASSAGE}` },
    ...options,
  });
}

/** 단추 연결이 닿는 저장소를 대역에 둔다. 설치 하나가 `octo` 계정의 저장소들을 고른 모양이다. */
export function install(fake: FakeGithub, repos: string[] = [REPO]) {
  fake.on("GET", "/user/installations", {
    total_count: 1,
    installations: [{ id: 11, account: { login: "octo" } }],
  });
  fake.on("GET", "/user/installations/11/repositories", {
    total_count: repos.length,
    repositories: repos.map((full_name) => ({
      full_name,
      private: true,
      description: "설명",
    })),
  });
}

export const issue = (number: number, title: string, extra: object = {}) => ({
  number,
  title,
  state: "open",
  body: "본문",
  labels: [],
  user: { login: "me" },
  created_at: "2026-12-10T01:00:00Z",
  updated_at: "2026-12-10T02:00:00Z",
  comments: 0,
  html_url: `https://github.com/${REPO}/issues/${number}`,
  ...extra,
});

export async function withMcp(
  server: McpServer,
  work: (client: Client) => Promise<void>,
) {
  const client = new Client({ name: "github-test", version: "1.0.0" });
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

export async function tool(
  client: Client,
  name: string,
  arguments_: Record<string, unknown> = {},
) {
  const result = await client.callTool({ name, arguments: arguments_ });
  const text = (result.content as Array<{ text: string }>)[0]?.text ?? "";
  for (const secret of [pastedToken, accessToken, MARK, upstreamText])
    expect(text).not.toContain(secret);
  return { result, body: JSON.parse(text) as Record<string, unknown> };
}

/** 도구 결과의 목록 칸을 테스트가 읽을 모양으로 본다. 값은 테스트의 기대값이 확인한다. */
export const rows = <T>(value: unknown) => value as T[];

export async function expectFailure(
  client: Client,
  code: string,
  name: string,
  arguments_: Record<string, unknown> = {},
  exhausted = false,
) {
  const { result, body } = await tool(client, name, arguments_);
  const retry = exhausted
    ? {
        reason: "retry_exhausted",
        remaining_attempts: 0,
        retry_after_seconds: 0,
      }
    : {};
  expect(body).toEqual({ error: { code, ...retry } });
  expect(result.isError).toBe(true);
}

/** 대역을 띄우고 서버의 도구를 부른 뒤 대역을 닫는다. 닫을 때 허용 목록 밖 요청이 있었으면 실패한다. */
export async function run(
  build: (fake: FakeGithub) => McpServer,
  arrange: (fake: FakeGithub) => void,
  work: (client: Client, fake: FakeGithub) => Promise<void>,
) {
  const fake = new FakeGithub();
  try {
    arrange(fake);
    await withMcp(build(fake), (client) => work(client, fake));
  } finally {
    fake.stop();
  }
}

/** 표준 오류에 쓴 글을 모은다. 진단 줄에 토큰과 주소가 없는지 볼 때 쓴다. */
export function captureStderr() {
  const written: string[] = [];
  const original = process.stderr.write;
  process.stderr.write = ((chunk: unknown) => {
    written.push(String(chunk));
    return true;
  }) as typeof process.stderr.write;
  return {
    written,
    restore: () => {
      process.stderr.write = original;
    },
  };
}
