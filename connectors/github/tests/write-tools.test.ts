/**
 * 이슈 고치기와 댓글, 라벨 쓰기를 본다(design.md 의 검증 전략 REQ5, REQ10). 쓴 뒤 다시 읽어 확인하고, 없는 라벨이면 쓰기 요청이 하나도 가지 않는다.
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

/** 고치기가 이슈를 실제로 바꾸는 대역이다. */
function editable(fake: FakeGithub, extra: object = {}, status = 200) {
  let current: object = issue(5, "이슈", extra);
  fake.handle("GET", ISSUE, () => json(current));
  fake.handle("PATCH", ISSUE, (request) => {
    current = { ...current, ...JSON.parse(request.body) };
    return json(current, status);
  });
}

describe("이슈 고치고 닫기", () => {
  test("닫기는 상태와 까닭만 보내고 다시 읽은 상태를 답한다", async () => {
    await run(tokenServer, editable, async (client, fake) => {
      const { body } = await tool(client, "update_github_issue", {
        repo: REPO,
        number: 5,
        state: "closed",
        state_reason: "completed",
      });
      expect(body).toMatchObject({
        number: 5,
        state: "closed",
        state_reason: "completed",
        previous_state: "open",
        updated: true,
        verified: true,
      });
      expect(JSON.parse(fake.seen("PATCH", ISSUE)[0]!.body)).toEqual({
        state: "closed",
        state_reason: "completed",
      });
    });
  });

  test.each([
    [
      "본문의 한 부분",
      "앞\r\n할 일 $&\r\n뒤",
      { old_text: "할 일 $&\n", new_text: "끝낸 일 $1\n" },
      "앞\n끝낸 일 $1\n뒤",
    ],
    [
      "그사이 다른 곳이 바뀐 본문",
      "남이 더한 줄\n할 일",
      { old_text: "할 일", new_text: "끝낸 일" },
      "남이 더한 줄\n끝낸 일",
    ],
    [
      "뒤가 잘려 읽히는 본문",
      `할 일\n${"가".repeat(20_001)}`,
      { old_text: "할 일", new_text: "끝낸 일" },
      `끝낸 일\n${"가".repeat(20_001)}`,
    ],
    ["끝에 덧붙이기", "본문", { append_text: "더한 글" }, "본문\n\n더한 글"],
    ["빈 본문에 덧붙이기", null, { append_text: "더한 글" }, "더한 글"],
  ])(
    "%s 는 그 부분만 바꾸고 나머지를 남긴다",
    async (_name, before, args, after) => {
      await run(
        tokenServer,
        (fake) => editable(fake, { body: before }),
        async (client, fake) => {
          const { body } = await tool(client, "update_github_issue", {
            repo: REPO,
            number: 5,
            title: "새 제목",
            ...args,
          });
          expect(body).toMatchObject({
            title: "새 제목",
            state: "open",
            updated: true,
            verified: true,
          });
          expect(JSON.parse(fake.seen("PATCH", ISSUE)[0]!.body)).toEqual({
            title: "새 제목",
            body: after,
          });
        },
      );
    },
  );

  test.each([
    ["읽은 뒤 바뀌어 옛 글이 없는 본문", "남이 고친 글", "old_text_not_found"],
    [
      "잘려서 못 본 뒤에 같은 글이 또 있는 본문",
      `할 일\n${"가".repeat(20_001)}\n할 일`,
      "old_text_repeated",
    ],
  ])(
    "%s 는 상태와 함께 아무것도 바꾸지 않는다",
    async (_name, before, reason) => {
      await run(
        tokenServer,
        (fake) => editable(fake, { body: before }),
        async (client, fake) => {
          const { body } = await tool(client, "update_github_issue", {
            repo: REPO,
            number: 5,
            state: "closed",
            old_text: "할 일",
            new_text: "끝낸 일",
          });
          expect(body).toMatchObject({ updated: false, reason, state: "open" });
          expect(fake.writes()).toHaveLength(0);
        },
      );
    },
  );

  test("이미 닫힌 이슈는 다시 보내지 않고 already 로 답한다", async () => {
    await run(
      tokenServer,
      (fake) => editable(fake, { state: "closed", state_reason: "completed" }),
      async (client, fake) => {
        const { body } = await tool(client, "update_github_issue", {
          repo: REPO,
          number: 5,
          state: "closed",
        });
        expect(body).toMatchObject({
          updated: false,
          reason: "already",
          state: "closed",
          previous_state: "closed",
        });
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test("고치기 전과 달라진 것이 없으면 updated 와 verified 가 거짓이고 실제 까닭을 답한다", async () => {
    await run(
      tokenServer,
      (fake) => {
        const closed = issue(5, "이슈", {
          state: "closed",
          state_reason: "completed",
        });
        fake.on("GET", ISSUE, closed);
        fake.on("PATCH", ISSUE, closed);
      },
      async (client) => {
        const { body } = await tool(client, "update_github_issue", {
          repo: REPO,
          number: 5,
          state: "closed",
          state_reason: "not_planned",
        });
        expect(body).toMatchObject({
          previous_state: "closed",
          state_reason: "completed",
          updated: false,
          reason: "not_applied",
          verified: false,
        });
      },
    );
  });

  test("답을 받지 못했어도 다시 읽어 닫혀 있으면 성공이고 다시 보내지 않는다", async () => {
    await run(
      tokenServer,
      (fake) => editable(fake, {}, 502),
      async (client, fake) => {
        const { body } = await tool(client, "update_github_issue", {
          repo: REPO,
          number: 5,
          state: "closed",
        });
        expect(body).toMatchObject({ state: "closed", verified: true });
        expect(fake.writes()).toHaveLength(1);
      },
    );
  });

  test("답을 받지 못했고 바뀌지 않았으면 GITHUB_WRITE_UNKNOWN 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", ISSUE, issue(5, "이슈"));
        fake.on("PATCH", ISSUE, {}, 502);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_WRITE_UNKNOWN",
          "update_github_issue",
          { repo: REPO, number: 5, state: "closed" },
        );
        expect(fake.writes()).toHaveLength(1);
      },
    );
  });

  test.each([
    ["PR 번호", { pull_request: {} }, { state: "closed" }],
    ["새 글이 없는 옛 글", {}, { old_text: "본문" }],
    ["빈 옛 글", {}, { old_text: "", new_text: "새 글" }],
    [
      "상한을 넘게 되는 본문",
      { body: "가".repeat(65_536) },
      { append_text: "더" },
    ],
    ["바꿀 칸이 없는 인자", {}, {}],
    ["모르는 상태", {}, { state: "deleted" }],
    ["열면서 준 닫는 까닭", {}, { state: "open", state_reason: "completed" }],
  ])(
    "%s 는 아무것도 바꾸지 않고 GITHUB_INVALID_INPUT 이다",
    async (_name, extra, args) => {
      await run(
        tokenServer,
        (fake) => editable(fake, extra),
        async (client, fake) => {
          await expectFailure(
            client,
            "GITHUB_INVALID_INPUT",
            "update_github_issue",
            { repo: REPO, number: 5, ...args },
          );
          expect(fake.writes()).toHaveLength(0);
        },
      );
    },
  );
});

describe("라벨 만들기", () => {
  const LABELS = `/repos/${REPO}/labels`;

  test("없는 이름이면 색과 설명을 넣어 만든다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", LABELS, [{ name: "bug" }]);
        fake.on("POST", LABELS, { name: "급함" }, 201);
      },
      async (client, fake) => {
        const { body } = await tool(client, "create_github_label", {
          repo: REPO,
          name: "급함",
          color: "#FF0000",
          description: "먼저 볼 것",
        });
        expect(body).toEqual({ created: true, name: "급함" });
        expect(JSON.parse(fake.seen("POST", LABELS)[0]!.body)).toEqual({
          name: "급함",
          color: "FF0000",
          description: "먼저 볼 것",
        });
      },
    );
  });

  test("대소문자만 다른 라벨이 있으면 만들지 않고 그 이름을 답한다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", LABELS, [{ name: "bug" }]),
      async (client, fake) => {
        const { body } = await tool(client, "create_github_label", {
          repo: REPO,
          name: "Bug",
        });
        expect(body).toEqual({ created: false, name: "bug" });
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test("답을 받지 못했고 라벨도 없으면 GITHUB_WRITE_UNKNOWN 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", LABELS, []);
        fake.on("POST", LABELS, {}, 502);
      },
      async (client) => {
        await expectFailure(
          client,
          "GITHUB_WRITE_UNKNOWN",
          "create_github_label",
          { repo: REPO, name: "급함" },
        );
      },
    );
  });
});
