import assert from "node:assert/strict";
import { test } from "node:test";
import { SHARDS } from "../run/ci-required.ts";
import {
  checkShards,
  collectFailures,
  collectJobFailures,
  githubApi,
  runJobsPath,
  latestJobs,
  publicError,
  HANDLING,
  publishFailures,
  requireMainFullCheck,
} from "./browser-ci.mjs";

test("실패 이슈는 main 의 정기 실행과 수동 실행에서만 등록한다", () => {
  const check = (GITHUB_EVENT_NAME: string, GITHUB_REF = "refs/heads/main") =>
    requireMainFullCheck({ GITHUB_EVENT_NAME, GITHUB_REF });
  check("schedule");
  check("workflow_dispatch");
  assert.throws(() => check("push"));
  assert.throws(() => check("pull_request"));
  assert.throws(() => check("workflow_dispatch", "refs/heads/other"));
});

test("실패한 job 만 재실행하면 이전 성공과 최신 재실행 결과로 판정한다", () => {
  const previous = Array.from({ length: 4 }, (_, index) => ({
    name: `browser-mobile-shard-${index + 1}`,
    run_attempt: 1,
    conclusion: index === 0 ? "failure" : "success",
  }));
  const rerun = { ...previous[0], run_attempt: 2, conclusion: "success" };
  checkShards(latestJobs([...previous, rerun]), "mobile", 4);
  assert.throws(() =>
    checkShards(
      latestJobs([...previous, { ...rerun, conclusion: "cancelled" }]),
      "mobile",
      4,
    ),
  );
});

test("필수 검사는 각 폭의 모든 shard 가 성공했을 때만 통과한다", () => {
  const jobs = Array.from({ length: 4 }, (_, index) => ({
    name: `browser-mobile-shard-${index + 1}`,
    conclusion: "success",
  }));
  jobs.push({ name: "browser-desktop-shard-1", conclusion: "failure" });
  checkShards(jobs, "mobile", 4);
  for (const conclusion of ["failure", "cancelled", "skipped", null]) {
    assert.throws(() =>
      checkShards([{ ...jobs[0], conclusion }, ...jobs.slice(1)], "mobile", 4),
    );
  }
  assert.throws(() => checkShards(jobs.slice(1), "mobile", 4));
  assert.throws(() => checkShards([...jobs, jobs[0]], "mobile", 4));
});

test("각 화면 폭에서 마지막 shard가 실패하거나 누락되면 통과하지 않는다", () => {
  for (const [project, total] of Object.entries(SHARDS)) {
    const jobs = Array.from({ length: total }, (_, index) => ({
      name: `browser-${project}-shard-${index + 1}`,
      conclusion: "success",
    }));
    checkShards(jobs, project, total);
    assert.throws(() => checkShards(jobs.slice(0, -1), project, total));
    jobs[total - 1].conclusion = "failure";
    assert.throws(() => checkShards(jobs, project, total));
  }
});

function report(status = "unexpected") {
  return {
    suites: [
      {
        title: "chat.spec.ts",
        suites: [
          {
            title: "대화",
            specs: [
              {
                title: "응답을 표시한다",
                file: "chat.spec.ts",
                tests: [
                  {
                    status,
                    results: [
                      {
                        status: "failed",
                        error: {
                          message:
                            "TimeoutError: 대기 실패\n두 번째 오류\n세 번째 오류",
                        },
                      },
                    ],
                  },
                ],
              },
            ],
          },
        ],
      },
    ],
  };
}

test("잘린 JSON, 누락 결과, 기동 실패가 다른 shard 의 실패 집계를 막지 않는다", async () => {
  const jobs = [1, 2, 3, 4].map((shard) => ({
    name: `browser-mobile-shard-${shard}`,
    conclusion: "failure",
  }));
  const failures = await collectJobFailures(jobs, async (filename: string) => {
    if (filename.endsWith("1.json")) return JSON.parse("{");
    if (filename.endsWith("2.json")) throw new Error("missing");
    if (filename.endsWith("3.json"))
      return { errors: [{ message: "Error: 전역 설정 실패" }] };
    return report();
  });
  assert.deepEqual(
    failures.map((failure: { file: string }) => failure.file),
    ["shard-1-setup", "shard-2-setup", "shard-3-setup", "chat.spec.ts"],
  );
  assert.equal(failures[2].error, "Error: 전역 설정 실패");
});

test("failure 와 timed_out 만 이슈로 모으고 취소와 건너뜀은 모으지 않는다", async () => {
  const jobs = [
    { name: "browser-mobile-shard-1", conclusion: "cancelled" },
    { name: "browser-mobile-shard-2", conclusion: "failure" },
    { name: "browser-desktop-shard-1", conclusion: "success" },
    { name: "browser-desktop-shard-2", conclusion: "skipped" },
    { name: "browser-desktop-shard-3", conclusion: "neutral" },
    { name: "browser-desktop-shard-4", conclusion: "action_required" },
    { name: "browser-desktop-shard-5", conclusion: "timed_out" },
  ];
  const failures = await collectJobFailures(jobs, async () => {
    throw new Error("missing");
  });
  assert.deepEqual(
    failures.map((failure: { file: string }) => failure.file),
    ["shard-2-setup", "shard-5-setup"],
  );
  assert.deepEqual(
    await collectJobFailures(jobs.slice(0, 1), async () => report()),
    [],
  );
});

test("서버 없는 spec 의 실패는 보고서가 적은 폭으로 모으고 보고서가 없어도 남긴다", async () => {
  const jobs = [{ name: "browser-pure", conclusion: "failure" }];
  const pure = report();
  Object.assign(pure.suites[0].suites[0].specs[0].tests[0], {
    projectName: "mobile",
  });
  const read: string[] = [];
  const failures = await collectJobFailures(jobs, async (filename: string) => {
    read.push(filename);
    return pure;
  });
  assert.deepEqual(read, ["browser-report-pure.json"]);
  assert.deepEqual(
    failures.map((failure: { file: string; project: string }) => [
      failure.file,
      failure.project,
    ]),
    [["chat.spec.ts", "mobile"]],
  );
  const missing = await collectJobFailures(jobs, async () => {
    throw new Error("missing");
  });
  assert.deepEqual(
    missing.map((failure: { file: string; project: string }) => [
      failure.file,
      failure.project,
    ]),
    [["pure-setup", "pure"]],
  );
});

test("중첩된 JSON 에서 실패한 테스트와 첫 오류 두 줄만 모은다", () => {
  assert.deepEqual(collectFailures(report(), "mobile"), [
    {
      file: "chat.spec.ts",
      project: "mobile",
      title: "chat.spec.ts › 대화 › 응답을 표시한다",
      error: "TimeoutError: 대기 실패\n두 번째 오류",
    },
  ]);
  assert.equal(collectFailures(report("expected"), "mobile").length, 0);
  assert.equal(collectFailures(report("flaky"), "mobile").length, 1);
});

test("공개 오류에서 주소, 절대 경로, 인증값, 인용값을 제거한다", () => {
  const error = publicError(
    "\u001b[31mError: https://example.invalid/private /private/data token=hidden 'private-value'\u001b[0m",
  );
  for (const value of [
    "example.invalid",
    "/private/data",
    "hidden",
    "private-value",
    "\u001b",
  ]) {
    assert.equal(error.includes(value), false);
  }
  const absolute = report();
  absolute.suites[0].suites[0].specs[0].file = "/private/chat.spec.ts";
  assert.throws(() => collectFailures(absolute, "mobile"));
});

/** 이슈 게시가 GitHub API 에 보내는 본문이다. */
type LabelBody = { name: string; color: string; description: string };
type CommentBody = { body: string };
type IssueBody = { title: string; labels: string[]; body: string };

test("동일 spec 은 열린 이슈에 재발 횟수를 남기고 실행 재시도는 중복 게시하지 않는다", async () => {
  const issues: (IssueBody & { number: number })[] = [];
  const comments: CommentBody[] = [];
  const posts: string[] = [];
  let labels: LabelBody[] = [];
  const api = async (
    method: string,
    path: string,
    body?: LabelBody | CommentBody | IssueBody,
  ) => {
    if (method === "GET") {
      if (path.includes("/labels?")) return labels;
      if (path.includes("/comments?")) return [...comments];
      return [...issues];
    }
    posts.push(path);
    if (path.endsWith("/labels")) {
      assert.ok(body && "name" in body);
      labels = [body];
    }
    if (path.endsWith("/comments")) {
      assert.ok(body && "body" in body);
      comments.push(body);
    }
    if (path.endsWith("/issues")) {
      assert.ok(body && "title" in body);
      const issue = { ...body, number: issues.length + 1 };
      issues.push(issue);
      return issue;
    }
    return body;
  };
  const context = {
    repository: "example/repo",
    serverUrl: "https://github.com",
    runId: "1",
    attempt: "1",
  };
  const failures = collectFailures(report(), "mobile");
  await publishFailures(
    [...failures, { ...failures[0], title: "다른 테스트" }],
    api,
    context,
  );
  assert.equal(issues.length, 1);
  assert.equal(issues[0].title, "mobile: chat.spec.ts");
  assert.ok(issues[0].body.endsWith(HANDLING));
  assert.equal(posts.filter((path) => path.endsWith("/issues")).length, 1);
  await publishFailures(failures, api, context);
  assert.equal(comments.length, 0);
  // 옛 제목으로 열린 이슈도 marker 로 찾아 새 이슈를 만들지 않고 재발로 남긴다.
  issues[0].title = "[브라우저 실패] mobile: chat.spec.ts";
  await publishFailures(failures, api, { ...context, runId: "2" });
  assert.equal(comments.length, 1);
  assert.match(comments[0].body, /재발 2회/);
  assert.equal(comments[0].body.includes(HANDLING), false);
  await publishFailures(failures, api, { ...context, runId: "2" });
  assert.equal(comments.length, 1);
  await publishFailures(failures, api, { ...context, runId: "3" });
  assert.match(comments[1].body, /재발 3회/);
  await publishFailures(collectFailures(report(), "desktop"), api, context);
  assert.equal(issues.length, 2);
});

test("API 의 모든 페이지를 읽고 HTTP 실패를 성공으로 처리하지 않는다", async () => {
  let calls = 0;
  const api = githubApi("test-token", async () => {
    calls += 1;
    return new Response(JSON.stringify({ jobs: [{ name: String(calls) }] }), {
      headers:
        calls === 1
          ? { link: '<https://api.github.com/next>; rel="next"' }
          : {},
    });
  });
  assert.equal((await api("GET", "jobs")).length, 2);
  const failed = githubApi(
    "test-token",
    async () => new Response("failure", { status: 403 }),
  );
  await assert.rejects(() => failed("GET", "jobs"), /403/);
});

test("작업 목록은 마지막 시도만 작은 쪽으로 나눠 읽는다", () => {
  const path = runJobsPath("owner/repo", "7");
  const query = new URL(`https://api.github.com/${path}`).searchParams;
  assert.equal(query.get("filter"), "latest");
  assert.ok(Number(query.get("per_page")) <= 50);
});

test("GET 의 5xx 는 다시 시도하고 쓰기 요청과 4xx 는 다시 보내지 않는다", async () => {
  const waits: number[] = [];
  const wait = async (ms: number) => {
    waits.push(ms);
  };
  let calls = 0;
  const flaky = githubApi(
    "test-token",
    async () => {
      calls += 1;
      if (calls <= 2) return new Response("bad gateway", { status: 502 });
      return new Response(JSON.stringify({ jobs: [{ name: "a" }] }), {
        headers:
          calls === 3
            ? { link: '<https://api.github.com/next>; rel="next"' }
            : {},
      });
    },
    wait,
  );
  assert.equal((await flaky("GET", "jobs")).length, 2);
  assert.equal(calls, 4);
  assert.equal(waits.length, 2);

  let down = 0;
  const alwaysDown = githubApi(
    "test-token",
    async () => {
      down += 1;
      return new Response("bad gateway", { status: 502 });
    },
    wait,
  );
  await assert.rejects(() => alwaysDown("GET", "jobs"), /502/);
  assert.equal(down, 4);

  let posts = 0;
  const post = githubApi(
    "test-token",
    async () => {
      posts += 1;
      return new Response("bad gateway", { status: 502 });
    },
    wait,
  );
  await assert.rejects(() => post("POST", "issues", {}), /502/);
  assert.equal(posts, 1);

  let forbidden = 0;
  const denied = githubApi(
    "test-token",
    async () => {
      forbidden += 1;
      return new Response("failure", { status: 403 });
    },
    wait,
  );
  await assert.rejects(() => denied("GET", "jobs"), /403/);
  assert.equal(forbidden, 1);
});
