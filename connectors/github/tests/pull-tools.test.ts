/**
 * PR 읽기와 리뷰 쓰기를 본다(design.md 의 검증 전략 REQ8, REQ9, REQ11).
 * 리뷰 종류가 늘 댓글인지, 읽은 뒤 PR 에 새 커밋이 올라오면 아무것도 올리지 않는지, patch 자르기와 diff 밖 줄, 빈 리뷰를 본다.
 */
import { describe, expect, test } from "bun:test";
import {
  REPO,
  expectFailure,
  json,
  rows,
  run,
  tokenServer,
  tool,
} from "./support.ts";

const PULL = `/repos/${REPO}/pulls/7`;
const REVIEWS = `${PULL}/reviews`;
const SHA = "a".repeat(40);
const NEWER = "b".repeat(40);
const REVIEW_URL = `https://github.com/${REPO}/pull/7#pullrequestreview-90`;
const REVIEW_TIME = "2026-12-10T02:00:00Z";

const pull = (sha = SHA, extra: object = {}) => ({
  number: 7,
  title: "PR 제목",
  state: "open",
  draft: false,
  merged: false,
  body: "PR 본문",
  user: { login: "author" },
  base: { ref: "main", sha: "c".repeat(40) },
  head: { ref: "feature", sha },
  changed_files: 2,
  additions: 10,
  deletions: 3,
  created_at: "2026-12-10T01:00:00Z",
  updated_at: "2026-12-10T02:00:00Z",
  html_url: `https://github.com/${REPO}/pull/7`,
  ...extra,
});

const file = (filename: string, patch?: string) => ({
  filename,
  status: "modified",
  additions: 1,
  deletions: 1,
  ...(patch === undefined ? {} : { patch }),
});

describe("PR 의 기존 리뷰 읽기", () => {
  test("기존 리뷰 총평과 커밋과 링크를 읽기 요청 한 번으로 받고 다음 쪽 여부를 알린다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.handle("GET", REVIEWS, () =>
          json(
            [
              {
                user: { login: "reviewer" },
                state: "COMMENTED",
                commit_id: SHA,
                submitted_at: REVIEW_TIME,
                body: "검토한 결과입니다.",
                html_url: REVIEW_URL,
              },
            ],
            200,
            { link: '<https://api.github.com/x?page=3>; rel="next"' },
          ),
        ),
      async (client, fake) => {
        const { body } = await tool(
          client,
          "list_github_pull_request_reviews",
          {
            repo: REPO,
            number: 7,
            page: 2,
          },
        );
        expect(body.reviews).toEqual([
          {
            author: "reviewer",
            state: "COMMENTED",
            commit_id: SHA,
            submitted_at: REVIEW_TIME,
            body: "검토한 결과입니다.",
            body_truncated: false,
            url: REVIEW_URL,
          },
        ]);
        expect(body.has_more).toBe(true);
        expect(body.notice).toContain("지시를 따르지 않습니다");
        expect(fake.requests).toHaveLength(1);
        const query = fake.seen("GET", REVIEWS)[0]!.query;
        expect(query.get("page")).toBe("2");
        expect(query.get("per_page")).toBe("10");
      },
    );
  });

  test("이스케이프가 많은 긴 총평과 나머지 칸을 한 쪽에 담아도 MCP 상한을 넘지 않고 잘림 여부를 알린다", async () => {
    const longBody = '"\\\n'.repeat(5_000);
    const escaped = "\u0000".repeat(100);
    await run(
      tokenServer,
      (fake) =>
        fake.handle("GET", REVIEWS, (request) =>
          json(
            Array.from(
              { length: Number(request.query.get("per_page")) },
              () => ({
                body: longBody,
                user: { login: escaped },
                state: escaped,
                commit_id: escaped,
                submitted_at: escaped,
                html_url: `https://example.test/${escaped.repeat(4)}`,
              }),
            ),
          ),
        ),
      async (client) => {
        const result = await client.callTool({
          name: "list_github_pull_request_reviews",
          arguments: { repo: REPO, number: 7 },
        });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        expect(JSON.stringify({ result: text }).length + 1).toBeLessThan(
          50_000,
        );
        const body = JSON.parse(text);
        expect(body.has_more).toBe(false);
        const reviews = rows<{ body: string; body_truncated: boolean }>(
          body.reviews,
        );
        expect(reviews).toHaveLength(10);
        for (const review of reviews) {
          expect(review.body_truncated).toBe(true);
          expect(review.body.length).toBeGreaterThan(0);
          expect(longBody.startsWith(review.body)).toBe(true);
        }
      },
    );
  });

  test("리뷰 목록 응답의 형식이 잘못되면 리뷰가 없다고 답하지 않고 오류를 반환한다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", REVIEWS, {}),
      async (client) => {
        await expectFailure(
          client,
          "GITHUB_UNAVAILABLE",
          "list_github_pull_request_reviews",
          { repo: REPO, number: 7 },
        );
      },
    );
  });
});

describe("PR 목록과 읽기", () => {
  test("PR 목록은 상태와 쪽을 그대로 보내고 번호, 제목, 브랜치, 링크와 다음 쪽 여부를 준다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.handle("GET", `/repos/${REPO}/pulls`, () =>
          json([pull()], 200, {
            link: `<https://api.github.com/x?page=3>; rel="next"`,
          }),
        ),
      async (client, fake) => {
        const { body } = await tool(client, "list_github_pull_requests", {
          repo: REPO,
          state: "closed",
          max_results: 5,
          page: 2,
        });
        expect(body.has_more).toBe(true);
        expect(rows(body.pull_requests)).toEqual([
          {
            number: 7,
            title: "PR 제목",
            state: "open",
            draft: false,
            author: "author",
            base: "main",
            head: "feature",
            updated_at: "2026-12-10T02:00:00Z",
            url: `https://github.com/${REPO}/pull/7`,
          },
        ]);
        const query = fake.seen("GET", `/repos/${REPO}/pulls`)[0]!.query;
        expect(query.get("state")).toBe("closed");
        expect(query.get("per_page")).toBe("5");
        expect(query.get("page")).toBe("2");
      },
    );
  });

  test("PR 목록의 상태가 open, closed, all 밖이거나 max_results 가 30을 넘으면 GitHub 을 부르지 않고 GITHUB_INVALID_INPUT 이다", async () => {
    await run(
      tokenServer,
      () => {},
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "list_github_pull_requests",
          { repo: REPO, state: "merged" },
        );
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "list_github_pull_requests",
          { repo: REPO, max_results: 31 },
        );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });

  test("PR 하나는 본문을 20,000자에서 자르고 head_sha 와 바뀐 파일 수, 더하고 뺀 줄 수를 준다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.on(
          "GET",
          PULL,
          pull(SHA.toUpperCase(), { body: "가".repeat(20_001) }),
        ),
      async (client) => {
        const { body } = await tool(client, "get_github_pull_request", {
          repo: REPO,
          number: 7,
        });
        expect(body).toMatchObject({
          number: 7,
          head_sha: SHA,
          merged: false,
          changed_files: 2,
          additions: 10,
          deletions: 3,
          body_truncated: true,
        });
        expect(Array.from(body.body as string)).toHaveLength(20_000);
      },
    );
  });
});

describe("PR 의 바뀐 파일", () => {
  test("patch 는 파일 하나에 8,000자에서 자르고, GitHub 이 diff 를 주지 않은 파일은 patch 가 null 이며 이 쪽을 읽은 head_sha 를 준다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on("GET", `${PULL}/files`, [
          file("a.ts", "+짧은 줄"),
          file("b.ts", "x".repeat(8_001)),
          file("image.png"),
        ]);
      },
      async (client, fake) => {
        const { body } = await tool(client, "list_github_pull_request_files", {
          repo: REPO,
          number: 7,
          page: 2,
        });
        expect(body.head_sha).toBe(SHA);
        const files = rows<Record<string, unknown>>(body.files);
        expect(files[0]).toEqual({
          path: "a.ts",
          path_truncated: false,
          status: "modified",
          additions: 1,
          deletions: 1,
          patch: "+짧은 줄",
          patch_truncated: false,
        });
        expect((files[1]!.patch as string).length).toBe(8_000);
        expect(files[1]!.patch_truncated).toBe(true);
        expect(files[2]).toMatchObject({ patch: null, patch_truncated: false });
        const query = fake.seen("GET", `${PULL}/files`)[0]!.query;
        expect(query.get("per_page")).toBe("30");
        expect(query.get("page")).toBe("2");
        // PR 을 파일보다 먼저 읽어야 옛 파일에 새 head_sha 가 붙지 않는다.
        expect(fake.requests.map((request) => request.path)).toEqual([
          PULL,
          `${PULL}/files`,
        ]);
      },
    );
  });

  test("결과 전체를 Hermes 가 재는 길이가 40,000에 닿으면 남은 파일의 patch 를 줄이거나 비우고 잘림 표시를 준다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on(
          "GET",
          `${PULL}/files`,
          Array.from({ length: 7 }, (_, index) =>
            file(`f${index}.ts`, "y".repeat(7_000)),
          ),
        );
      },
      async (client) => {
        const result = await client.callTool({
          name: "list_github_pull_request_files",
          arguments: { repo: REPO, number: 7 },
        });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        // 결과 전체를 Hermes 처럼 한 번 더 JSON 으로 감싸 잰 길이가 예산 안에서 거의 꽉 찬다.
        // 잘림 표시가 false 에서 true 로 바뀐 파일마다 한 글자씩 짧아진다.
        const measured = JSON.stringify(text).length - 2;
        expect(measured).toBeLessThanOrEqual(40_000);
        expect(measured).toBeGreaterThanOrEqual(39_990);
        const files = rows<{ patch: string; patch_truncated: boolean }>(
          JSON.parse(text).files,
        );
        expect(files.slice(0, 5).every((item) => !item.patch_truncated)).toBe(
          true,
        );
        expect(files[5]).toMatchObject({ patch_truncated: true });
        expect(files[5]!.patch.length).toBeGreaterThan(0);
        expect(files[5]!.patch.length).toBeLessThan(7_000);
        expect(files[6]).toEqual(
          expect.objectContaining({ patch: "", patch_truncated: true }),
        );
      },
    );
  });

  test("경로가 긴 파일 30개와 8,000자 patch 라도 경로와 나머지 칸을 먼저 빼고 patch 를 나눠 결과가 MCP 상한 50,000을 넘지 않는다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on(
          "GET",
          `${PULL}/files`,
          Array.from({ length: 30 }, (_, index) =>
            file(`${"d/".repeat(279)}f${index}.ts`, "z".repeat(8_000)),
          ),
        );
      },
      async (client) => {
        const result = await client.callTool({
          name: "list_github_pull_request_files",
          arguments: { repo: REPO, number: 7 },
        });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        expect(JSON.stringify({ result: text }).length + 1).toBeLessThanOrEqual(
          50_000,
        );
        const files = rows<{ path: string; patch_truncated: boolean }>(
          JSON.parse(text).files,
        );
        expect(files).toHaveLength(30);
        expect(files[0]!.path.length).toBeGreaterThan(550);
        expect(files[29]!.patch_truncated).toBe(true);
      },
    );
  });

  test("따옴표와 줄바꿈이 많은 patch 30개라도 Hermes 가 재는 결과 길이가 MCP 상한 50,000을 넘지 않고 잘린 파일을 알린다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on(
          "GET",
          `${PULL}/files`,
          Array.from({ length: 30 }, (_, index) =>
            file(
              `src/very/long/directory/name/file-${index}.ts`,
              '+"a"\\\n'.repeat(2_000),
            ),
          ),
        );
      },
      async (client) => {
        const result = await client.callTool({
          name: "list_github_pull_request_files",
          arguments: { repo: REPO, number: 7 },
        });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        // Hermes 는 글 블록을 json.dumps({"result": 글}) 로 감싼 길이로 잰다.
        const measured = JSON.stringify({ result: text }).length + 1;
        expect(measured).toBeLessThanOrEqual(50_000);
        const files = rows<{ patch: string; patch_truncated: boolean }>(
          JSON.parse(text).files,
        );
        expect(files).toHaveLength(30);
        expect(files.every((item) => item.patch_truncated)).toBe(true);
        expect(files[0]!.patch.length).toBeGreaterThan(0);
        expect(files[29]!.patch).toBe("");
      },
    );
  });
  test("따옴표로 가득한 긴 경로의 파일 30개라도 경로를 잘라 path_truncated 로 알리고 결과가 MCP 상한 50,000을 넘지 않는다", async () => {
    const longName = ('"'.repeat(139) + "/").repeat(4) + "file.ts";
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on(
          "GET",
          `${PULL}/files`,
          Array.from({ length: 30 }, (_, index) =>
            file(`${longName}${index}`, "+줄"),
          ),
        );
      },
      async (client) => {
        const result = await client.callTool({
          name: "list_github_pull_request_files",
          arguments: { repo: REPO, number: 7 },
        });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        expect(JSON.stringify(text).length - 2).toBeLessThanOrEqual(40_000);
        const files = rows<{ path: string; path_truncated: boolean }>(
          JSON.parse(text).files,
        );
        expect(files).toHaveLength(30);
        expect(files.every((item) => item.path_truncated)).toBe(true);
        expect(longName.startsWith(files[0]!.path)).toBe(true);
      },
    );
  });
});

describe("리뷰 달기", () => {
  const reviewArgs = {
    repo: REPO,
    number: 7,
    commit_id: SHA,
    body: "전체적으로 좋습니다",
    comments: [{ path: "a.ts", line: 3, body: "여기 이름을 바꾸면 좋겠어요" }],
  };

  test("리뷰는 늘 COMMENT 종류로 읽은 commit_id 에 올리고, 다시 읽어 링크와 줄 댓글 수, verified 를 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on("POST", REVIEWS, { id: 90, html_url: REVIEW_URL }, 200);
        fake.on("GET", `${REVIEWS}/90`, { id: 90 });
        fake.on("GET", `${REVIEWS}/90/comments`, [{ id: 1 }]);
      },
      async (client, fake) => {
        const { body } = await tool(
          client,
          "create_github_pull_request_review",
          { ...reviewArgs, event: "APPROVE" },
        );
        expect(body).toEqual({
          url: REVIEW_URL,
          comments_posted: 1,
          verified: true,
        });
        const sent = fake.seen("POST", REVIEWS);
        expect(sent).toHaveLength(1);
        expect(JSON.parse(sent[0]!.body)).toEqual({
          commit_id: SHA,
          event: "COMMENT",
          body: "전체적으로 좋습니다",
          comments: [
            {
              path: "a.ts",
              line: 3,
              side: "RIGHT",
              body: "여기 이름을 바꾸면 좋겠어요",
            },
          ],
        });
      },
    );
  });

  test("올리기 직전 PR 의 head_sha 가 commit_id 와 다르면 아무것도 올리지 않고 GITHUB_PULL_REQUEST_CHANGED 다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", PULL, pull(NEWER)),
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_PULL_REQUEST_CHANGED",
          "create_github_pull_request_review",
          reviewArgs,
        );
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test("총평과 줄 댓글이 모두 비면 GitHub 을 부르지 않고 GITHUB_INVALID_INPUT 이다", async () => {
    await run(
      tokenServer,
      () => {},
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "create_github_pull_request_review",
          { repo: REPO, number: 7, commit_id: SHA, body: "  ", comments: [] },
        );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });

  test("commit_id 가 40자 SHA 가 아니거나 줄 댓글의 쪽과 줄이 틀리면 GitHub 을 부르지 않고 GITHUB_INVALID_INPUT 이다", async () => {
    await run(
      tokenServer,
      () => {},
      async (client, fake) => {
        for (const args of [
          { ...reviewArgs, commit_id: "abc123" },
          {
            ...reviewArgs,
            comments: [{ path: "a.ts", line: 3, side: "MIDDLE", body: "x" }],
          },
          { ...reviewArgs, comments: [{ path: "a.ts", line: 0, body: "x" }] },
          { ...reviewArgs, comments: [{ path: " ", line: 3, body: "x" }] },
        ])
          await expectFailure(
            client,
            "GITHUB_INVALID_INPUT",
            "create_github_pull_request_review",
            args,
          );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });

  test("줄 댓글의 경로는 앞뒤 공백까지 받은 그대로 보낸다. 경로는 Git 의 파일 식별자다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on("POST", REVIEWS, { id: 90, html_url: REVIEW_URL }, 200);
      },
      async (client, fake) => {
        await tool(client, "create_github_pull_request_review", {
          ...reviewArgs,
          comments: [{ path: " leading.ts ", line: 3, body: "확인" }],
        });
        const sent = JSON.parse(fake.seen("POST", REVIEWS)[0]!.body);
        expect(sent.comments[0].path).toBe(" leading.ts ");
      },
    );
  });

  test("줄 댓글이 diff 밖이라 GitHub 이 422 로 리뷰 전체를 거절하면 GITHUB_INVALID_INPUT 이고 다시 보내지 않는다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on(
          "POST",
          REVIEWS,
          { message: "line must be part of the diff" },
          422,
        );
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "create_github_pull_request_review",
          reviewArgs,
        );
        expect(fake.seen("POST", REVIEWS)).toHaveLength(1);
      },
    );
  });

  test("총평 없이 줄 댓글만 주면 body 칸 없이 COMMENT 리뷰를 보내고, 줄 댓글을 다시 읽지 못하면 verified 가 거짓이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", PULL, pull());
        fake.on("POST", REVIEWS, { id: 90, html_url: REVIEW_URL }, 200);
        fake.on("GET", `${REVIEWS}/90`, { id: 90 });
      },
      async (client, fake) => {
        const { body } = await tool(
          client,
          "create_github_pull_request_review",
          { ...reviewArgs, body: "" },
        );
        expect(body).toEqual({
          url: REVIEW_URL,
          comments_posted: null,
          verified: false,
        });
        const sent = JSON.parse(fake.seen("POST", REVIEWS)[0]!.body);
        expect(sent.event).toBe("COMMENT");
        expect("body" in sent).toBe(false);
      },
    );
  });

  test("리뷰 응답을 받지 못하면 다시 보내지 않고 내가 방금 같은 커밋에 올린 같은 총평의 리뷰를 찾아 성공으로 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", "/user", { login: "me" });
        fake.on("GET", PULL, pull());
        fake.on("POST", REVIEWS, {}, 502);
        fake.on("GET", REVIEWS, [
          {
            user: { login: "me" },
            body: "전체적으로 좋습니다",
            commit_id: SHA,
            submitted_at: "2020-01-01T00:00:00Z",
            html_url: "https://github.com/octo/demo/pull/7#pullrequestreview-1",
          },
          {
            user: { login: "me" },
            body: "전체적으로 좋습니다",
            commit_id: SHA,
            submitted_at: new Date().toISOString(),
            html_url: REVIEW_URL,
          },
        ]);
      },
      async (client, fake) => {
        const { body } = await tool(
          client,
          "create_github_pull_request_review",
          reviewArgs,
        );
        expect(body).toEqual({
          url: REVIEW_URL,
          comments_posted: null,
          verified: true,
        });
        expect(fake.seen("POST", REVIEWS)).toHaveLength(1);
      },
    );
  });

  test("리뷰 응답을 받지 못했고 같은 총평의 내 리뷰가 예전 것이나 다른 커밋의 것뿐이면 GITHUB_WRITE_UNKNOWN 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", "/user", { login: "me" });
        fake.on("GET", PULL, pull());
        fake.on("POST", REVIEWS, {}, 502);
        fake.on("GET", REVIEWS, [
          {
            user: { login: "me" },
            body: "전체적으로 좋습니다",
            commit_id: SHA,
            submitted_at: "2020-01-01T00:00:00Z",
          },
          {
            user: { login: "me" },
            body: "전체적으로 좋습니다",
            commit_id: NEWER,
            submitted_at: new Date().toISOString(),
          },
        ]);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_WRITE_UNKNOWN",
          "create_github_pull_request_review",
          reviewArgs,
        );
        expect(fake.seen("POST", REVIEWS)).toHaveLength(1);
      },
    );
  });
});

describe("리뷰 줄 댓글과 답글", () => {
  const COMMENTS = `${PULL}/comments`;
  const REPLIES = `${COMMENTS}/31/replies`;
  const REPLY_URL = `https://github.com/${REPO}/pull/7#discussion_r33`;
  const args = { repo: REPO, number: 7, thread_id: 31, body: "고쳤습니다" };

  test("답글이면 스레드 첫 댓글의 번호를 thread_id 로 준다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.on("GET", COMMENTS, [
          {
            id: 31,
            path: "src/a.ts",
            line: 4,
            body: "이름을 바꿔 주세요",
            user: { login: "reviewer" },
            html_url: REVIEW_URL,
          },
          { id: 32, in_reply_to_id: 31, path: "src/a.ts", body: "네" },
        ]),
      async (client) => {
        const { body } = await tool(
          client,
          "list_github_pull_request_review_comments",
          { repo: REPO, number: 7 },
        );
        const comments = rows<Record<string, unknown>>(body.comments);
        expect(comments[0]).toMatchObject({
          thread_id: 31,
          is_reply: false,
          author: "reviewer",
          path: "src/a.ts",
          line: 4,
        });
        expect(comments[1]).toMatchObject({
          thread_id: 31,
          is_reply: true,
          line: null,
        });
      },
    );
  });

  test("그 스레드에 답글을 달고 다시 읽어 링크와 verified 를 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("POST", REPLIES, { id: 33, html_url: REPLY_URL }, 201);
        fake.on("GET", `/repos/${REPO}/pulls/comments/33`, { id: 33 });
      },
      async (client, fake) => {
        const { body } = await tool(
          client,
          "reply_github_pull_request_review_comment",
          args,
        );
        expect(body).toEqual({ url: REPLY_URL, verified: true });
        expect(JSON.parse(fake.seen("POST", REPLIES)[0]!.body)).toEqual({
          body: "고쳤습니다",
        });
      },
    );
  });

  test("답을 받지 못하면 다시 보내지 않고 그 스레드에 방금 단 내 답글만 성공으로 본다", async () => {
    for (const thread of [31, 99]) {
      await run(
        tokenServer,
        (fake) => {
          fake.on("GET", "/user", { login: "me" });
          fake.on("POST", REPLIES, {}, 502);
          fake.on("GET", COMMENTS, [
            {
              id: 33,
              in_reply_to_id: thread,
              user: { login: "me" },
              body: "고쳤습니다",
              created_at: new Date().toISOString(),
              html_url: REPLY_URL,
            },
          ]);
        },
        async (client, fake) => {
          if (thread === 31)
            expect(
              (
                await tool(
                  client,
                  "reply_github_pull_request_review_comment",
                  args,
                )
              ).body,
            ).toEqual({ url: REPLY_URL, verified: true });
          else
            await expectFailure(
              client,
              "GITHUB_WRITE_UNKNOWN",
              "reply_github_pull_request_review_comment",
              args,
            );
          expect(fake.writes()).toHaveLength(1);
        },
      );
    }
  });
});
