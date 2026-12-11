/**
 * 댓글과 라벨 쓰기를 본다(design.md 의 검증 전략 REQ5). 쓴 뒤 다시 읽어 확인하고, 없는 라벨이면 쓰기 요청이 하나도 가지 않는다.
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

const ISSUE = `/repos/${REPO}/issues/5`;
const COMMENT_URL = `https://github.com/${REPO}/issues/5#issuecomment-77`;

describe("댓글 달기", () => {
  test("인자 그대로 댓글을 달고 그 댓글을 다시 읽어 링크와 verified 를 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on(
          "POST",
          `${ISSUE}/comments`,
          { id: 77, html_url: COMMENT_URL },
          201,
        );
        fake.on("GET", `/repos/${REPO}/issues/comments/77`, { id: 77 });
      },
      async (client, fake) => {
        const { body } = await tool(client, "add_github_issue_comment", {
          repo: REPO,
          number: 5,
          body: "확인했습니다",
        });
        expect(body).toEqual({ url: COMMENT_URL, verified: true });
        expect(
          JSON.parse(fake.seen("POST", `${ISSUE}/comments`)[0]!.body),
        ).toEqual({ body: "확인했습니다" });
      },
    );
  });

  test("댓글을 다시 읽지 못하면 verified 가 거짓이다", async () => {
    await run(
      tokenServer,
      (fake) =>
        fake.on(
          "POST",
          `${ISSUE}/comments`,
          { id: 77, html_url: COMMENT_URL },
          201,
        ),
      async (client) => {
        const { body } = await tool(client, "add_github_issue_comment", {
          repo: REPO,
          number: 5,
          body: "확인했습니다",
        });
        expect(body).toEqual({ url: COMMENT_URL, verified: false });
      },
    );
  });

  test("댓글 응답을 받지 못하면 다시 보내지 않고 그 이슈에서 내가 방금 쓴 같은 본문을 찾아 성공으로 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", "/user", { login: "me" });
        fake.on("POST", `${ISSUE}/comments`, {}, 502);
        fake.on("GET", ISSUE, issue(5, "이슈", { comments: 3 }));
        fake.on("GET", `${ISSUE}/comments`, [
          { user: { login: "other" }, body: "확인했습니다" },
          {
            user: { login: "me" },
            body: "확인했습니다",
            created_at: "2020-01-01T00:00:00Z",
            html_url: "https://github.com/acme/app/issues/5#issuecomment-1",
          },
          {
            user: { login: "me" },
            body: "확인했습니다",
            created_at: new Date().toISOString(),
            html_url: COMMENT_URL,
          },
        ]);
      },
      async (client, fake) => {
        const { body } = await tool(client, "add_github_issue_comment", {
          repo: REPO,
          number: 5,
          body: "확인했습니다",
        });
        expect(body).toEqual({ url: COMMENT_URL, verified: true });
        expect(fake.seen("POST", `${ISSUE}/comments`)).toHaveLength(1);
      },
    );
  });

  test("댓글 응답을 받지 못했고 같은 본문의 내 댓글이 예전 것뿐이면 성공으로 보지 않고 GITHUB_WRITE_UNKNOWN 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", "/user", { login: "me" });
        fake.on("POST", `${ISSUE}/comments`, {}, 502);
        fake.on("GET", ISSUE, issue(5, "이슈", { comments: 2 }));
        fake.on("GET", `${ISSUE}/comments`, [
          {
            user: { login: "me" },
            body: "확인했습니다",
            created_at: "2020-01-01T00:00:00Z",
            html_url: COMMENT_URL,
          },
          {
            user: { login: "me" },
            body: "확인했습니다",
            html_url: COMMENT_URL,
          },
        ]);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_WRITE_UNKNOWN",
          "add_github_issue_comment",
          { repo: REPO, number: 5, body: "확인했습니다" },
        );
        expect(fake.seen("POST", `${ISSUE}/comments`)).toHaveLength(1);
      },
    );
  });

  test("댓글 응답을 받지 못했고 방금 쓴 댓글도 없으면 GITHUB_WRITE_UNKNOWN 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", "/user", { login: "me" });
        fake.on("POST", `${ISSUE}/comments`, {}, 502);
        fake.on("GET", ISSUE, issue(5, "이슈", { comments: 1 }));
        fake.on("GET", `${ISSUE}/comments`, [
          { user: { login: "other" }, body: "확인했습니다" },
        ]);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_WRITE_UNKNOWN",
          "add_github_issue_comment",
          { repo: REPO, number: 5, body: "확인했습니다" },
        );
        expect(fake.seen("POST", `${ISSUE}/comments`)).toHaveLength(1);
      },
    );
  });

  test("빈 댓글은 GitHub 을 부르지 않고 GITHUB_INVALID_INPUT 이다", async () => {
    await run(
      tokenServer,
      () => undefined,
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "add_github_issue_comment",
          { repo: REPO, number: 5, body: " " },
        );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });
});

/** 라벨이 셋 있는 저장소와 `bug` 가 붙은 이슈다. 라벨 쓰기는 대역의 이슈 라벨을 실제로 바꾼다. */
function labelled(fake: FakeGithub, deleteStatus = 200) {
  const current = new Set(["bug"]);
  const view = () =>
    issue(5, "이슈", { labels: [...current].map((name) => ({ name })) });
  fake.on("GET", `/repos/${REPO}/labels`, [
    { name: "bug" },
    { name: "Help Wanted" },
    { name: "docs" },
  ]);
  fake.handle("GET", ISSUE, () => json(view()));
  fake.handle("POST", `${ISSUE}/labels`, (request) => {
    for (const name of JSON.parse(request.body).labels) current.add(name);
    return json([]);
  });
  fake.handle("DELETE", `${ISSUE}/labels/bug`, () => {
    if (deleteStatus === 200) current.delete("bug");
    return json([], deleteStatus);
  });
}

describe("라벨 바꾸기", () => {
  test("저장소 라벨과 대조한 표기로 붙이고 떼고, 이슈를 다시 읽어 실제 라벨을 답한다", async () => {
    await run(tokenServer, labelled, async (client, fake) => {
      const { body } = await tool(client, "update_github_issue_labels", {
        repo: REPO,
        number: 5,
        add_labels: ["help wanted"],
        remove_labels: ["BUG"],
      });
      expect(body).toEqual({
        number: 5,
        url: `https://github.com/${REPO}/issues/5`,
        labels: ["Help Wanted"],
        complete: true,
      });
      expect(JSON.parse(fake.seen("POST", `${ISSUE}/labels`)[0]!.body)).toEqual(
        {
          labels: ["Help Wanted"],
        },
      );
      expect(fake.seen("DELETE", `${ISSUE}/labels/bug`)).toHaveLength(1);
    });
  });

  test("붙어 있지 않은 라벨의 떼기는 보내지 않고 지금 라벨을 답한다", async () => {
    await run(tokenServer, labelled, async (client, fake) => {
      const { body } = await tool(client, "update_github_issue_labels", {
        repo: REPO,
        number: 5,
        remove_labels: ["docs"],
      });
      expect(body).toMatchObject({ labels: ["bug"], complete: true });
      expect(fake.writes()).toHaveLength(0);
    });
  });

  test("저장소에 없는 라벨이 하나라도 있으면 쓰기 요청이 하나도 가지 않고 GITHUB_UNKNOWN_LABEL 이다", async () => {
    await run(tokenServer, labelled, async (client, fake) => {
      await expectFailure(
        client,
        "GITHUB_UNKNOWN_LABEL",
        "update_github_issue_labels",
        { repo: REPO, number: 5, add_labels: ["docs", "없는 라벨"] },
      );
      await expectFailure(
        client,
        "GITHUB_UNKNOWN_LABEL",
        "update_github_issue_labels",
        {
          repo: REPO,
          number: 5,
          add_labels: ["docs"],
          remove_labels: ["없는 라벨"],
        },
      );
      expect(fake.writes()).toHaveLength(0);
    });
  });

  test("붙이기 뒤 떼기가 실패하면 되돌리지 않고 실제 라벨과 complete 거짓을 답한다", async () => {
    await run(
      tokenServer,
      (fake) => labelled(fake, 502),
      async (client) => {
        const { result, body } = await tool(
          client,
          "update_github_issue_labels",
          {
            repo: REPO,
            number: 5,
            add_labels: ["docs"],
            remove_labels: ["bug"],
          },
        );
        expect(result.isError).toBeUndefined();
        expect(body).toMatchObject({
          labels: ["bug", "docs"],
          complete: false,
        });
      },
    );
  });

  test.each([
    { repo: REPO, number: 5 },
    { repo: REPO, number: 5, add_labels: ["bug"], remove_labels: ["Bug"] },
    { repo: REPO, number: 0, add_labels: ["bug"] },
  ])(
    "붙일 것도 뗄 것도 없거나 같은 라벨을 붙이고 떼는 인자 %o 는 GITHUB_INVALID_INPUT 이다",
    async (args) => {
      await run(tokenServer, labelled, async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "update_github_issue_labels",
          args,
        );
        expect(fake.requests).toHaveLength(0);
      });
    },
  );
});
