/**
 * 프로필 README 읽기와 고치기, 글 파일 읽기를 본다(design.md 의 검증 전략 REQ14, REQ15).
 * 쓰기가 연결한 계정의 프로필 저장소에만 가는지, 읽은 뒤 바뀌면 쓰지 않는지, 응답을 잃어도 두 번 쓰지 않는지가 핵심이다.
 */
import { describe, expect, test } from "bun:test";
import {
  type FakeGithub,
  REPO,
  type Route,
  buttonServer,
  captureStderr,
  expectFailure,
  install,
  json,
  pastedToken,
  run,
  tokenServer,
  tool,
} from "./support.ts";

const LOGIN = "octo";
const PROFILE = `${LOGIN}/${LOGIN}`;
const BASE = `/repos/${PROFILE}`;
const HEAD = "a".repeat(40);
const OTHER = "b".repeat(40);
const BASE_TREE = "c".repeat(40);
const BLOB = "d".repeat(40);
const TREE = "e".repeat(40);
const COMMIT = "f".repeat(40);
const README = "# 안녕하세요\n한글 README 입니다. ✓\n";
const CHART = '<svg xmlns="http://www.w3.org/2000/svg"></svg>\n';
const REF = `${BASE}/git/ref/heads/main`;
const MOVE = `${BASE}/git/refs/heads/main`;
const CONTENT = `${BASE}/contents/README.md`;
const URL_ = `https://github.com/${PROFILE}`;
const update = {
  readme: README,
  expectedBranch: "main",
  expectedHead: HEAD,
};

const file = (content: string | Uint8Array, extra: object = {}) => ({
  type: "file",
  encoding: "base64",
  // GitHub 응답처럼 base64 에 줄바꿈을 넣는다.
  content: Buffer.from(content as string)
    .toString("base64")
    .replace(/(.{20})/g, "$1\n"),
  size: Buffer.from(content as string).length,
  html_url: `https://github.com/${REPO}/blob/main/README.md`,
  ...extra,
});

/** 커밋과 branch 를 실제처럼 옮기는 프로필 저장소다. branch 이동 뒤에는 새 커밋과 올린 README 가 읽힌다. */
function profile(fake: FakeGithub, branch = "main") {
  const state = { head: HEAD, blobs: [] as string[] };
  fake.on("GET", "/user", { login: LOGIN });
  fake.on("GET", BASE, { full_name: PROFILE, default_branch: branch });
  fake.handle("GET", `${BASE}/git/ref/heads/${branch}`, () =>
    json({ object: { sha: state.head } }),
  );
  fake.on("GET", `${BASE}/git/commits/${HEAD}`, {
    sha: HEAD,
    tree: { sha: BASE_TREE },
  });
  fake.handle("POST", `${BASE}/git/blobs`, ({ body }) => {
    state.blobs.push(JSON.parse(body).content);
    return json({ sha: BLOB }, 201);
  });
  fake.on("POST", `${BASE}/git/trees`, { sha: TREE }, 201);
  fake.on("POST", `${BASE}/git/commits`, { sha: COMMIT }, 201);
  fake.handle("PATCH", `${BASE}/git/refs/heads/${branch}`, ({ body }) => {
    state.head = JSON.parse(body).sha;
    return json({ object: { sha: state.head } });
  });
  fake.handle("GET", CONTENT, ({ query }) =>
    json(file(query.get("ref") === COMMIT ? state.blobs[0]! : "# 옛 글\n")),
  );
  return state;
}

const calls = (fake: FakeGithub) =>
  fake.requests.map(({ method, path }) => `${method} ${path}`);
const bodies = (fake: FakeGithub, method: string, path: string) =>
  fake.seen(method, path).map(({ body }) => JSON.parse(body));

describe("프로필 읽기", () => {
  test("끝 커밋을 먼저 읽고 README 를 그 커밋으로 읽어 head 와 글이 같은 때의 것이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.handle("GET", CONTENT, () => json(file(README)));
      },
      async (client, fake) => {
        const { body } = await tool(client, "get_github_profile");
        expect(body).toMatchObject({
          repo: PROFILE,
          branch: "main",
          head: HEAD,
          readme: README,
          url: URL_,
        });
        expect(calls(fake)).toEqual([
          "GET /user",
          `GET ${BASE}`,
          `GET ${REF}`,
          `GET ${CONTENT}`,
        ]);
        expect(fake.seen("GET", CONTENT)[0]!.query.get("ref")).toBe(HEAD);
      },
    );
  });

  test("README 가 없으면 readme 가 null 이고, 글로 읽지 못하면 없는 것으로 보지 않고 오류다", async () => {
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("GET", CONTENT, {}, 404);
      },
      async (client, fake) => {
        expect(
          (await tool(client, "get_github_profile")).body.readme,
        ).toBeNull();
        for (const unreadable of [
          file(new Uint8Array([0xff, 0xfe])),
          { type: "file", encoding: "none", content: "", size: 2_000_000 },
        ]) {
          fake.on("GET", CONTENT, unreadable);
          await expectFailure(
            client,
            "GITHUB_UNAVAILABLE",
            "get_github_profile",
          );
        }
      },
    );
  });

  test("Hermes 가 미리보기로 바꿀 만큼 긴 README 는 자르지 않고 head 없이 오류로 끝낸다", async () => {
    // 줄바꿈과 따옴표는 결과를 감쌀 때 길어지므로 글자 수가 아니라 재는 길이로 본다.
    for (const long of ["a".repeat(45_001), '"\n'.repeat(8_000)])
      await run(
        tokenServer,
        (fake) => {
          profile(fake);
          fake.on("GET", CONTENT, file(long));
        },
        async (client) => {
          const { result, body } = await tool(client, "get_github_profile");
          expect(result.isError).toBe(true);
          expect(body).toEqual({
            error: { code: "GITHUB_PROFILE_TOO_LARGE", repo: PROFILE },
          });
        },
      );
  });

  test("상한까지의 README 는 앞의 BOM 까지 모두 돌려준다", async () => {
    const long = `\ufeff${"가".repeat(44_999)}`;
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("GET", CONTENT, file(long));
      },
      async (client) =>
        expect((await tool(client, "get_github_profile")).body.readme).toBe(
          long,
        ),
    );
  });

  test("커밋이 없는 저장소는 GITHUB_NOT_FOUND 다", async () => {
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("GET", REF, { message: "Git Repository is empty." }, 409);
      },
      (client) =>
        expectFailure(client, "GITHUB_NOT_FOUND", "get_github_profile"),
    );
  });

  test("연결이 없거나 거절되면 다른 읽기 도구처럼 연결 카드로 넘긴다", async () => {
    await run(
      (fake) => tokenServer(fake, { env: {} }),
      () => {},
      async (client, fake) => {
        const { result, body } = await tool(client, "get_github_profile");
        expect(result.isError).toBeUndefined();
        expect(body).toMatchObject({
          status: "HUMAN_ACTION_REQUIRED",
          handoff: { code: "GITHUB_NOT_CONNECTED", need: "connection" },
        });
        expect(fake.requests).toHaveLength(0);
      },
    );
    await run(
      tokenServer,
      (fake) => fake.on("GET", "/user", {}, 401),
      async (client) => {
        const { body } = await tool(client, "get_github_profile");
        expect(body).toMatchObject({
          handoff: { code: "GITHUB_UNAUTHORIZED", need: "connection" },
        });
        await expectFailure(
          client,
          "GITHUB_UNAUTHORIZED",
          "update_github_profile",
          update,
        );
      },
    );
  });

  test("저장소가 없으면 만들지 않고 이름을 알린다", async () => {
    await run(
      buttonServer,
      (fake) => {
        install(fake);
        fake.on("GET", "/user", { login: LOGIN });
      },
      async (client, fake) => {
        const { result, body } = await tool(client, "get_github_profile");
        expect(result.isError).toBe(true);
        expect(body).toEqual({
          error: { code: "GITHUB_REPO_NOT_ACCESSIBLE", repo: PROFILE },
        });
        expect(fake.writes()).toHaveLength(0);
      },
    );
  });

  test("계정 이름이나 branch 가 경로를 벗어나는 모양이면 더 부르지 않는다", async () => {
    for (const login of ["../other", "a/b", "", "x".repeat(41)])
      await run(
        tokenServer,
        (fake) => fake.on("GET", "/user", { login }),
        async (client, fake) => {
          await expectFailure(
            client,
            "GITHUB_UNAVAILABLE",
            "get_github_profile",
          );
          expect(calls(fake)).toEqual(["GET /user"]);
        },
      );
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("GET", BASE, { default_branch: "../../x" });
      },
      async (client, fake) => {
        await expectFailure(client, "GITHUB_UNAVAILABLE", "get_github_profile");
        expect(calls(fake)).toEqual(["GET /user", `GET ${BASE}`]);
      },
    );
  });
});

describe("프로필 고치기", () => {
  test("README 한 파일을 커밋 하나로 올리고 다시 읽어 verified 를 답한다", async () => {
    await run(
      tokenServer,
      (fake) => void profile(fake),
      async (client, fake) => {
        const { body } = await tool(client, "update_github_profile", update);
        expect(body).toEqual({
          repo: PROFILE,
          branch: "main",
          changed: true,
          commit_sha: COMMIT,
          url: URL_,
          verified: true,
        });
        expect(calls(fake)).toEqual([
          "GET /user",
          `GET ${BASE}`,
          `GET ${REF}`,
          `GET ${BASE}/git/commits/${HEAD}`,
          `POST ${BASE}/git/blobs`,
          `POST ${BASE}/git/trees`,
          `POST ${BASE}/git/commits`,
          `PATCH ${MOVE}`,
          `GET ${CONTENT}`,
        ]);
        expect(bodies(fake, "POST", `${BASE}/git/blobs`)).toEqual([
          { content: README, encoding: "utf-8" },
        ]);
        expect(bodies(fake, "POST", `${BASE}/git/trees`)).toEqual([
          {
            base_tree: BASE_TREE,
            tree: [
              { path: "README.md", mode: "100644", type: "blob", sha: BLOB },
            ],
          },
        ]);
        expect(bodies(fake, "POST", `${BASE}/git/commits`)).toEqual([
          {
            message: "docs: 프로필 README 를 갱신한다",
            tree: TREE,
            parents: [HEAD],
          },
        ]);
        expect(bodies(fake, "PATCH", MOVE)).toEqual([
          { sha: COMMIT, force: false },
        ]);
      },
    );
  });

  test("main 이 있어도 기본 branch 를 읽어 그 branch 에만 쓰고 다시 읽어 확인한다", async () => {
    const branch = "docs/profile";
    const ref = `${BASE}/git/ref/heads/${branch}`;
    const move = `${BASE}/git/refs/heads/${branch}`;
    await run(
      tokenServer,
      (fake) => {
        profile(fake, branch);
        fake.on("GET", REF, { object: { sha: OTHER } });
      },
      async (client, fake) => {
        const read = (await tool(client, "get_github_profile")).body;
        expect(read).toMatchObject({ branch, head: HEAD, readme: "# 옛 글\n" });
        const written = (
          await tool(client, "update_github_profile", {
            readme: README,
            expectedBranch: read.branch,
            expectedHead: read.head,
          })
        ).body;
        expect(written).toMatchObject({
          branch,
          changed: true,
          commit_sha: COMMIT,
          verified: true,
        });
        const reread = (await tool(client, "get_github_profile")).body;
        expect(reread).toMatchObject({ branch, head: COMMIT, readme: README });
        expect(fake.seen("GET", ref)).toHaveLength(3);
        expect(fake.seen("GET", REF)).toHaveLength(0);
        expect(fake.seen("PATCH", MOVE)).toHaveLength(0);
        expect(bodies(fake, "PATCH", move)).toEqual([
          { sha: COMMIT, force: false },
        ]);
        expect(
          fake.seen("GET", CONTENT).map(({ query }) => query.get("ref")),
        ).toEqual([HEAD, COMMIT, COMMIT]);
      },
    );
  });

  test("차트를 주면 README 와 같은 커밋에 agent-usage.svg 로 넣는다", async () => {
    await run(
      tokenServer,
      (fake) => void profile(fake),
      async (client, fake) => {
        await tool(client, "update_github_profile", {
          ...update,
          chart: CHART,
        });
        expect(
          bodies(fake, "POST", `${BASE}/git/blobs`).map((blob) => blob.content),
        ).toEqual([README, CHART]);
        expect(
          bodies(fake, "POST", `${BASE}/git/trees`)[0].tree.map(
            (entry: { path: string }) => entry.path,
          ),
        ).toEqual(["README.md", "agent-usage.svg"]);
        expect(fake.seen("PATCH", MOVE)).toHaveLength(1);
      },
    );
  });

  test("다른 저장소 이름을 함께 줘도 쓰기는 연결한 계정의 프로필 저장소로만 간다", async () => {
    for (const login of ["octo", "User-Two"]) {
      const own = `/repos/${login}/${login}`;
      await run(
        tokenServer,
        (fake) => {
          fake.on("GET", "/user", { login });
          fake.on("GET", own, { default_branch: "main" });
          fake.on("GET", `${own}/git/ref/heads/main`, {
            object: { sha: HEAD },
          });
          fake.on("GET", `${own}/git/commits/${HEAD}`, {
            tree: { sha: BASE_TREE },
          });
          fake.on("POST", `${own}/git/blobs`, { sha: BLOB }, 201);
          fake.on("POST", `${own}/git/trees`, { sha: TREE }, 201);
          fake.on("POST", `${own}/git/commits`, { sha: COMMIT }, 201);
          fake.on("PATCH", `${own}/git/refs/heads/main`, {});
        },
        async (client, fake) => {
          const { body } = await tool(client, "update_github_profile", {
            ...update,
            repo: REPO,
            owner: "someone",
            path: "src/index.ts",
            force: true,
          });
          expect(body.repo).toBe(`${login}/${login}`);
          expect(fake.writes()).toHaveLength(4);
          for (const { path } of fake.writes())
            expect(path.startsWith(`${own}/git/`)).toBe(true);
          expect(
            bodies(fake, "PATCH", `${own}/git/refs/heads/main`)[0].force,
          ).toBe(false);
        },
      );
    }
  });

  test("읽은 뒤 head 나 기본 branch 가 바뀌면 GITHUB_PROFILE_CHANGED 이고 쓰기가 없다", async () => {
    const moved: Array<(fake: FakeGithub) => void> = [
      (fake) => fake.on("GET", REF, { object: { sha: OTHER } }),
      (fake) => fake.on("GET", BASE, { default_branch: "profile" }),
    ];
    for (const move of moved)
      await run(
        tokenServer,
        (fake) => {
          profile(fake);
          move(fake);
        },
        async (client, fake) => {
          // 같은 요청을 다시 불러도 새 head 로 옮겨 쓰지 않는다.
          for (let attempt = 0; attempt < 2; attempt += 1)
            await expectFailure(
              client,
              "GITHUB_PROFILE_CHANGED",
              "update_github_profile",
              update,
            );
          expect(fake.writes()).toHaveLength(0);
        },
      );
  });

  test.each([409, 422])(
    "branch 를 옮기기 직전에 다른 커밋이 올라와 %d 면 다시 보내지 않고 GITHUB_PROFILE_CHANGED 다",
    async (status) => {
      await run(
        tokenServer,
        (fake) => {
          const state = profile(fake);
          fake.handle("PATCH", MOVE, () => {
            state.head = OTHER;
            return json({}, status);
          });
        },
        async (client, fake) => {
          await expectFailure(
            client,
            "GITHUB_PROFILE_CHANGED",
            "update_github_profile",
            update,
          );
          expect(bodies(fake, "PATCH", MOVE)).toEqual([
            { sha: COMMIT, force: false },
          ]);
        },
      );
    },
  );

  test("branch 이동이 거절됐는데 head 가 그대로면 다시 읽으라고 하지 않고 GITHUB_BRANCH_PROTECTED 다", async () => {
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("PATCH", MOVE, {}, 422);
      },
      async (client, fake) => {
        const { result, body } = await tool(
          client,
          "update_github_profile",
          update,
        );
        expect(result.isError).toBe(true);
        expect(body).toEqual({
          error: { code: "GITHUB_BRANCH_PROTECTED", repo: PROFILE },
        });
        expect(fake.seen("PATCH", MOVE)).toHaveLength(1);
      },
    );
  });

  test("GitHub 이 준 SHA 의 모양이 다르면 그 값으로 쓰지 않는다", async () => {
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("POST", `${BASE}/git/commits`, { sha: "main" }, 201);
      },
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_UNAVAILABLE",
          "update_github_profile",
          update,
        );
        expect(fake.seen("PATCH")).toHaveLength(0);
      },
    );
  });

  test("올린 뒤 다시 읽지 못할 만큼 긴 README 는 요청 없이 거절한다", async () => {
    await run(
      tokenServer,
      () => {},
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_PROFILE_TOO_LARGE",
          "update_github_profile",
          { ...update, readme: "a".repeat(45_001) },
        );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });

  test("지금과 같은 내용이면 커밋을 만들지 않고 changed 가 거짓이다", async () => {
    await run(
      tokenServer,
      (fake) => {
        profile(fake);
        fake.on("POST", `${BASE}/git/trees`, { sha: BASE_TREE }, 201);
        fake.on("GET", CONTENT, file(README));
      },
      async (client, fake) => {
        const { body } = await tool(client, "update_github_profile", update);
        expect(body).toMatchObject({
          changed: false,
          commit_sha: HEAD,
          verified: true,
        });
        expect(fake.seen("POST", `${BASE}/git/commits`)).toHaveLength(0);
        expect(fake.seen("PATCH")).toHaveLength(0);
      },
    );
  });

  test("올린 뒤 README 를 다시 읽지 못하거나 다르면 verified 만 거짓이다", async () => {
    for (const reread of [json({}, 500), json(file("# 다른 글\n"))])
      await run(
        tokenServer,
        (fake) => {
          profile(fake);
          fake.handle("GET", CONTENT, reread);
        },
        async (client, fake) => {
          const { body } = await tool(client, "update_github_profile", update);
          expect(body).toMatchObject({ changed: true, verified: false });
          expect(fake.seen("PATCH", MOVE)).toHaveLength(1);
        },
      );
  });

  describe("branch 를 옮기는 요청의 응답을 잃으면", () => {
    /** 대역이 branch 를 옮긴 뒤 응답을 잃는다. 다시 읽는 branch 는 `recheck` 가 답한다. */
    const lost = (reply: Route, recheck?: Route) => (fake: FakeGithub) => {
      const state = profile(fake);
      fake.handle("PATCH", MOVE, (request) => {
        state.head = JSON.parse(request.body).sha;
        if (recheck) fake.handle("GET", REF, recheck);
        return typeof reply === "function" ? reply(request) : reply.clone();
      });
    };
    const slow: Route = async () => {
      await Bun.sleep(400);
      return json({});
    };
    const losses: Array<[string, Route]> = [
      ["502", json({}, 502)],
      ["시간 초과", slow],
      ["깨진 본문", new Response("{", { status: 200 })],
    ];

    test.each(losses)(
      "%s 뒤 branch 가 시도한 커밋이면 성공이고 이동은 한 번이다",
      async (_name, reply) => {
        await run(
          (fake) => tokenServer(fake, { timeoutMs: 200 }),
          lost(reply),
          async (client, fake) => {
            const { body } = await tool(
              client,
              "update_github_profile",
              update,
            );
            expect(body).toMatchObject({
              changed: true,
              commit_sha: COMMIT,
              verified: true,
            });
            expect(fake.seen("PATCH", MOVE)).toHaveLength(1);
          },
        );
      },
    );

    test.each<[string, Route]>([
      ["읽지 못하면", json({}, 503)],
      ["옛 커밋이면", json({ object: { sha: HEAD } })],
      ["다른 커밋이면", json({ object: { sha: OTHER } })],
    ])(
      "branch 를 %s 다시 쓰지 않고 GITHUB_WRITE_UNKNOWN 이다",
      async (_name, recheck) => {
        await run(
          tokenServer,
          lost(json({}, 502), recheck),
          async (client, fake) => {
            await expectFailure(
              client,
              "GITHUB_WRITE_UNKNOWN",
              "update_github_profile",
              update,
            );
            expect(fake.seen("PATCH", MOVE)).toHaveLength(1);
            expect(fake.seen("POST", `${BASE}/git/commits`)).toHaveLength(1);
          },
        );
      },
    );
  });

  test("branch 를 옮기기 전의 실패는 다시 보내지 않고 결과를 모르는 것으로 두지 않는다", async () => {
    for (const kind of ["blobs", "trees", "commits"])
      await run(
        tokenServer,
        (fake) => {
          profile(fake);
          fake.on("POST", `${BASE}/git/${kind}`, {}, 502);
        },
        async (client, fake) => {
          await expectFailure(
            client,
            "GITHUB_UNAVAILABLE",
            "update_github_profile",
            update,
          );
          expect(fake.seen("POST", `${BASE}/git/${kind}`)).toHaveLength(1);
          expect(fake.seen("PATCH")).toHaveLength(0);
        },
      );
  });

  test("Contents 권한이 없으면 켤 권한을 알리는 오류이고 branch 를 옮기지 않는다", async () => {
    const stderr = captureStderr();
    try {
      for (const [build, status] of [
        [buttonServer, 403],
        [tokenServer, 403],
        [tokenServer, 404],
      ] as const)
        await run(
          build,
          (fake) => {
            install(fake, [PROFILE]);
            profile(fake);
            fake.on("POST", `${BASE}/git/blobs`, {}, status);
          },
          async (client, fake) => {
            const { result, body } = await tool(
              client,
              "update_github_profile",
              update,
            );
            expect(result.isError).toBe(true);
            expect(body).toEqual({
              error: {
                code: "GITHUB_CONTENTS_PERMISSION_MISSING",
                repo: PROFILE,
                required_permission: "Contents: Read and write",
              },
            });
            expect(fake.seen("PATCH")).toHaveLength(0);
          },
        );
    } finally {
      stderr.restore();
    }
    const log = stderr.written.join("");
    for (const secret of [pastedToken, PROFILE, "안녕하세요"])
      expect(log).not.toContain(secret);
  });

  test.each<[string, object]>([
    ["빈 README", { readme: " \n" }],
    ["65,536바이트를 넘는 README", { readme: "가".repeat(21_846) }],
    ["SVG 가 아닌 차트", { chart: "<p>차트</p>" }],
    ["빈 차트", { chart: "" }],
    ["65,536바이트를 넘는 차트", { chart: `<svg>${"a".repeat(65_536)}</svg>` }],
    ["없는 branch", { expectedBranch: "" }],
    ["짧은 head", { expectedHead: "abc" }],
  ])("%s 는 요청 없이 GITHUB_INVALID_INPUT 이다", async (_name, wrong) => {
    await run(
      tokenServer,
      () => {},
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_INVALID_INPUT",
          "update_github_profile",
          { ...update, ...wrong },
        );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });
});

describe("글 파일 읽기", () => {
  const read = { repo: REPO, path: "docs/안내 #1.md" };
  const PATH = `/repos/${REPO}/contents/docs/안내 #1.md`;

  test("경로와 ref 를 그대로 보내 글을 돌려주고, ref 가 비면 기본 branch 를 읽는다", async () => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", PATH, file(README)),
      async (client, fake) => {
        const { body } = await tool(client, "get_github_file", {
          ...read,
          ref: "feature/a b",
        });
        expect(body).toMatchObject({
          repo: REPO,
          path: read.path,
          text: README,
          truncated: false,
          size: Buffer.byteLength(README),
          url: `https://github.com/${REPO}/blob/main/README.md`,
        });
        await tool(client, "get_github_file", read);
        expect(
          fake.seen("GET", PATH).map(({ query }) => query.get("ref")),
        ).toEqual(["feature/a b", null]);
      },
    );
  });

  test("긴 글은 Hermes 의 결과 상한 안에서 자르고 잘렸다고 알린다", async () => {
    // 따옴표와 줄바꿈은 결과를 감쌀 때 길어진다.
    const long = '"\\\n'.repeat(40_000);
    await run(
      tokenServer,
      (fake) => fake.on("GET", PATH, file(long)),
      async (client) => {
        const { result, body } = await tool(client, "get_github_file", read);
        expect(body.truncated).toBe(true);
        expect(body.size).toBe(120_000);
        expect(long.startsWith(body.text as string)).toBe(true);
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        expect(JSON.stringify(text).length).toBeLessThan(45_000);
      },
    );
  });

  test.each<[string, unknown, string]>([
    ["글이 아닌 파일", file(new Uint8Array([137, 80, 78, 71, 0])), "binary"],
    ["NUL 이 든 파일", file("text\0"), "binary"],
    ["UTF-8 이 아닌 파일", file(new Uint8Array([0xc3, 0x28])), "binary"],
    ["폴더", [{ type: "file", name: "a.md" }], "directory"],
    [
      "큰 파일",
      { type: "file", encoding: "none", content: "", size: 9_000_000 },
      "too_large",
    ],
    ["서브모듈", { type: "submodule", size: 0 }, "not_a_file"],
  ])("%s 이면 까닭을 답한다", async (_name, data, reason) => {
    await run(
      tokenServer,
      (fake) => fake.on("GET", PATH, data),
      async (client) => {
        const { result, body } = await tool(client, "get_github_file", read);
        expect(result.isError).toBeUndefined();
        expect(body).toMatchObject({ text: null, truncated: false, reason });
      },
    );
  });

  test("저장소 밖으로 나가는 경로와 틀린 인자는 요청 없이 거절한다", async () => {
    await run(
      tokenServer,
      () => {},
      async (client, fake) => {
        for (const wrong of [
          { path: "" },
          { path: "/README.md" },
          { path: "guide//a.txt" },
          { path: "../../../user" },
          { path: "guide/./a.txt" },
          { path: "a\nb" },
          { path: "a".repeat(1_001) },
          { ref: "a\nb" },
          { ref: "a".repeat(256) },
          { repo: "octo" },
        ])
          await expectFailure(
            client,
            "GITHUB_INVALID_INPUT",
            "get_github_file",
            { ...read, ...wrong },
          );
        expect(fake.requests).toHaveLength(0);
      },
    );
  });

  test("없는 파일은 GITHUB_NOT_FOUND, 권한이 없으면 GITHUB_CONTENTS_PERMISSION_MISSING 이다", async () => {
    await run(
      buttonServer,
      (fake) => install(fake),
      async (client, fake) => {
        await expectFailure(
          client,
          "GITHUB_NOT_FOUND",
          "get_github_file",
          read,
        );
        fake.on("GET", PATH, {}, 403);
        const { body } = await tool(client, "get_github_file", read);
        expect(body).toMatchObject({
          error: { code: "GITHUB_CONTENTS_PERMISSION_MISSING" },
        });
      },
    );
  });
});
