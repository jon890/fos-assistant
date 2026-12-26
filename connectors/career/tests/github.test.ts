import { describe, expect, test } from "bun:test";
import { CareerError, type FetchLike } from "../src/errors.ts";
import { GithubProfileRepo } from "../src/github.ts";

// 저장소는 token 의 계정 이름으로 정한다. 운영 설정으로 받지 않는다.
const login = "octo-example";
const repo = `${login}/${login}`;
const token = "g".repeat(40);
const userUrl = "https://api.github.com/user";
const base = `https://api.github.com/repos/${repo}`;

// 대역 GitHub 이 받는 요청 본문이다. blob, tree, 커밋, branch 이동이 쓰는 칸을 함께 둔다.
type GitBody = {
  content?: string;
  encoding?: string;
  base_tree?: string;
  tree?: string | { path: string; mode: string; type: string; sha: string }[];
  message?: string;
  parents?: string[];
  sha?: string;
  force?: boolean;
};
type Call = {
  method: string;
  url: string;
  init: RequestInit | undefined;
  body: GitBody | undefined;
};
type Route = (call: Call) => Response | undefined;

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status });

function harness(
  routes: Record<string, Route | Response>,
  user: Route | Response = () => json({ login }),
) {
  const calls: Call[] = [];
  const fetchImpl: FetchLike = async (input, init) => {
    const call = {
      method: init?.method ?? "GET",
      url: String(input),
      init,
      body:
        init?.body === undefined ? undefined : JSON.parse(String(init.body)),
    };
    calls.push(call);
    const key = `${call.method} ${call.url}`;
    const route = key === `GET ${userUrl}` ? user : routes[key];
    const response = typeof route === "function" ? route(call) : route;
    if (!response) throw new Error(`unexpected request ${key}`);
    return response;
  };
  return { calls, github: new GithubProfileRepo({ token }, fetchImpl) };
}

// 검토한 커밋과 다른 사람이 뒤에 올린 커밋을 구분하는 가상 SHA다.
const headA = "a".repeat(40);
const headB = "b".repeat(40);
const reviewed = { branch: "main", head: headA };

const step = {
  user: `GET ${userUrl}`,
  repo: `GET ${base}`,
  ref: `GET ${base}/git/ref/heads/main`,
  commit: `GET ${base}/git/commits/${headA}`,
  blob: `POST ${base}/git/blobs`,
  tree: `POST ${base}/git/trees`,
  newCommit: `POST ${base}/git/commits`,
  move: `PATCH ${base}/git/refs/heads/main`,
};

function commitRoutes(
  treeSha = "new-tree-sha",
): Record<string, Route | Response> {
  return {
    [step.repo]: () => json({ default_branch: "main" }),
    [step.ref]: () => json({ object: { sha: headA } }),
    [step.commit]: () => json({ tree: { sha: "base-tree-sha" } }),
    [step.blob]: () => json({ sha: "readme-blob" }, 201),
    [step.tree]: () => json({ sha: treeSha }, 201),
    [step.newCommit]: () => json({ sha: "new-commit-sha" }, 201),
    [step.move]: () => json({ object: { sha: "new-commit-sha" } }),
  };
}

const files = "# 프로필\n합성 README 입니다.\n";
const message = "docs: 프로필 README 를 갱신한다";

async function codeOf(promise: Promise<unknown>): Promise<string> {
  try {
    await promise;
  } catch (error) {
    expect(error).toBeInstanceOf(CareerError);
    return (error as CareerError).code;
  }
  throw new Error("expected a CareerError");
}

function expectGithubOnly(calls: Call[]) {
  for (const call of calls) {
    expect({ url: call.url, host: new URL(call.url).host }).toEqual({
      url: call.url,
      host: "api.github.com",
    });
    expect({ url: call.url, redirect: call.init?.redirect }).toEqual({
      url: call.url,
      redirect: "error",
    });
    const headers = call.init?.headers as Record<string, string>;
    expect(headers.Authorization).toBe(`Bearer ${token}`);
    expect(headers.Accept).toBe("application/vnd.github+json");
    expect(headers["X-GitHub-Api-Version"]).toBe("2022-11-28");
    expect(headers["User-Agent"]).toBe("fos-career-connector");
  }
}

describe("read", () => {
  const readme = "# 안녕하세요\n한글 README 입니다. ✓\n";
  // GitHub 응답처럼 base64에 줄바꿈을 넣는다.
  const encoded = Buffer.from(readme, "utf8")
    .toString("base64")
    .replace(/(.{20})/g, "$1\n");

  test("README 의 base64 를 줄바꿈과 함께 받아 UTF-8 글로 푼다", async () => {
    const { calls, github } = harness({
      [step.repo]: json({ default_branch: "main" }),
      [step.ref]: json({ object: { sha: headA } }),
      [`GET ${base}/contents/README.md?ref=${headA}`]: json({
        content: encoded,
        encoding: "base64",
      }),
    });
    expect(encoded).toContain("\n");
    expect(await github.read()).toEqual({
      repo,
      branch: "main",
      head: headA,
      readme,
    });
    expectGithubOnly(calls);
  });

  test("branch 의 끝 커밋을 먼저 읽고 README 를 그 SHA 로 읽어, 낸 head 와 파일이 같은 스냅샷이다", async () => {
    // 브랜치 조회 직후 B로 옮겨진다. 브랜치 이름으로 파일을 읽으면 B의 내용을 받는다.
    let moved = false;
    const readmeAt = (text: string) =>
      json({
        content: Buffer.from(text, "utf8").toString("base64"),
        encoding: "base64",
      });
    const { calls, github } = harness({
      [step.repo]: json({ default_branch: "main" }),
      [step.ref]: () => {
        const sha = moved ? headB : headA;
        moved = true;
        return json({ object: { sha } });
      },
      [`GET ${base}/contents/README.md?ref=${headA}`]: () => readmeAt("# A\n"),
      [`GET ${base}/contents/README.md?ref=${headB}`]: () => readmeAt("# B\n"),
    });
    expect(await github.read()).toEqual({
      repo,
      branch: "main",
      head: headA,
      readme: "# A\n",
    });
    expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
      step.user,
      step.repo,
      step.ref,
      `GET ${base}/contents/README.md?ref=${headA}`,
    ]);
  });

  test("README 가 404 면 readme 가 null 이다", async () => {
    const { github } = harness({
      [step.repo]: json({ default_branch: "main" }),
      [step.ref]: json({ object: { sha: headA } }),
      [`GET ${base}/contents/README.md?ref=${headA}`]: json(
        { message: "Not Found" },
        404,
      ),
    });
    expect(await github.read()).toEqual({
      repo,
      branch: "main",
      head: headA,
      readme: null,
    });
  });

  test("저장소 조회의 404 는 오류이고 CAREER_GITHUB_FORBIDDEN 이다", async () => {
    const { github } = harness({
      [step.repo]: json({ message: "Not Found" }, 404),
    });
    expect(await codeOf(github.read())).toBe("CAREER_GITHUB_FORBIDDEN");
  });
});

describe("commitProfile", () => {
  test("Git Data API 일곱 요청을 차례로 보내 README 한 파일을 커밋 하나로 올린다", async () => {
    const { calls, github } = harness(commitRoutes());
    const result = await github.commitProfile(files, message, reviewed);
    expect(result).toEqual({
      changed: true,
      commitSha: "new-commit-sha",
      branch: "main",
    });
    expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
      step.user,
      step.repo,
      step.ref,
      step.commit,
      step.blob,
      step.tree,
      step.newCommit,
      step.move,
    ]);
    expect(calls[4]!.body).toEqual({ content: files, encoding: "utf-8" });
    expect(calls[5]!.body).toEqual({
      base_tree: "base-tree-sha",
      tree: [
        { path: "README.md", mode: "100644", type: "blob", sha: "readme-blob" },
      ],
    });
    expect(calls[6]!.body).toEqual({
      message,
      tree: "new-tree-sha",
      parents: [headA],
    });
    expect(calls[7]!.body).toEqual({ sha: "new-commit-sha", force: false });
    expectGithubOnly(calls);
  });

  test("새 tree 가 지금 tree 와 같으면 커밋과 branch 이동 없이 changed 가 false 다", async () => {
    const { calls, github } = harness(commitRoutes("base-tree-sha"));
    const result = await github.commitProfile(files, message, reviewed);
    expect(result).toEqual({
      changed: false,
      commitSha: headA,
      branch: "main",
    });
    expect(calls).toHaveLength(6);
    expect(calls.some((call) => call.method === "PATCH")).toBe(false);
  });

  test("A 를 검토한 뒤 B 가 커밋되면 CAREER_GITHUB_STALE_REVIEW 이고 원격 쓰기가 0회다", async () => {
    const routes = commitRoutes();
    routes[step.ref] = () => json({ object: { sha: headB } });
    const { calls, github } = harness(routes);
    expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
      "CAREER_GITHUB_STALE_REVIEW",
    );
    expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
      step.user,
      step.repo,
      step.ref,
    ]);
    expect(calls.filter((call) => call.method !== "GET")).toHaveLength(0);
  });

  test("검토한 뒤 기본 branch 가 바뀌면 새 branch 에 쓰지 않고 CAREER_GITHUB_STALE_REVIEW 다", async () => {
    const routes = commitRoutes();
    routes[step.repo] = () => json({ default_branch: "profile" });
    const { calls, github } = harness(routes);
    expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
      "CAREER_GITHUB_STALE_REVIEW",
    );
    // 검토 대상이 달라 새 브랜치는 조회도 하지 않는다.
    expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
      step.user,
      step.repo,
    ]);
  });

  test("기준이 어긋난 같은 요청을 다시 실행해도 최신 head 로 옮겨 쓰지 않는다", async () => {
    const routes = commitRoutes();
    routes[step.ref] = () => json({ object: { sha: headB } });
    routes[`GET ${base}/git/commits/${headB}`] = () =>
      json({ tree: { sha: "tree-b-sha" } });
    const { calls, github } = harness(routes);
    for (let attempt = 0; attempt < 2; attempt++)
      expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
        "CAREER_GITHUB_STALE_REVIEW",
      );
    expect(calls.filter((call) => call.method !== "GET")).toHaveLength(0);
    // B에서 고친 초안은 B를 기준으로 다시 승인해야 한다.
    const adjusted = await github.commitProfile(files, message, {
      branch: "main",
      head: headB,
    });
    expect(adjusted).toEqual({
      changed: true,
      commitSha: "new-commit-sha",
      branch: "main",
    });
    const commit = calls.find(
      (call) => call.method === "POST" && call.url === `${base}/git/commits`,
    );
    expect(commit!.body!.parents).toEqual([headB]);
  });

  test("검토 기준은 맞았지만 PATCH 직전에 다른 커밋이 올라오면 force 없이 CAREER_GITHUB_CONFLICT 다", async () => {
    const routes = commitRoutes();
    routes[step.move] = () =>
      json({ message: "Update is not a fast forward" }, 422);
    const { calls, github } = harness(routes);
    expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
      "CAREER_GITHUB_CONFLICT",
    );
    const moves = calls.filter((call) => call.method === "PATCH");
    expect(moves.map((call) => call.body)).toEqual([
      { sha: "new-commit-sha", force: false },
    ]);
  });

  const failWith = (key: string, status: number) => {
    const routes = commitRoutes();
    routes[key] = () => json({ message: `github-said ${token}` }, status);
    return routes;
  };
  const failures = [
    ["branch 이동이 422", step.move, 422, "CAREER_GITHUB_CONFLICT"],
    ["branch 이동이 409", step.move, 409, "CAREER_GITHUB_CONFLICT"],
    ["tree 생성이 422", step.tree, 422, "CAREER_GITHUB_UNAVAILABLE"],
    ["blob 생성이 409", step.blob, 409, "CAREER_GITHUB_UNAVAILABLE"],
    ["저장소 조회가 429", step.repo, 429, "CAREER_GITHUB_UNAVAILABLE"],
    ["커밋 생성이 429", step.newCommit, 429, "CAREER_GITHUB_UNAVAILABLE"],
    ["branch 이동이 429", step.move, 429, "CAREER_GITHUB_UNAVAILABLE"],
    ["저장소 조회가 401", step.repo, 401, "CAREER_GITHUB_UNAUTHORIZED"],
    ["저장소 조회가 403", step.repo, 403, "CAREER_GITHUB_FORBIDDEN"],
    ["저장소 조회가 404", step.repo, 404, "CAREER_GITHUB_FORBIDDEN"],
    ["저장소 조회가 502", step.repo, 502, "CAREER_GITHUB_UNAVAILABLE"],
    ["ref 조회가 400", step.ref, 400, "CAREER_GITHUB_FORBIDDEN"],
  ] as const;
  for (const [label, key, status, code] of failures) {
    const attempts =
      key === step.repo && (status === 429 || status === 502) ? 2 : 1;
    test(`${label} 면 ${code} 이고 해당 요청을 ${attempts}회 보낸다`, async () => {
      const { calls, github } = harness(failWith(key, status));
      const error = await github
        .commitProfile(files, message, reviewed)
        .catch((e: unknown) => e);
      expect(error).toBeInstanceOf(CareerError);
      expect((error as CareerError).code).toBe(code);
      expect((error as CareerError).message).not.toContain(token);
      const failed = calls.filter(
        (call) => `${call.method} ${call.url}` === key,
      );
      expect(failed).toHaveLength(attempts);
      // 실패한 단계가 마지막 요청이어야 한다.
      expect(`${calls.at(-1)!.method} ${calls.at(-1)!.url}`).toBe(key);
    });
  }

  test("fetch 가 던지면 CAREER_GITHUB_UNAVAILABLE 이다", async () => {
    const fetchImpl: FetchLike = async () => {
      throw new Error(`timeout ${token}`);
    };
    const github = new GithubProfileRepo({ token }, fetchImpl);
    expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
      "CAREER_GITHUB_UNAVAILABLE",
    );
  });

  // 대역 GitHub 이 PATCH 를 받아 branch 를 옮긴 뒤 응답을 잃는다. 다시 읽는 ref 조회는 `recheck` 가 답한다.
  function lostAfterMove(
    lose: () => Response,
    recheck: (moved: string) => Response,
  ) {
    let current = headA;
    let moved = false;
    const routes = commitRoutes();
    routes[step.ref] = () =>
      moved ? recheck(current) : json({ object: { sha: current } });
    routes[step.move] = (call) => {
      current = call.body!.sha!;
      moved = true;
      return lose();
    };
    return harness(routes);
  }
  const thrown = () => {
    throw new Error(`socket hang up ${token}`);
  };
  const moves = (calls: Call[]) =>
    calls.filter((call) => call.method === "PATCH");

  const losses = [
    ["branch 를 옮긴 뒤 연결이 끊기고", thrown],
    [
      "branch 를 옮긴 뒤 502 로 답하고",
      () => json({ message: `bad gateway ${token}` }, 502),
    ],
  ] as const;
  for (const [label, lose] of losses) {
    test(`${label} 다시 읽지 못하면 CAREER_GITHUB_PUBLISH_UNKNOWN 이고 PATCH 는 한 번이다`, async () => {
      const { calls, github } = lostAfterMove(lose, () =>
        json({ message: "unavailable" }, 503),
      );
      const error = await github
        .commitProfile(files, message, reviewed)
        .catch((e: unknown) => e);
      expect((error as CareerError).code).toBe("CAREER_GITHUB_PUBLISH_UNKNOWN");
      expect((error as CareerError).message).not.toContain(token);
      expect(moves(calls).map((call) => call.body)).toEqual([
        { sha: "new-commit-sha", force: false },
      ]);
      // 새 커밋을 다시 만들지 않는다. 마지막 요청은 확인용 ref 조회다.
      expect(
        calls.filter(
          (call) =>
            call.method === "POST" && call.url === `${base}/git/commits`,
        ),
      ).toHaveLength(1);
      expect(`${calls.at(-1)!.method} ${calls.at(-1)!.url}`).toBe(step.ref);
    });

    test(`${label} 다시 읽은 branch 가 시도한 커밋이면 게시한 결과를 돌려준다`, async () => {
      const { calls, github } = lostAfterMove(lose, (sha) =>
        json({ object: { sha } }),
      );
      expect(await github.commitProfile(files, message, reviewed)).toEqual({
        changed: true,
        commitSha: "new-commit-sha",
        branch: "main",
      });
      expect(moves(calls)).toHaveLength(1);
    });
  }

  test("다시 읽은 branch 가 다른 커밋이어도 미게시로 단정하지 않고 CAREER_GITHUB_PUBLISH_UNKNOWN 이다", async () => {
    // 시도한 커밋이 올라간 뒤 다른 커밋이 그 위에 올라왔을 수 있다.
    for (const other of [headA, headB]) {
      const { calls, github } = lostAfterMove(thrown, () =>
        json({ object: { sha: other } }),
      );
      expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
        "CAREER_GITHUB_PUBLISH_UNKNOWN",
      );
      expect(moves(calls)).toHaveLength(1);
    }
  });

  test("다시 읽는 조회도 연결이 끊기면 CAREER_GITHUB_PUBLISH_UNKNOWN 이다", async () => {
    const { calls, github } = lostAfterMove(thrown, thrown);
    expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
      "CAREER_GITHUB_PUBLISH_UNKNOWN",
    );
    expect(moves(calls)).toHaveLength(1);
  });

  test("branch 를 옮기기 전 단계의 통신 실패와 5xx 는 지금처럼 CAREER_GITHUB_UNAVAILABLE 이고 branch 를 옮기지 않는다", async () => {
    for (const key of [
      step.repo,
      step.ref,
      step.commit,
      step.blob,
      step.tree,
      step.newCommit,
    ]) {
      for (const fail of [
        thrown,
        () => json({ message: "bad gateway" }, 502),
      ]) {
        const routes = commitRoutes();
        routes[key] = fail;
        const { calls, github } = harness(routes);
        expect({
          key,
          code: await codeOf(github.commitProfile(files, message, reviewed)),
        }).toEqual({
          key,
          code: "CAREER_GITHUB_UNAVAILABLE",
        });
        expect(moves(calls)).toHaveLength(0);
      }
    }
  });

  test("성공 상태인데 필요한 칸이 없으면 CAREER_INVALID_RESPONSE 다", async () => {
    const routes = commitRoutes();
    routes[step.ref] = () => json({ object: {} });
    const { github } = harness(routes);
    expect(await codeOf(github.commitProfile(files, message, reviewed))).toBe(
      "CAREER_INVALID_RESPONSE",
    );
  });
});

test("check 는 계정 조회와 저장소 조회 하나씩만 보낸다", async () => {
  const { calls, github } = harness({
    [step.repo]: json({ default_branch: "main" }),
  });
  await github.check();
  expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
    step.user,
    step.repo,
  ]);
  expectGithubOnly(calls);
});

describe("연결한 계정의 프로필 저장소", () => {
  test("token 의 계정 이름으로 <login>/<login> 저장소를 쓰고, 계정이 다르면 다른 저장소를 쓴다", async () => {
    for (const name of ["user-one", "User-Two"]) {
      const own = `https://api.github.com/repos/${name}/${name}`;
      const { calls, github } = harness(
        {
          [`GET ${own}`]: json({ default_branch: "main" }),
          [`GET ${own}/git/ref/heads/main`]: json({ object: { sha: headA } }),
          [`GET ${own}/contents/README.md?ref=${headA}`]: json(
            { message: "Not Found" },
            404,
          ),
        },
        () => json({ login: name }),
      );
      expect(await github.read()).toEqual({
        repo: `${name}/${name}`,
        branch: "main",
        head: headA,
        readme: null,
      });
      expect(
        calls.every((call) => call.url === userUrl || call.url.startsWith(own)),
      ).toBe(true);
    }
  });

  test("계정 조회는 한 도구 호출에 한 번이고 다음 호출에서 다시 읽는다", async () => {
    const { calls, github } = harness(commitRoutes());
    await github.commitProfile(files, message, reviewed);
    await github.check();
    expect(calls.filter((call) => call.url === userUrl)).toHaveLength(2);
  });

  test("저장소가 없거나 권한 밖이면 만들지 않고 CAREER_GITHUB_FORBIDDEN 에 저장소 이름을 붙인다", async () => {
    for (const status of [403, 404]) {
      const { calls, github } = harness({
        [step.repo]: json({ message: "Not Found" }, status),
      });
      const error = (await github
        .read()
        .catch((e: unknown) => e)) as CareerError;
      expect(error.code).toBe("CAREER_GITHUB_FORBIDDEN");
      expect(error.details).toEqual({ repo });
      // 저장소를 만드는 요청(POST /user/repos)을 보내지 않는다.
      expect(calls.filter((call) => call.method !== "GET")).toHaveLength(0);
    }
  });

  const userFailures = [
    [401, "CAREER_GITHUB_UNAUTHORIZED"],
    [403, "CAREER_GITHUB_FORBIDDEN"],
    [502, "CAREER_GITHUB_UNAVAILABLE"],
  ] as const;
  for (const [status, code] of userFailures) {
    test(`계정 조회가 ${status} 면 ${code} 이고 저장소를 부르지 않는다`, async () => {
      const { calls, github } = harness({}, () =>
        json({ message: `denied ${token}` }, status),
      );
      const error = (await github
        .check()
        .catch((e: unknown) => e)) as CareerError;
      expect(error.code).toBe(code);
      expect(error.details).toBeUndefined();
      expect(error.message).not.toContain(token);
      expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
        step.user,
        ...(status === 502 ? [step.user] : []),
      ]);
    });
  }

  test("계정 이름이 GitHub 계정 모양이 아니면 CAREER_INVALID_RESPONSE 이고 저장소를 부르지 않는다", async () => {
    for (const body of [
      {},
      { login: "" },
      { login: "../other" },
      { login: "a/b" },
      { login: "x".repeat(40) },
    ]) {
      const { calls, github } = harness({}, () => json(body));
      expect(await codeOf(github.check())).toBe("CAREER_INVALID_RESPONSE");
      expect(calls).toHaveLength(1);
    }
  });
});
