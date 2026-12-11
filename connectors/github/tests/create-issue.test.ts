/**
 * 이슈 등록의 순서를 본다(design.md 의 "이슈 등록의 순서", "같은 제목 찾기", 검증 전략 REQ3, REQ4).
 * 같은 제목의 열린 이슈가 있으면 만들지 않고, 등록한 뒤 다시 조회하며, 답을 받지 못해도 이슈를 두 번 만들지 않는다.
 */
import { describe, expect, test } from "bun:test";
import {
  type FakeGithub,
  REPO,
  expectFailure,
  issue,
  json,
  run,
  tokenServer,
  tool,
} from "./support.ts";

const ISSUES = `/repos/${REPO}/issues`;
const args = { repo: REPO, title: "로그인이 안 돼요", body: "재현 순서" };

/** 같은 제목이 없는 저장소다. 내 최근 이슈와 제목 검색이 모두 빈 결과다. */
function emptyRepo(fake: FakeGithub) {
  fake.on("GET", "/user", { login: "me" });
  fake.on("GET", ISSUES, []);
  fake.on("GET", "/search/issues", { total_count: 0, items: [] });
}

describe("이슈 등록", () => {
  test("같은 제목이 없으면 인자 그대로 등록하고 돌아온 번호로 다시 조회해 링크를 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("GET", `/repos/${REPO}/labels`, [{ name: "Bug" }]);
        fake.on("POST", ISSUES, issue(21, args.title), 201);
        fake.on(
          "GET",
          `${ISSUES}/21`,
          issue(21, args.title, { labels: [{ name: "Bug" }] }),
        );
      },
      async (client, fake) => {
        const { body } = await tool(client, "create_github_issue", {
          ...args,
          labels: ["bug"],
        });
        expect(body).toEqual({
          created: true,
          verified: true,
          issue: {
            number: 21,
            title: args.title,
            url: `https://github.com/${REPO}/issues/21`,
            labels: ["Bug"],
          },
        });
        const posts = fake.seen("POST", ISSUES);
        expect(posts).toHaveLength(1);
        // 라벨은 저장소의 표기로 바꿔 보낸다.
        expect(JSON.parse(posts[0]!.body)).toEqual({
          title: args.title,
          body: args.body,
          labels: ["Bug"],
        });
        expect(fake.seen("GET", `${ISSUES}/21`)).toHaveLength(1);
        const mine = fake.seen("GET", ISSUES)[0]!.query;
        expect(mine.get("creator")).toBe("me");
        expect(mine.get("state")).toBe("open");
        expect(fake.seen("GET", "/search/issues")[0]!.query.get("q")).toBe(
          `"${args.title}" repo:${REPO} is:issue is:open in:title`,
        );
      },
    );
  });

  test("등록했지만 다시 조회하지 못하면 verified 가 거짓이고 등록 응답의 번호와 링크를 준다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("POST", ISSUES, issue(21, args.title), 201);
        fake.on("GET", `${ISSUES}/21`, {}, 502);
      },
      async (client) => {
        const { body } = await tool(client, "create_github_issue", args);
        expect(body).toMatchObject({
          created: true,
          verified: false,
          issue: { number: 21, url: `https://github.com/${REPO}/issues/21` },
        });
      },
    );
  });

  test("다시 조회한 이슈에 요청한 라벨이 없으면 실제 라벨과 labels_dropped 를 준다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("GET", `/repos/${REPO}/labels`, [{ name: "bug" }]);
        fake.on("POST", ISSUES, issue(21, args.title), 201);
        fake.on("GET", `${ISSUES}/21`, issue(21, args.title));
      },
      async (client) => {
        const { body } = await tool(client, "create_github_issue", {
          ...args,
          labels: ["bug"],
        });
        expect(body.issue).toMatchObject({ labels: [] });
        expect(body.labels_dropped).toBe(true);
      },
    );
  });

  test.each([
    ["내 최근 이슈에 공백과 대소문자만 다른 제목이 있다", "mine"],
    ["남이 올린 같은 제목의 이슈가 검색에 있다", "search"],
  ])(
    "%s. 등록 요청을 보내지 않고 그 이슈를 정상 결과로 답한다",
    async (_name, where) => {
      const existing = issue(9, "  Fix   LOGIN bug ", {
        user: { login: "other" },
      });
      await run(
        tokenServer,
        (fake) => {
          emptyRepo(fake);
          if (where === "mine") fake.on("GET", ISSUES, [existing]);
          else
            fake.on("GET", "/search/issues", {
              total_count: 1,
              items: [existing],
            });
        },
        async (client, fake) => {
          const { result, body } = await tool(client, "create_github_issue", {
            ...args,
            title: "fix login  BUG",
          });
          expect(result.isError).toBeUndefined();
          expect(body).toEqual({
            created: false,
            existing: {
              number: 9,
              title: "  Fix   LOGIN bug ",
              url: `https://github.com/${REPO}/issues/9`,
              author: "other",
              created_at: "2026-12-10T01:00:00Z",
            },
          });
          expect(fake.writes()).toHaveLength(0);
        },
      );
    },
  );

  test("같은 제목이라도 닫힌 이슈와 PR, 제목이 일부만 같은 이슈는 등록을 막지 않는다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("GET", "/search/issues", {
          total_count: 3,
          items: [
            issue(1, args.title, { state: "closed" }),
            issue(2, args.title, { pull_request: {} }),
            issue(3, `${args.title} 2`),
          ],
        });
        fake.on("POST", ISSUES, issue(21, args.title), 201);
        fake.on("GET", `${ISSUES}/21`, issue(21, args.title));
      },
      async (client, fake) => {
        const { body } = await tool(client, "create_github_issue", args);
        expect(body.created).toBe(true);
        expect(fake.seen("POST", ISSUES)).toHaveLength(1);
      },
    );
  });

  test("후보 호출 하나만 실패하면 받은 쪽으로 판정하고 등록한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("GET", "/search/issues", {}, 503);
        fake.on("POST", ISSUES, issue(21, args.title), 201);
        fake.on("GET", `${ISSUES}/21`, issue(21, args.title));
      },
      async (client) => {
        expect(
          (await tool(client, "create_github_issue", args)).body.created,
        ).toBe(true);
      },
    );
  });

  test("후보 호출이 모두 실패하면 등록하지 않고 GITHUB_UNAVAILABLE 로 끝낸다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", "/user", { login: "me" });
        fake.on("GET", ISSUES, {}, 502);
        fake.on("GET", "/search/issues", {}, 503);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_UNAVAILABLE",
          "create_github_issue",
          args,
        );
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test("등록 응답을 받지 못하면 다시 보내지 않고 방금 만든 같은 제목의 이슈를 찾아 등록 결과로 답한다", async () => {
    const made: unknown[] = [];
    await run(
      (fake) => tokenServer(fake, { timeoutMs: 150 }),
      (fake) => {
        emptyRepo(fake);
        fake.handle("GET", ISSUES, () => json(made));
        fake.handle("POST", ISSUES, async () => {
          // GitHub 은 이슈를 만들었지만 응답이 제한 시간 안에 오지 않는다.
          made.push(issue(21, args.title));
          await Bun.sleep(400);
          return json(issue(21, args.title), 201);
        });
      },
      async (client, fake) => {
        const { body } = await tool(client, "create_github_issue", args);
        expect(body).toMatchObject({
          created: true,
          verified: true,
          issue: { number: 21, url: `https://github.com/${REPO}/issues/21` },
        });
        expect(fake.seen("POST", ISSUES)).toHaveLength(1);
        expect(made).toHaveLength(1);
      },
    );
  });

  test("등록 응답이 5xx 이고 방금 만든 이슈도 찾지 못하면 다시 보내지 않고 GITHUB_WRITE_UNKNOWN 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("POST", ISSUES, {}, 502);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_WRITE_UNKNOWN",
          "create_github_issue",
          args,
        );
        expect(fake.seen("POST", ISSUES)).toHaveLength(1);
      },
    );
  });

  test("저장소에 없는 라벨을 주면 아무것도 쓰지 않고 GITHUB_UNKNOWN_LABEL 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        emptyRepo(fake);
        fake.on("GET", `/repos/${REPO}/labels`, [{ name: "bug" }]);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_UNKNOWN_LABEL",
          "create_github_issue",
          { ...args, labels: ["bug", "없는 라벨"] },
        );
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test.each([
    { ...args, title: "   " },
    { ...args, title: "가".repeat(257) },
    { ...args, body: "가".repeat(65_537) },
  ])(
    "제목이 비었거나 상한을 넘는 인자는 GitHub 을 부르지 않고 GITHUB_INVALID_INPUT 이다",
    async (bad) => {
      await run(tokenServer, emptyRepo, async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "create_github_issue",
          bad,
        );
        expect(fake.requests).toHaveLength(0);
      });
    },
  );
});
