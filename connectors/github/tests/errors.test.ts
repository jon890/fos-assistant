/**
 * GitHub 응답을 까닭마다 다른 오류 코드로 바꾸는지 본다(design.md 의 "오류", 검증 전략 REQ6).
 * 403 과 404 는 상태 숫자만으로 나누지 않고, 그 저장소가 이 연결이 닿는 저장소인지를 단추 연결과 직접 입력 두 방식으로 각각 본다.
 */
import { describe, expect, test } from "bun:test";
import { Github } from "../src/github-client.ts";
import {
  type FakeGithub,
  FakeGithub as Fake,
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
} from "./support.ts";

const ISSUES = `/repos/${REPO}/issues`;
const comment = { repo: REPO, number: 5, body: "확인했습니다" };
const create = { repo: REPO, title: "로그인이 안 돼요", body: "재현 순서" };

/** 같은 제목이 없고 읽기는 되는 저장소다. */
function readable(fake: FakeGithub) {
  fake.on("GET", "/user", { login: "me" });
  fake.on("GET", ISSUES, []);
  fake.on("GET", "/search/issues", { total_count: 0, items: [] });
}

describe("단추 연결의 저장소 판정", () => {
  test("App 을 설치하지 않은 비공개 저장소의 등록은 쓰기 없이 GITHUB_REPO_NOT_ACCESSIBLE 이다", async () => {
    await run(
      buttonServer,
      (fake) => {
        install(fake, ["octo/other"]);
        fake.on("GET", "/user", { login: "me" });
        // GitHub 은 설치하지 않은 비공개 저장소를 404 로, 그 저장소의 검색을 422 로 답한다.
        fake.on("GET", "/search/issues", {}, 422);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_REPO_NOT_ACCESSIBLE",
          "create_github_issue",
          create,
        );
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test("App 을 설치하지 않은 공개 저장소는 읽기는 되고 등록의 403 은 GITHUB_REPO_NOT_ACCESSIBLE 이다", async () => {
    await run(
      buttonServer,
      (fake) => {
        install(fake, ["octo/other"]);
        readable(fake);
        fake.on("GET", `${ISSUES}/5`, issue(5, "공개 이슈"));
        fake.on("POST", ISSUES, {}, 403);
      },
      async (client) => {
        expect(
          (await tool(client, "get_github_issue", { repo: REPO, number: 5 }))
            .body.title,
        ).toBe("공개 이슈");
        await expectFailure(
          client,
          "GITHUB_REPO_NOT_ACCESSIBLE",
          "create_github_issue",
          create,
        );
      },
    );
  });

  test("설치한 저장소의 403 은 권한이 꺼진 GITHUB_PERMISSION_MISSING 이다", async () => {
    await run(
      buttonServer,
      (fake) => {
        install(fake);
        fake.on("POST", `${ISSUES}/5/comments`, {}, 403);
      },
      (client) =>
        expectFailure(
          client,
          "GITHUB_PERMISSION_MISSING",
          "add_github_issue_comment",
          comment,
        ),
    );
  });

  test("설치한 저장소의 번호 404 는 GITHUB_NOT_FOUND 이고 설치 목록은 대소문자를 구분하지 않고 찾는다", async () => {
    await run(
      buttonServer,
      (fake) => install(fake, ["Octo/Demo"]),
      (client) =>
        expectFailure(
          client,
          "GITHUB_NOT_FOUND",
          "add_github_issue_comment",
          comment,
        ),
    );
  });

  test("설치하지 않은 공개 저장소의 없는 번호를 읽으면 저장소가 아니라 번호가 틀린 GITHUB_NOT_FOUND 다", async () => {
    await run(
      buttonServer,
      (fake) => {
        install(fake, ["octo/other"]);
        fake.on("GET", `/repos/${REPO}`, { full_name: REPO });
      },
      (client) =>
        expectFailure(client, "GITHUB_NOT_FOUND", "get_github_issue", {
          repo: REPO,
          number: 5,
        }),
    );
  });

  test("설치 목록에 없고 저장소도 보이지 않으면 읽기의 404 는 GITHUB_REPO_NOT_ACCESSIBLE 이다", async () => {
    await run(
      buttonServer,
      (fake) => install(fake, ["octo/other"]),
      (client) =>
        expectFailure(
          client,
          "GITHUB_REPO_NOT_ACCESSIBLE",
          "get_github_issue",
          {
            repo: REPO,
            number: 5,
          },
        ),
    );
  });

  test("조회가 한도에 걸리면 한 번 더 읽고 앞선 쓰기는 반복하지 않는다", async () => {
    await run(
      buttonServer,
      (fake) => fake.on("GET", "/user/installations", {}, 429),
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_RATE_LIMITED",
          "add_github_issue_comment",
          comment,
          true,
        );
        expect(fake.seen("GET", "/user/installations")).toHaveLength(2);
        expect(fake.writes()).toHaveLength(1);
      },
    );
  });

  test("닿는 저장소인지 읽지 못하면 GITHUB_UNAVAILABLE 이다", async () => {
    await run(
      buttonServer,
      (fake) => fake.on("GET", "/user/installations", {}, 500),
      (client) =>
        expectFailure(
          client,
          "GITHUB_UNAVAILABLE",
          "add_github_issue_comment",
          comment,
          true,
        ),
    );
  });
});

describe("직접 입력 연결의 저장소 판정", () => {
  test("저장소 조회가 404 면 GITHUB_REPO_NOT_ACCESSIBLE 이고 App 설치 호출을 쓰지 않는다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("POST", `${ISSUES}/5/comments`, {}, 403),
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_REPO_NOT_ACCESSIBLE",
          "add_github_issue_comment",
          comment,
        );
        expect(fake.seen("GET", `/repos/${REPO}`)).toHaveLength(1);
        expect(fake.seen("GET", "/user/installations")).toHaveLength(0);
      },
    );
  });

  test("저장소가 보이는데 쓰기가 403 이면 token 이 그 저장소를 고르지 않았거나 권한이 없는 GITHUB_PERMISSION_MISSING 이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        fake.on("GET", `/repos/${REPO}`, { full_name: REPO });
        fake.on("POST", `${ISSUES}/5/comments`, {}, 403);
      },
      (client) =>
        expectFailure(
          client,
          "GITHUB_PERMISSION_MISSING",
          "add_github_issue_comment",
          comment,
        ),
    );
  });

  test("저장소가 보이는데 번호가 404 면 GITHUB_NOT_FOUND 다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", `/repos/${REPO}`, { full_name: REPO }),
      (client) =>
        expectFailure(client, "GITHUB_NOT_FOUND", "get_github_issue", {
          repo: REPO,
          number: 5,
        }),
    );
  });
});

describe("그 밖의 GitHub 응답", () => {
  test("쓰기의 401 은 다시 연결할 GITHUB_UNAUTHORIZED 다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("POST", `${ISSUES}/5/comments`, {}, 401),
      (client) =>
        expectFailure(
          client,
          "GITHUB_UNAUTHORIZED",
          "add_github_issue_comment",
          comment,
        ),
    );
  });

  test.each([
    ["429", () => json({}, 429)],
    [
      "한도 머리말이 있는 403",
      () => json({}, 403, { "x-ratelimit-remaining": "0" }),
    ],
    [
      "다시 시도 머리말이 있는 403",
      () => json({}, 403, { "retry-after": "60" }),
    ],
  ])(
    "%s 은 저장소 판정 없이 GITHUB_RATE_LIMITED 다",
    async (_name, response) => {
      await run(
        tokenServer,
        (fake) => fake.handle("POST", `${ISSUES}/5/comments`, response),
        async (client, fake) => {
          await expectFailure(
            client,
            "GITHUB_RATE_LIMITED",
            "add_github_issue_comment",
            comment,
          );
          expect(fake.seen("GET", `/repos/${REPO}`)).toHaveLength(0);
        },
      );
    },
  );

  test("GitHub 이 422 로 거절한 쓰기는 GITHUB_INVALID_INPUT 이다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("POST", `${ISSUES}/5/comments`, {}, 422),
      (client) =>
        expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "add_github_issue_comment",
          comment,
        ),
    );
  });

  test("읽기의 5xx 와 시간 초과는 잠시 뒤 다시 할 GITHUB_UNAVAILABLE 이다", async () => {
    await run(
      (fake) => tokenServer(fake, { timeoutMs: 100 }),
      (fake) => {
        fake.on("GET", `/repos/${REPO}/labels`, {}, 503);
        fake.handle("GET", `${ISSUES}/5`, async () => {
          await Bun.sleep(300);
          return json(issue(5, "늦은 이슈"));
        });
      },
      async (client) => {
        await expectFailure(
          client,
          "GITHUB_UNAVAILABLE",
          "list_github_labels",
          {
            repo: REPO,
          },
          true,
        );
        await expectFailure(client, "GITHUB_UNAVAILABLE", "get_github_issue", {
          repo: REPO,
          number: 5,
        });
      },
    );
  });

  test("도구 하나의 전체 시간 상한이 지나면 더 보내지 않고 GITHUB_UNAVAILABLE 이다", async () => {
    await run(
      (fake) => tokenServer(fake, { deadlineMs: 150 }),
      (fake) => {
        fake.handle("GET", `${ISSUES}/5`, async () => {
          await Bun.sleep(200);
          return json(issue(5, "댓글 있는 이슈", { comments: 3 }));
        });
      },
      async (client, fake) => {
        await expectFailure(client, "GITHUB_UNAVAILABLE", "get_github_issue", {
          repo: REPO,
          number: 5,
        });
        expect(fake.seen("GET", `${ISSUES}/5/comments`)).toHaveLength(0);
      },
    );
  });

  test("진단 줄은 단계와 상태 숫자만 담고 토큰, 저장소 이름, 응답 본문, 사용자 글을 담지 않는다", async () => {
    const stderr = captureStderr();
    try {
      await run(
        buttonServer,
        (fake) => {
          install(fake);
          fake.on("POST", `${ISSUES}/5/comments`, {}, 403);
        },
        (client) =>
          expectFailure(
            client,
            "GITHUB_PERMISSION_MISSING",
            "add_github_issue_comment",
            comment,
          ),
      );
    } finally {
      stderr.restore();
    }
    const log = stderr.written.join("");
    expect(JSON.parse(log)).toEqual({
      github_diagnostic: {
        tool: "add_github_issue_comment",
        code: "github_permission_missing",
        stage: "api",
        status: "403",
      },
    });
    for (const secret of [accessToken, pastedToken, REPO, "octo", comment.body])
      expect(log).not.toContain(secret);
  });
});

describe("허용 목록", () => {
  test.each([
    ["DELETE", `${ISSUES}/5`],
    ["PATCH", `/repos/${REPO}/pulls/5`],
    ["PUT", `/repos/${REPO}/contents/README.md`],
    ["PUT", `/repos/${REPO}/pulls/5/merge`],
    ["POST", `/repos/${REPO}/pulls`],
    ["DELETE", `/repos/${REPO}/labels/bug`],
    ["DELETE", `/repos/${REPO}`],
    ["DELETE", `/repos/${REPO}/contents/README.md`],
    ["GET", `/repos/${REPO}/contents/../../../user/emails`],
    ["GET", `/repos/${REPO}/contents/%2e%2E/hooks`],
    ["GET", `/repos/${REPO}/contents/docs\\..\\..\\hooks`],
    // Git 쓰기는 소유자와 이름이 같은 프로필 저장소에만 연다.
    ["POST", `/repos/${REPO}/git/blobs`],
    ["POST", `/repos/${REPO}/git/trees`],
    ["POST", `/repos/${REPO}/git/commits`],
    ["PATCH", `/repos/${REPO}/git/refs/heads/main`],
    // 프로필 저장소에서도 branch 를 만들거나 지우지 않고 태그를 옮기지 않는다.
    ["POST", "/repos/octo/octo/git/refs"],
    ["DELETE", "/repos/octo/octo/git/refs/heads/main"],
    ["PATCH", "/repos/octo/octo/git/refs/tags/v1"],
    ["PATCH", "/repos/octo/octo/git/refs/heads/../tags/v1"],
    ["PUT", "/repos/octo/octo/contents/README.md"],
  ])("서버는 목록 밖의 %s %s 를 보내지 않는다", async (method, path) => {
    const fake = new Fake();
    try {
      const call = new Github({
        apiBase: fake.url,
        env: { GITHUB_CONNECTOR_TOKEN: pastedToken },
      }).call();
      await expect(call.send(method, path)).rejects.toMatchObject({
        code: "GITHUB_UNAVAILABLE",
      });
      expect(fake.requests).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });
});
