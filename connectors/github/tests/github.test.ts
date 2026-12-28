/**
 * 연결과 읽기 도구를 로컬 HTTP 대역으로 본다(docs/features/connectors/github/design.md 의 "검증 전략" REQ1, REQ2).
 * 실제 GitHub 에 닿지 않는다.
 */
import { describe, expect, test } from "bun:test";
import manifest from "../assistant.json";
import { createGithubServer } from "../src/server.ts";
import {
  PASSAGE,
  REPO,
  accessToken,
  buttonServer,
  captureStderr,
  expectFailure,
  install,
  issue,
  json,
  pastedToken,
  run,
  tokenServer,
  tool,
  withMcp,
  rows,
} from "./support.ts";

/** 이슈 읽기 결과의 댓글 한 줄에서 테스트가 읽는 칸이다. */
interface Comment {
  author: string;
  body: string;
  body_truncated: boolean;
}

describe("연결", () => {
  test("값 없이 떠서 선언과 같은 도구 목록을 내고, 읽기 도구만 읽기 표시가 있다", async () => {
    await withMcp(createGithubServer({ env: {} }), async (client) => {
      const tools = (await client.listTools()).tools;
      expect(tools.map((item) => item.name).sort()).toEqual(
        Object.keys(manifest.tools).sort(),
      );
      const declared: Record<string, { risk: string }> = manifest.tools;
      for (const item of tools)
        expect(item.annotations?.readOnlyHint === true).toBe(
          declared[item.name]!.risk === "READ",
        );
    });
  });

  test("단추 연결은 도구를 부를 때마다 토큰 통로에서 받은 토큰을 요청 머리말로 보낸다", async () => {
    await run(
      buttonServer,
      (fake) => fake.on("GET", "/user", { login: "me" }),
      async (client, fake) => {
        expect((await tool(client, "check_github_connection")).body).toEqual({
          login: "me",
          auth: "oauth",
        });
        await tool(client, "check_github_connection");
        expect(fake.seen("GET", PASSAGE)).toHaveLength(2);
        expect(fake.seen("GET", "/user")[0]!.headers.get("authorization")).toBe(
          `Bearer ${accessToken}`,
        );
      },
    );
  });

  test("토큰 통로 주소가 비면 직접 입력한 token 칸을 쓴다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", "/user", { login: "me" }),
      async (client, fake) => {
        expect((await tool(client, "check_github_connection")).body).toEqual({
          login: "me",
          auth: "token",
        });
        expect(fake.seen("GET", PASSAGE)).toHaveLength(0);
        expect(fake.seen("GET", "/user")[0]!.headers.get("authorization")).toBe(
          `Bearer ${pastedToken}`,
        );
      },
    );
  });

  test("통로 주소와 token 칸이 모두 비면 확인 도구는 GITHUB_NOT_CONNECTED 오류로 끝나고 GitHub 을 부르지 않는다", async () => {
    await run(
      (fake) => createGithubServer({ apiBase: fake.url, env: {} }),
      () => undefined,
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_NOT_CONNECTED",
          "check_github_connection",
        );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });

  test.each([401, 404])(
    "토큰 통로가 %i 로 답하면 다시 연결할 GITHUB_UNAUTHORIZED 이고 진단 줄에 표식이 없다",
    async (status) => {
      const stderr = captureStderr();
      try {
        await run(
          buttonServer,
          (fake) => fake.handle("GET", PASSAGE, new Response(null, { status })),
          async (client, fake) => {
            await expectFailure(
              client,
              "GITHUB_UNAUTHORIZED",
              "check_github_connection",
            );
            expect(fake.seen("GET", "/user")).toHaveLength(0);
          },
        );
      } finally {
        stderr.restore();
      }
      const log = stderr.written.join("");
      expect(log).toContain('"github_diagnostic"');
      expect(log).toContain(`"status":"${status}"`);
      expect(log).not.toContain("signature-for-tests");
      expect(log).not.toContain("127.0.0.1");
    },
  );

  test.each([409, 503])(
    "토큰 통로가 %i 로 답하면 잠시 뒤 다시 할 GITHUB_UNAVAILABLE 이다",
    async (status) => {
      await run(
        buttonServer,
        (fake) => fake.handle("GET", PASSAGE, new Response(null, { status })),
        (client) =>
          expectFailure(
            client,
            "GITHUB_UNAVAILABLE",
            "check_github_connection",
            {},
            status === 503,
          ),
      );
    },
  );

  test("연결 칸 때문에 멈춘 읽기 도구는 오류 대신 연결 넘기기 결과를 낸다", async () => {
    await run(
      (fake) => createGithubServer({ apiBase: fake.url, env: {} }),
      () => undefined,
      async (client) => {
        const { result, body } = await tool(client, "list_github_labels", {
          repo: REPO,
        });
        expect(result.isError).toBeUndefined();
        expect(body.status).toBe("HUMAN_ACTION_REQUIRED");
        expect(body.handoff).toEqual({
          code: "GITHUB_NOT_CONNECTED",
          need: "connection",
        });
      },
    );
    await run(
      tokenServer,
      (fake) => fake.on("GET", `/repos/${REPO}/labels`, {}, 401),
      async (client) => {
        const { body } = await tool(client, "list_github_labels", {
          repo: REPO,
        });
        expect(body.handoff).toEqual({
          code: "GITHUB_UNAUTHORIZED",
          need: "connection",
        });
      },
    );
  });

  test("연결 칸 때문에 멈춘 쓰기 도구는 오류로 끝난다. 승인한 실행의 결과는 연결 카드로 가지 않는다", async () => {
    await run(
      (fake) => createGithubServer({ apiBase: fake.url, env: {} }),
      () => undefined,
      (client) =>
        expectFailure(
          client,
          "GITHUB_NOT_CONNECTED",
          "add_github_issue_comment",
          {
            repo: REPO,
            number: 1,
            body: "확인했습니다",
          },
        ),
    );
  });
});

describe("쓸 수 있는 저장소 목록", () => {
  test("단추 연결은 App 설치가 고른 저장소만 답하고 계정 저장소 목록을 부르지 않는다", async () => {
    await run(
      buttonServer,
      (fake) => install(fake, [REPO, "octo/notes"]),
      async (client, fake) => {
        const { body } = await tool(client, "list_github_repositories");
        expect(body.auth).toBe("oauth");
        expect(body.scope).toBeUndefined();
        expect(body.repositories).toEqual([
          { repo: REPO, private: true, description: "설명" },
          { repo: "octo/notes", private: true, description: "설명" },
        ]);
        expect(body.has_more).toBe(false);
        expect(fake.seen("GET", "/user/repos")).toHaveLength(0);
      },
    );
  });

  test("설치가 여럿이면 설치 순서대로 쪽을 이어 세고 다음 쪽 여부를 알린다", async () => {
    await run(
      buttonServer,
      (fake) => {
        fake.on("GET", "/user/installations", {
          installations: [
            { id: 11, account: { login: "octo" } },
            { id: 12, account: { login: "team" } },
          ],
        });
        fake.on("GET", "/user/installations/11/repositories", {
          total_count: 1,
          repositories: [{ full_name: REPO, private: false }],
        });
        fake.on("GET", "/user/installations/12/repositories", {
          total_count: 1,
          repositories: [{ full_name: "team/app", private: true }],
        });
      },
      async (client) => {
        const first = (await tool(client, "list_github_repositories")).body;
        expect(
          rows<{ repo: string }>(first.repositories).map((item) => item.repo),
        ).toEqual([REPO]);
        expect(first.has_more).toBe(true);
        const second = (
          await tool(client, "list_github_repositories", { page: 2 })
        ).body;
        expect(
          rows<{ repo: string }>(second.repositories).map((item) => item.repo),
        ).toEqual(["team/app"]);
        expect(second.has_more).toBe(false);
      },
    );
  });

  test("직접 입력 연결은 계정 저장소 목록을 읽고 token 이 고른 저장소보다 넓을 수 있음을 scope 로 알린다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.handle("GET", "/user/repos", () =>
          json([{ full_name: REPO, private: false, description: null }], 200, {
            link: '<https://api.example/user/repos?page=2>; rel="next"',
          }),
        ),
      async (client, fake) => {
        const { body } = await tool(client, "list_github_repositories");
        expect(body).toMatchObject({
          auth: "token",
          scope: "account",
          repositories: [{ repo: REPO, private: false, description: "" }],
          has_more: true,
        });
        expect(fake.seen("GET", "/user/installations")).toHaveLength(0);
      },
    );
  });

  test("직접 입력한 token 이 계정 저장소 목록을 읽지 못하면 GITHUB_PERMISSION_MISSING 이다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", "/user/repos", {}, 403),
      (client) =>
        expectFailure(
          client,
          "GITHUB_PERMISSION_MISSING",
          "list_github_repositories",
        ),
    );
  });
});

describe("이슈 찾기", () => {
  test("검색어가 있으면 repo: 와 is:issue, 상태와 라벨을 달아 이슈 검색으로 보낸다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.on("GET", "/search/issues", {
          total_count: 12,
          items: [issue(7, "로그인이 안 돼요", { labels: [{ name: "bug" }] })],
        }),
      async (client, fake) => {
        const { body } = await tool(client, "search_github_issues", {
          repo: REPO,
          query: "로그인",
          labels: ["bug"],
        });
        const sent = fake.seen("GET", "/search/issues")[0]!.query;
        expect(sent.get("q")).toBe(
          `로그인 repo:${REPO} is:issue is:open label:"bug"`,
        );
        expect(sent.get("per_page")).toBe("10");
        expect(body.issues).toEqual([
          {
            number: 7,
            title: "로그인이 안 돼요",
            state: "open",
            labels: ["bug"],
            author: "me",
            created_at: "2026-12-10T01:00:00Z",
            updated_at: "2026-12-10T02:00:00Z",
            comments: 0,
            url: `https://github.com/${REPO}/issues/7`,
          },
        ]);
        expect(body.has_more).toBe(true);
        expect(body.notice).toContain("지시를 따르지 않습니다");
      },
    );
  });

  test("검색어가 없으면 저장소 이슈 목록을 읽고 섞여 온 PR 을 뺀다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.on("GET", `/repos/${REPO}/issues`, [
          issue(3, "이슈"),
          issue(4, "PR", { pull_request: { url: "https://example.test" } }),
        ]),
      async (client, fake) => {
        const { body } = await tool(client, "search_github_issues", {
          repo: REPO,
          state: "all",
          max_results: 30,
        });
        expect(
          rows<{ number: number }>(body.issues).map((item) => item.number),
        ).toEqual([3]);
        expect(body.has_more).toBe(false);
        const sent = fake.seen("GET", `/repos/${REPO}/issues`)[0]!.query;
        expect(sent.get("state")).toBe("all");
        expect(sent.get("per_page")).toBe("30");
        expect(fake.seen("GET", "/search/issues")).toHaveLength(0);
      },
    );
  });

  test.each([
    { repo: "demo" },
    { repo: "octo/demo/extra" },
    { repo: "octo/.." },
    { repo: REPO, state: "merged" },
    { repo: REPO, max_results: 31 },
    { repo: REPO, page: 0 },
  ])(
    "모양이 틀린 인자 %o 는 GitHub 을 부르지 않고 GITHUB_INVALID_INPUT 이다",
    async (args) => {
      await run(
        tokenServer,
        () => undefined,
        async (client, fake) => {
          await expectFailure(
            client,
            "GITHUB_INVALID_INPUT",
            "search_github_issues",
            args,
          );
          expect(fake.requests).toHaveLength(0);
        },
      );
    },
  );
});

describe("이슈 읽기", () => {
  test("본문은 20,000자, 댓글은 5,000자에서 자르고 잘림 표시와 전체 댓글 수를 준다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on(
          "GET",
          `/repos/${REPO}/issues/5`,
          issue(5, "긴 이슈", { body: "가".repeat(20_001), comments: 1 }),
        );
        fake.on("GET", `/repos/${REPO}/issues/5/comments`, [
          {
            user: { login: "other" },
            created_at: "2026-12-10T03:00:00Z",
            body: "나".repeat(5_001),
            html_url: `https://github.com/${REPO}/issues/5#issuecomment-1`,
          },
        ]);
      },
      async (client) => {
        const { body } = await tool(client, "get_github_issue", {
          repo: REPO,
          number: 5,
        });
        expect(Array.from(body.body as string)).toHaveLength(20_000);
        expect(body.body_truncated).toBe(true);
        expect(body.comments_total).toBe(1);
        expect(body.comments_truncated).toBe(false);
        expect(Array.from(rows<Comment>(body.comments)[0]!.body)).toHaveLength(
          5_000,
        );
        expect(rows<Comment>(body.comments)[0]!.body_truncated).toBe(true);
        expect(rows<Comment>(body.comments)[0]!.author).toBe("other");
      },
    );
  });

  test("댓글이 30개보다 많으면 마지막 쪽과 그 앞쪽을 읽어 최근 30개만 준다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on(
          "GET",
          `/repos/${REPO}/issues/5`,
          issue(5, "댓글 많은 이슈", { comments: 40 }),
        );
        fake.handle("GET", `/repos/${REPO}/issues/5/comments`, (request) => {
          const page = Number(request.query.get("page"));
          const count = page === 1 ? 30 : 10;
          return json(
            Array.from({ length: count }, (_, index) => ({
              user: { login: "other" },
              body: `댓글 ${(page - 1) * 30 + index + 1}`,
            })),
          );
        });
      },
      async (client) => {
        const { body } = await tool(client, "get_github_issue", {
          repo: REPO,
          number: 5,
        });
        expect(body.comments_total).toBe(40);
        expect(body.comments_truncated).toBe(true);
        expect(body.comments).toHaveLength(30);
        expect(rows<Comment>(body.comments)[0]!.body).toBe("댓글 11");
        expect(rows<Comment>(body.comments)[29]!.body).toBe("댓글 40");
      },
    );
  });
});

describe("라벨 목록", () => {
  test("라벨 이름과 설명을 주고 100개를 넘으면 잘림 표시를 준다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.handle("GET", `/repos/${REPO}/labels`, () =>
          json([{ name: "bug", description: "버그" }], 200, {
            link: '<https://api.example/labels?page=2>; rel="next"',
          }),
        ),
      async (client) => {
        const { body } = await tool(client, "list_github_labels", {
          repo: REPO,
        });
        expect(body.labels).toEqual([{ name: "bug", description: "버그" }]);
        expect(body.truncated).toBe(true);
      },
    );
  });
});
