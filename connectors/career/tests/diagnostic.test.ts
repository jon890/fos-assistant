// 도구가 실패하면 모델에게는 선언된 코드만 가고, 표준 오류에는 도구 이름과 단계, 상태, 예외 종류를 담은
// career_diagnostic 한 줄이 남는지 본다. 줄의 값은 대시보드 plugin 의 connector_child_log 가 받는 낱말 모양이어야 한다.
import { afterEach, beforeEach, expect, test } from "bun:test";
import manifest from "../assistant.json";
import { logStartFailure, type FetchLike } from "../src/errors.ts";
import { GithubProfileRepo } from "../src/github.ts";
import { channelToken } from "../src/github-token.ts";
import { CareerTools } from "../src/tools.ts";

const SECRET = "sample-private-body";
const githubToken = "g".repeat(40);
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
    .filter((line) => line.includes("career_diagnostic"));
  for (const line of lines) {
    expect(line).not.toContain(SECRET);
    expect(line).not.toContain(githubToken);
    const entry = JSON.parse(line).career_diagnostic as Record<string, unknown>;
    for (const [key, value] of Object.entries(entry)) {
      expect(key).toMatch(WORD);
      if (value !== null) expect(value as string).toMatch(WORD);
    }
  }
  return lines.map((line) => JSON.parse(line).career_diagnostic);
}

const parse = (result: { content: [{ text: string }] }) =>
  JSON.parse(result.content[0].text);

function github(fetchImpl: FetchLike) {
  return new GithubProfileRepo({ token: githubToken }, fetchImpl);
}

test("CAREER_INTERNAL 과 CAREER_UNKNOWN_TOOL 은 assistant.json 의 errors 에 선언돼 있다", () => {
  expect(manifest.errors.CAREER_INTERNAL).toBe("unavailable");
  expect(manifest.errors.CAREER_UNKNOWN_TOOL).toBe("invalid_input");
});

test("모르는 예외는 CAREER_INTERNAL 로 접고 도구 이름과 예외 종류만 남긴다", async () => {
  const broken = {
    read: async () => {
      throw new TypeError(SECRET);
    },
  } as unknown as GithubProfileRepo;
  const result = await new CareerTools(broken).call("get_github_profile", {});
  expect(result.isError).toBe(true);
  expect(parse(result).error.code).toBe("CAREER_INTERNAL");
  expect(diagnostics()).toEqual([
    { tool: "get_github_profile", stage: "unknown", error_class: "typeerror" },
  ]);
});

test("GitHub 의 5xx 는 github 단계와 상태를 남긴다", async () => {
  const tools = new CareerTools(
    github(async () => new Response(SECRET, { status: 502 })),
  );
  const result = await tools.call("get_github_profile", {});
  expect(parse(result).error).toMatchObject({
    code: "CAREER_GITHUB_UNAVAILABLE",
    reason: "retry_exhausted",
    remaining_attempts: 0,
    retry_after_seconds: 0,
  });
  expect(diagnostics()).toEqual([
    {
      tool: "get_github_profile",
      code: "career_github_unavailable",
      stage: "github",
      status: "502",
    },
  ]);
});

test("GitHub 에 닿지 못하면 transport 까닭과 예외 종류를 남긴다", async () => {
  const tools = new CareerTools(
    github(async () => {
      throw new TypeError(SECRET);
    }),
  );
  await tools.call("get_github_profile", {});
  expect(diagnostics()).toEqual([
    {
      tool: "get_github_profile",
      code: "career_github_unavailable",
      stage: "github",
      reason: "transport",
      error_class: "typeerror",
    },
  ]);
});

test("토큰 통로의 503 은 token_channel 단계와 상태를 남긴다", async () => {
  const repo = new GithubProfileRepo(
    {
      token: channelToken(
        "https://example.test/token",
        async () => new Response(SECRET, { status: 503 }),
      ),
    },
    async () => {
      throw new Error("GitHub 까지 가면 안 된다");
    },
  );
  const result = await new CareerTools(repo).call("get_github_profile", {});
  expect(parse(result).error).toMatchObject({
    code: "CAREER_GITHUB_UNAVAILABLE",
    reason: "retry_exhausted",
    remaining_attempts: 0,
    retry_after_seconds: 0,
  });
  expect(diagnostics()).toEqual([
    {
      tool: "get_github_profile",
      code: "career_github_unavailable",
      stage: "token_channel",
      status: "503",
    },
  ]);
});

test("모르는 서버 시작 실패는 고정 코드 줄 뒤에 start 단계와 예외 종류를 남긴다", () => {
  logStartFailure(new TypeError(SECRET));
  expect(written[0]).toBe("CAREER_MCP_START_FAILED\n");
  expect(diagnostics()).toEqual([
    { tool: "server", stage: "start", error_class: "typeerror" },
  ]);
});

test("GitHub 응답 모양이 다르면 CAREER_INVALID_RESPONSE 와 schema 까닭을 남긴다", async () => {
  const tools = new CareerTools(
    github(async () => Response.json({ unexpected: SECRET })),
  );
  const result = await tools.call("get_github_profile", {});
  expect(parse(result).error.code).toBe("CAREER_INVALID_RESPONSE");
  expect(diagnostics()).toEqual([
    {
      tool: "get_github_profile",
      code: "career_invalid_response",
      stage: "github",
      reason: "schema",
    },
  ]);
});

test("branch 를 옮긴 응답을 잃고 다시 읽지도 못하면 github_recheck 단계와 unreadable 을 남긴다", async () => {
  const gh = "https://api.github.com/repos/octo-example/octo-example";
  const head = "a".repeat(40);
  let moved = false;
  const tools = new CareerTools(
    github(async (input, init) => {
      if (String(input) === "https://api.github.com/user")
        return Response.json({ login: "octo-example" });
      const key = `${init?.method ?? "GET"} ${String(input).slice(gh.length)}`;
      if (key === "GET ") return Response.json({ default_branch: "main" });
      if (key === "GET /git/ref/heads/main")
        return moved
          ? new Response(SECRET, { status: 503 })
          : Response.json({ object: { sha: head } });
      if (key === `GET /git/commits/${head}`)
        return Response.json({ tree: { sha: "base-tree-sha" } });
      if (key === "POST /git/blobs")
        return Response.json({ sha: "blob-sha" }, { status: 201 });
      if (key === "POST /git/trees")
        return Response.json({ sha: "new-tree-sha" }, { status: 201 });
      if (key === "POST /git/commits")
        return Response.json({ sha: "new-commit-sha" }, { status: 201 });
      if (key === "PATCH /git/refs/heads/main") {
        moved = true;
        throw new Error(SECRET);
      }
      throw new Error(`unexpected ${key}`);
    }),
  );
  const result = await tools.call("update_github_profile", {
    readme: "# 프로필\n",
    expectedBranch: "main",
    expectedHead: head,
  });
  expect(parse(result).error.code).toBe("CAREER_GITHUB_PUBLISH_UNKNOWN");
  expect(diagnostics()).toEqual([
    {
      tool: "update_github_profile",
      code: "career_github_publish_unknown",
      stage: "github_recheck",
      reason: "unreadable",
    },
  ]);
});
