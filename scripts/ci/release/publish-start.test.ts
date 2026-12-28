import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import test from "node:test";
import {
  type Api,
  type ChangedFile,
  check,
  decide,
  needsPublish,
  type Run,
  runsPath,
  start,
} from "./publish-start.ts";

const run = (id: number, head_sha: string, more: Partial<Run> = {}): Run => ({
  id,
  head_sha,
  head_branch: "main",
  event: "push",
  status: "completed",
  conclusion: "success",
  run_attempt: 1,
  html_url: `https://run/${id}`,
  ...more,
});
/** push 때 생겨 건너뛴 게시 실행. */
const waiting = (id: number, sha: string) =>
  run(id, sha, { conclusion: "skipped" });
const publishing = (id: number, sha: string, status = "in_progress") =>
  run(id, sha, { status, conclusion: null, run_attempt: 2 });
const published = (id: number, sha: string) => run(id, sha, { run_attempt: 2 });
const started = (ci: Run[], publish: Run[]) => {
  const decision = decide(ci, publish);
  return decision.start
    ? { sha: decision.run.head_sha, base: decision.base }
    : null;
};

test("main push 실행만 조회한다", () => {
  assert.equal(
    runsPath("o/r", "ci.yml", "abc"),
    "repos/o/r/actions/workflows/ci.yml/runs?head_sha=abc&event=push&branch=main&per_page=100",
  );
  assert.equal(
    runsPath("o/r", "publish-images.yml"),
    "repos/o/r/actions/workflows/publish-images.yml/runs?event=push&branch=main&per_page=100",
  );
});

test("CI 가 도는 사이 더 새 커밋이 쌓여도 통과한 커밋을 게시한다", () => {
  // 2026-12-28 에 배포가 멈춘 상황이다. b 가 통과했을 때 c 는 취소됐고 d 는 기다린다.
  const ci = [
    run(14, "d", { status: "pending", conclusion: null }),
    run(13, "c", { conclusion: "cancelled" }),
    run(12, "b"),
    run(11, "a"),
  ];
  const publish = [
    waiting(24, "d"),
    waiting(23, "c"),
    waiting(22, "b"),
    published(21, "a"),
  ];
  assert.deepEqual(started(ci, publish), { sha: "b", base: "a" });
  // 갓 생긴 더 새 커밋의 첫 시도는 아직 건너뛰기 전이어도 게시로 세지 않는다.
  const fresh = run(25, "e", { status: "queued", conclusion: null });
  assert.deepEqual(started(ci, [fresh, ...publish]), { sha: "b", base: "a" });
});

test("PR, 포크, 정기와 수동 실행의 CI 와 통과하지 않은 CI 로는 게시하지 않는다", () => {
  for (const more of [
    { event: "pull_request" },
    { event: "schedule" },
    { event: "workflow_dispatch" },
    { head_branch: "topic" },
    { conclusion: "failure" },
    { conclusion: "cancelled" },
    { conclusion: "skipped" },
    { status: "in_progress", conclusion: null },
  ])
    assert.equal(
      started([run(11, "a", more)], [waiting(21, "a")]),
      null,
      JSON.stringify(more),
    );
});

test("이미 게시했거나 하고 있는 커밋과, 더 새 게시가 담은 옛 커밋은 다시 게시하지 않는다", () => {
  const ci = [run(11, "a")];
  assert.equal(started(ci, [published(21, "a")]), null);
  for (const status of ["queued", "pending", "in_progress"])
    assert.equal(started(ci, [publishing(21, "a", status)]), null, status);
  // 옛 커밋의 CI 를 사람이 다시 돌려 통과시켜도 새 게시 뒤에 옛 이미지를 달지 않는다.
  assert.equal(started(ci, [published(22, "b"), waiting(21, "a")]), null);
  assert.equal(started(ci, [publishing(22, "b"), waiting(21, "a")]), null);
});

test("실패하거나 밀려난 게시는 게시한 것으로 세지 않아 다시 시작한다", () => {
  for (const conclusion of ["failure", "cancelled"]) {
    const ended = run(21, "a", { conclusion, run_attempt: 2 });
    assert.deepEqual(
      started([run(11, "a")], [ended]),
      { sha: "a", base: null },
      conclusion,
    );
    assert.deepEqual(
      started([run(12, "b")], [waiting(22, "b"), ended, published(20, "z")]),
      { sha: "b", base: "z" },
      conclusion,
    );
  }
});

test("통과한 커밋의 게시 실행이 없으면 조용히 넘기지 않는다", () => {
  assert.throws(() => decide([run(11, "a")], []), /게시 실행이 없다/);
});

test("앞서 게시한 커밋 뒤로 문서만 바뀌었을 때만 게시하지 않는다", () => {
  const files = (...names: string[]): ChangedFile[] =>
    names.map((filename) => ({ filename }));
  const docs = [
    "docs/adr/a.png",
    "tasks/a/plan.png",
    "backend/docs/a.png",
    "web/docs/a.png",
    "hermes/docs/a.png",
    "browser/docs/a.png",
    "connectors/docs/a.png",
    "connectors/gmail/docs/a.png",
    "connectors/changes/gmail/search.minor.md",
    ".github/workflows/browser-image.yml",
    "LICENSE",
    "README.md",
    "web/README.md",
    "README.en.md",
    "AGENTS.md",
    "hermes/CLAUDE.md",
  ];
  assert.equal(needsPublish(files(...docs)), false);
  assert.equal(needsPublish([]), false);
  for (const code of [
    "backend/app/src/main/java/A.java",
    "browser/server.ts",
    "connectors/gmail/skills/gmail/SKILL.md",
    "connectors/gmail/src/docs/a.ts",
    "hermes/bundle.sh",
    ".github/workflows/ci.yml",
    "new-file",
  ])
    assert.equal(needsPublish(files(...docs, code)), true, code);
  // 코드를 문서 자리로 옮긴 것도 코드가 바뀐 것이다.
  assert.equal(
    needsPublish([{ filename: "docs/a.png", previous_filename: "web/a.ts" }]),
    true,
  );
  // 비교 API 는 300개까지만 낸다. 나머지에 코드가 있을 수 있다.
  const many = Array.from({ length: 300 }, (_, i) => `docs/${i}.png`);
  assert.equal(needsPublish(files(...many)), true);
});

/** 목록과 비교 결과를 주고, 다시 돌린 실행의 번호를 모은다. */
function fake(
  ci: Run[],
  publish: Run[],
  files: string[] = ["web/a.ts"],
  rerun: (id: number) => void = () => {},
) {
  const calls: string[] = [];
  const api: Api = async (method, path) => {
    calls.push(`${method} ${path}`);
    if (path.includes("/workflows/ci.yml/")) return { workflow_runs: ci };
    if (path.includes("/workflows/publish-images.yml/"))
      return { workflow_runs: publish };
    if (path.includes("/compare/"))
      return { files: files.map((filename) => ({ filename })) };
    const id = Number(/runs\/(\d+)/.exec(path)?.[1]);
    if (method === "POST") return rerun(id);
    return publish.find((item) => item.id === id);
  };
  return { api, calls, posts: () => calls.filter((c) => c.startsWith("POST")) };
}

test("통과한 커밋의 게시 실행을 다시 돌리고, 문서만 바뀌었으면 돌리지 않는다", async () => {
  const finished = run(12, "b");
  // 방금 끝난 CI 가 목록에는 아직 도는 중으로 나와도 시작한다.
  const late = [run(12, "b", { status: "in_progress", conclusion: null })];
  const publish = [waiting(22, "b"), published(20, "z")];
  const code = fake(late, publish);
  assert.match(await start(code.api, "o/r", finished), /게시를 시작했다/);
  assert.deepEqual(code.posts(), ["POST repos/o/r/actions/runs/22/rerun"]);
  // 취소된 커밋까지 담도록 앞 커밋이 아니라 앞서 게시한 커밋과 비교한다.
  assert.ok(
    code.calls.includes("GET repos/o/r/compare/z...b?per_page=1"),
    code.calls.join("\n"),
  );
  const docs = fake(late, publish, ["docs/a.png"]);
  assert.match(await start(docs.api, "o/r", finished), /문서만 바뀌었다/);
  assert.deepEqual(docs.posts(), []);
  // 앞서 게시한 커밋을 찾지 못하면 비교하지 않고 게시한다.
  const first = fake(late, [waiting(22, "b")], ["docs/a.png"]);
  await start(first.api, "o/r", finished);
  assert.equal(first.posts().length, 1);
});

test("겹쳐 뜬 다른 시작이 먼저 돌렸으면 통과하고, 다른 까닭의 거절은 실패로 드러낸다", async () => {
  const finished = run(12, "b");
  const publish = [waiting(22, "b")];
  const taken = fake([finished], publish, [], () => {
    publish[0] = publishing(22, "b", "queued");
    throw new Error("403");
  });
  assert.match(await start(taken.api, "o/r", finished), /먼저 게시를 돌렸다/);
  const refused = fake([finished], [waiting(22, "b")], [], () => {
    throw new Error("403");
  });
  await assert.rejects(start(refused.api, "o/r", finished), /403/);
});

test("게시 job 은 자기 커밋의 main CI 가 통과했을 때만 넘어간다", async () => {
  const noSleep = async () => {};
  const ok = fake([run(12, "b")], []);
  assert.equal((await check(ok.api, "o/r", "b", 22, noSleep)).id, 12);
  assert.match(ok.calls[1], /ci\.yml\/runs\?head_sha=b&event=push&branch=main/);
  for (const ci of [
    [],
    [run(12, "b", { conclusion: "failure" })],
    [run(12, "b", { conclusion: "cancelled" })],
    [run(12, "b", { event: "workflow_dispatch" })],
    [run(12, "other")],
    // 다시 돌린 뒤의 결과가 아니라 가장 새 실행의 결과를 본다.
    [run(12, "b"), run(13, "b", { conclusion: "failure" })],
  ])
    await assert.rejects(
      check(fake(ci, []).api, "o/r", "b", 22, noSleep),
      /통과하지 않아 게시하지 않는다/,
    );
  // 끝난 CI 가 목록에 늦게 나오면 잠깐 기다린다.
  const late = [run(12, "b", { status: "in_progress", conclusion: null })];
  const found = await check(fake(late, []).api, "o/r", "b", 22, async () => {
    late[0] = run(12, "b");
  });
  assert.equal(found.id, 12);
});

test("사람이 옛 커밋의 게시를 다시 돌려도 더 새 커밋을 게시한 뒤에는 멈춘다", async () => {
  const ci = [run(12, "b")];
  const again = publishing(22, "b");
  const on = (...others: Run[]) =>
    check(fake(ci, [again, ...others]).api, "o/r", "b", 22, async () => {});
  await assert.rejects(on(published(23, "c")), /더 새 커밋을 이미 게시해/);
  // 뒤에서 기다리는 새 게시와 앞서 끝난 옛 게시는 순서를 뒤집지 않는다.
  await on(publishing(23, "c", "pending"), waiting(24, "d"));
  await on(published(21, "a"));
});

test("첫 시도가 아직 끝나지 않아 다시 돌리지 못하면 실패로 드러낸다", async () => {
  const stuck = run(22, "b", { status: "queued", conclusion: null });
  const { api, posts } = fake([run(12, "b")], [stuck], [], () => {
    throw new Error("403");
  });
  await assert.rejects(start(api, "o/r", run(12, "b")), /403/);
  assert.equal(posts().length, 1);
});

const workflow = readFileSync(".github/workflows/publish-start.yml", "utf8");

test("main push 의 CI 가 성공으로 끝났을 때만 시작하고, 다시 돌리는 권한은 이 job 만 갖는다", () => {
  assert.match(
    workflow,
    /^on:\n {2}workflow_run:\n {4}workflows: \[CI\]\n {4}types: \[completed\]\n {4}branches: \[main\]\n\npermissions: \{\}$/m,
  );
  const condition = /^ {4}if: >-\n((?: {6}.+\n)+)/m.exec(workflow)![1];
  const starts = (event: string, conclusion: string, repository: number) =>
    new Function("github", `return ${condition.trim()};`)({
      event: {
        repository: { id: 1 },
        workflow_run: {
          event,
          conclusion,
          head_repository: { id: repository },
        },
      },
    });
  assert.equal(starts("push", "success", 1), true);
  for (const [event, conclusion, repository] of [
    ["pull_request", "success", 1],
    ["schedule", "success", 1],
    ["workflow_dispatch", "success", 1],
    ["push", "failure", 1],
    ["push", "cancelled", 1],
    ["push", "success", 2],
  ] as const)
    assert.equal(starts(event, conclusion, repository), false, event);
  assert.match(
    workflow,
    /^ {4}permissions:\n {6}contents: read\n {6}actions: write\n {4}steps:/m,
  );
  // 기다리던 시작이 밀려나 사라지지 않게 묶음을 두지 않는다.
  assert.doesNotMatch(workflow, /^\s*concurrency:/m);
  assert.match(
    workflow,
    /CI_RUN: \$\{\{ toJSON\(github\.event\.workflow_run\) \}\}\n {8}run: node scripts\/ci\/release\/publish-start\.ts start\n/,
  );
});

test("check 명령은 GITHUB_RUN_ID 를 지금 게시 실행의 번호로 넘긴다", () => {
  // GitHub 대신 답한다. 24번 게시가 성공한 목록이고 CI 는 b 의 통과를 돌려준다.
  const stub = `globalThis.fetch = async (url) => new Response(JSON.stringify({
    workflow_runs: String(url).includes("publish-images.yml")
      ? [${JSON.stringify(published(24, "c"))}]
      : [${JSON.stringify(run(12, "b"))}],
  }));`;
  const checked = (runId: string) =>
    execFileSync(
      process.execPath,
      [
        "--import",
        `data:text/javascript,${encodeURIComponent(stub)}`,
        "scripts/ci/release/publish-start.ts",
        "check",
      ],
      {
        env: {
          ...process.env,
          GITHUB_REPOSITORY: "o/r",
          GITHUB_SHA: "b",
          GITHUB_RUN_ID: runId,
          GH_TOKEN: "test",
        },
        encoding: "utf8",
        stdio: "pipe",
      },
    );
  assert.match(checked("25"), /CI 가 통과했다: https:\/\/run\/12/);
  assert.throws(() => checked("23"), /더 새 커밋을 이미 게시해/);
});

test("부르는 명령이 아니면 실패한다", () => {
  assert.throws(() =>
    execFileSync(
      process.execPath,
      ["scripts/ci/release/publish-start.ts", "other"],
      { env: { ...process.env, GITHUB_REPOSITORY: "o/r" }, stdio: "pipe" },
    ),
  );
});
