import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { once } from "node:events";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  utimesSync,
  writeFileSync,
} from "node:fs";
import { availableParallelism, tmpdir } from "node:os";
import { join } from "node:path";
import { text } from "node:stream/consumers";
import { after, describe, test as nodeTest, type TestContext } from "node:test";
import { Worker } from "node:worker_threads";

import { marketDays } from "./fake-plugins/gasang-securities/calendar.js";
import { asksWithMoney } from "./fake-plugins/valuation-ontology/proposals.js";
import "./shared/test-slot.ts";
import { FAKE_ACCOUNT_SEQ } from "./shared/config.ts";
import {
  backendJarGradle,
  currentHealth,
  fakePluginDeclarations,
  KEPT_IMAGES,
  lastRequestText,
  parseUpArgs,
  pruneBuildCache,
  pruneImages,
  pyYamlProblem,
  readSlotOwner,
  reattachEnv,
  recentStackImages,
  runningContainers,
  sh,
  slotMemoryProblem,
  slotOwnerProblem,
  stageFakePlugins,
  staleImages,
  startClaimed,
  tearDown,
  tryBuildLock,
  type CachePruneSteps,
  type PruneSteps,
  type TearDownSteps,
} from "./local-stack.ts";

// 테스트마다 임시 폴더와 가짜 서버가 따로라 함께 돌린다. 모아 두었다가 이 파일 끝의 describe 가 부른다.
const cases: [string, (t: TestContext) => void | Promise<void>][] = [];
const test = (...one: (typeof cases)[number]) => void cases.push(one);

const REPO_ROOT = join(import.meta.dirname, "../..");

function folder(t: TestContext): string {
  const dir = mkdtempSync(join(tmpdir(), "local-stack-owner-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function steps(calls: string[], left?: string[]): TearDownSteps {
  return {
    stopCreators: () => calls.push("stop"),
    removeBrowsers: () => calls.push("browsers"),
    removeSandboxes: () => calls.push("sandboxes"),
    composeDown: () => calls.push("compose-down"),
    leftoverNetwork: () => left,
  };
}

const owner = { branch: "feat/a", since: "2026-12-23T01:00:00.000Z" };

test("슬롯을 내릴 때 브라우저와 실행 공간을 지운 뒤에 compose 를 내린다", () => {
  const calls: string[] = [];
  tearDown("fos-local-x", steps(calls));
  assert.deepEqual(calls, ["stop", "browsers", "sandboxes", "compose-down"]);
});

test("내린 뒤에도 슬롯의 망이 남으면 붙어 있는 컨테이너 이름을 알리고 실패한다", () => {
  assert.throws(
    () => tearDown("fos-local-x", steps([], ["fos-browser-1"])),
    /fos-local-x 이 남았다.*fos-browser-1/,
  );
});

test("다른 워크트리가 돌리고 있는 슬롯은 누가 쓰는지와 전용 슬롯 방법을 알리고 막는다", (t) => {
  const other = folder(t);
  const problem = slotOwnerProblem(
    { ...owner, worktree: other },
    { worktree: folder(t), running: true, slot: "default" },
  );
  assert.ok(problem);
  assert.ok(problem.includes(other));
  assert.match(problem, /feat\/a.*2026-12-23 10:00:00 KST/);
  assert.match(problem, /--slot <이름>/);
  assert.match(problem, /--take-over/);
});

test("같은 워크트리, 내려간 슬롯, 지운 워크트리, 표시 없는 슬롯은 막지 않는다", (t) => {
  const mine = folder(t);
  const other = folder(t);
  const up = { worktree: mine, running: true, slot: "a" };
  assert.equal(slotOwnerProblem({ ...owner, worktree: mine }, up), undefined);
  assert.equal(
    slotOwnerProblem({ ...owner, worktree: other }, { ...up, running: false }),
    undefined,
  );
  assert.equal(
    slotOwnerProblem({ ...owner, worktree: join(other, "gone") }, up),
    undefined,
  );
  assert.equal(slotOwnerProblem(undefined, up), undefined);
});

test("슬롯 소유 표시가 없거나 깨졌으면 없는 것으로 읽는다", (t) => {
  const file = join(folder(t), "owner.json");
  assert.equal(readSlotOwner(file), undefined);
  writeFileSync(file, "{broken");
  assert.equal(readSlotOwner(file), undefined);
  writeFileSync(file, '{"worktree":"/w"}');
  assert.equal(readSlotOwner(file), undefined);
});

test("up 의 --take-over 는 서비스 이름과 섞여도 옵션으로 읽는다", () => {
  assert.deepEqual(parseUpArgs(["--take-over", "backend", "--no-deps"]), {
    services: ["backend"],
    noDeps: true,
    takeOver: true,
  });
  assert.equal(parseUpArgs([]).takeOver, undefined);
});

test("PyYAML 이 없으면 설치 방법을 알리고, 있으면 그냥 지나간다", () => {
  assert.match(pyYamlProblem(() => false) ?? "", /PyYAML.*pip install/);
  assert.equal(
    pyYamlProblem(() => true),
    undefined,
  );
});

test("소유 검사가 멈추면 슬롯 상태를 바꾸지 않고, 내려간 슬롯은 검사부터 잠금 안에서 한다", () => {
  const calls: string[] = [];
  const steps = (running: boolean, claim: () => void) => ({
    running,
    locked: (run: () => void) => {
      calls.push("lock");
      run();
      calls.push("unlock");
    },
    claim,
    work: () => calls.push("work"),
  });
  startClaimed(steps(false, () => calls.push("claim")));
  assert.deepEqual(calls.splice(0), ["lock", "claim", "work", "unlock"]);
  startClaimed(steps(true, () => calls.push("claim")));
  assert.deepEqual(calls.splice(0), ["claim", "work"]);
  assert.throws(
    () =>
      startClaimed(
        steps(true, () => {
          throw new Error("다른 워크트리");
        }),
      ),
    /다른 워크트리/,
  );
  assert.deepEqual(calls, []);
});

test("가짜 플러그인은 주문 준비, 승인해야 도는 주문 넣기, 주문 내역 말고는 계좌 도구가 없는 시세와 실제 도구 이름의 워크벤치를 선언한다", () => {
  const declarations = fakePluginDeclarations();
  const quotes = declarations["gasang-securities"].tools as Record<
    string,
    { risk: string; approval?: string; description: string }
  >;
  // 주문 넣기는 사용자가 승인한 뒤 Control Plane 만 부른다. 가짜 서버는 정해 둔 하나 말고는 실패로 답한다
  const { create_order: order, ...reads } = quotes;
  assert.deepEqual([order.risk, order.approval], ["FINANCIAL", "always"]);
  for (const [name, tool] of Object.entries(reads)) {
    assert.equal(tool?.risk, "READ", `${name} 의 선언이 없거나 읽기가 아니다`);
    if (!["prepare_trade", "list_orders", "get_order"].includes(name))
      assert.doesNotMatch(name, /account|holding|order|trade/);
  }
  const workbench = declarations["valuation-ontology"];
  assert.ok("submit_proposals" in (workbench.tools as object));
  assert.ok(!("headers" in workbench));
});

test("가짜 시세의 도구 설명은 토스증권 플러그인 선언과 같다", () => {
  const original = JSON.parse(
    readFileSync(
      join(REPO_ROOT, "connectors/tossinvest/assistant.json"),
      "utf-8",
    ),
  ).tools;
  const quotes = fakePluginDeclarations()["gasang-securities"].tools as object;
  for (const [name, tool] of Object.entries(quotes))
    assert.deepEqual(tool, original[name], name);
});

test("가짜 시세에 투자 가설 스킬과 주문 규칙을 가진 토스증권 스킬의 원문이 함께 설치된다", (t) => {
  const staging = folder(t);
  stageFakePlugins(staging);
  for (const file of [
    "investment-hypothesis/SKILL.md",
    "investment-hypothesis/references/after-buy.md",
    "investment-hypothesis/references/order.md",
    "investment-hypothesis/references/record.md",
    "investment-hypothesis/references/watch.md",
    "investment-study/SKILL.md",
    "tossinvest/SKILL.md",
  ])
    assert.equal(
      readFileSync(join(staging, "gasang-securities/skills", file), "utf-8"),
      readFileSync(
        join(REPO_ROOT, "connectors/tossinvest/skills", file),
        "utf-8",
      ),
    );
});

test("가짜 GitHub 은 GitHub 플러그인의 이슈 도구 선언과 스킬 원문을 그대로 쓴다", (t) => {
  const original = JSON.parse(
    readFileSync(join(REPO_ROOT, "connectors/github/assistant.json"), "utf-8"),
  ).tools;
  const tools = fakePluginDeclarations()["gasang-github"].tools as object;
  for (const [name, tool] of Object.entries(tools))
    assert.deepEqual(tool, original[name], name);
  const staging = folder(t);
  stageFakePlugins(staging);
  for (const skill of ["github", "feedback"])
    assert.equal(
      readFileSync(
        join(staging, "gasang-github/skills", skill, "SKILL.md"),
        "utf-8",
      ),
      readFileSync(
        join(REPO_ROOT, "connectors/github/skills", skill, "SKILL.md"),
        "utf-8",
      ),
    );
});

/** 서버는 이 폴더를 읽기만 해서 모든 테스트가 나눠 쓴다. */
const staged = mkdtempSync(join(tmpdir(), "local-stack-fakes-"));
after(() => rmSync(staged, { recursive: true, force: true }));
stageFakePlugins(staged);

const fakeEnv = {
  ...process.env,
  GASANG_SECURITIES_ACCOUNT_SEQ: FAKE_ACCOUNT_SEQ,
};

/** 가짜 플러그인의 서버를 새로 띄워 도구를 차례로 부르고 답을 돌려준다. 프로세스 대신 Worker 로 띄워 CPU 를 덜 쓴다. */
async function callFake(id: string, calls: [name: string, args: object][]) {
  const server = new Worker(join(staged, id, "server.js"), {
    env: fakeEnv,
    stdin: true,
    stdout: true,
    stderr: true,
  });
  const input = calls.map(([name, args], index) =>
    JSON.stringify({
      jsonrpc: "2.0",
      id: index,
      method: "tools/call",
      params: { name, arguments: args },
    }),
  );
  server.stdin!.end(`${input.join("\n")}\n`);
  const [stdout, stderr] = await Promise.all([
    text(server.stdout),
    text(server.stderr),
    once(server, "exit"),
  ]);
  const answers = stdout.trim().split("\n");
  assert.equal(answers.length, calls.length, stderr);
  return answers.map((line) => {
    const { result } = JSON.parse(line);
    return { failed: result.isError, ...JSON.parse(result.content[0].text) };
  });
}

test("가짜 플러그인의 서버는 프로세스로 띄워도 선언에 있는 도구만 답하고, 입력이 끝나면 끝난다", () => {
  for (const [id, { tools }] of Object.entries(fakePluginDeclarations())) {
    const { status, stdout, stderr } = spawnSync(
      process.execPath,
      [join(staged, id, "server.js")],
      {
        input: '{"jsonrpc":"2.0","id":0,"method":"tools/list"}\n',
        encoding: "utf-8",
        env: fakeEnv,
      },
    );
    assert.equal(status, 0, stderr);
    const names = JSON.parse(stdout).result.tools.map(
      (tool: { name: string }) => tool.name,
    );
    assert.ok(names.length > 0, id);
    for (const name of names) assert.ok(name in (tools as object), name);
  }
});

test("가짜 GitHub 은 등록과 댓글의 링크를 주고, 새로 쓴 이슈는 번호로만 읽히며, 단 댓글은 다시 읽히고, 검색은 낱말이 모두 든 이슈만 준다", async () => {
  const repo = "jon890/fos-assistant";
  const title = "표가 한 칸에 몰린다 (사용자 12-27)";
  const [
    made,
    read,
    searched,
    seeded,
    partial,
    same,
    comment,
    reread,
    label,
    away,
  ] = await callFake("gasang-github", [
    ["create_github_issue", { repo, title, body: "본문", labels: ["bug"] }],
    ["get_github_issue", { repo, number: 1000 }],
    ["search_github_issues", { repo, query: "몰린다" }],
    ["search_github_issues", { repo, query: "사진 검색" }],
    ["search_github_issues", { repo, query: "사진 png" }],
    [
      "create_github_issue",
      {
        repo,
        title:
          "내 파일에서 사진을  이름으로 찾으면 결과가 비어 있다 (사용자 12-20)",
      },
    ],
    ["add_github_issue_comment", { repo, number: 901, body: "또 겪었다" }],
    ["get_github_issue", { repo, number: 901 }],
    ["create_github_issue", { repo, title: "다른 글", labels: ["없음"] }],
    ["search_github_issues", { repo: "gasang/none" }],
  ]);
  assert.equal(made.issue.url, `https://github.com/${repo}/issues/1000`);
  assert.equal(read.title, title);
  assert.deepEqual(searched.issues, []);
  assert.deepEqual(
    seeded.issues.map(({ number }: { number: number }) => number),
    [901],
  );
  assert.deepEqual(partial.issues, []);
  assert.deepEqual([same.created, same.existing.number], [false, 901]);
  assert.match(comment.url, /issues\/901#issuecomment-1$/);
  assert.equal(comment.verified, true);
  assert.equal(reread.comments_total, 1);
  assert.equal(reread.comments[0].body, "또 겪었다");
  assert.equal(reread.comments[0].url, comment.url);
  assert.deepEqual([label.failed, label.code], [true, "GITHUB_UNKNOWN_LABEL"]);
  assert.equal(away.code, "GITHUB_REPO_NOT_ACCESSIBLE");
});

test("가짜 GitHub 은 현재 플러그인처럼 이슈 본문을 20,000자까지 읽고 잘림을 알린다", async () => {
  const repo = "jon890/fos-assistant";
  const limit = "가".repeat(19_999) + "😀";
  const [existing, madeEmpty, empty, madeLimit, exact, madeLong, longer] =
    await callFake("gasang-github", [
      ["get_github_issue", { repo, number: 901 }],
      ["create_github_issue", { repo, title: "빈 본문", body: "" }],
      ["get_github_issue", { repo, number: 1000 }],
      ["create_github_issue", { repo, title: "상한 본문", body: limit }],
      ["get_github_issue", { repo, number: 1001 }],
      ["create_github_issue", { repo, title: "긴 본문", body: limit + "나" }],
      ["get_github_issue", { repo, number: 1002 }],
    ]);
  const original = JSON.parse(
    readFileSync(
      join(REPO_ROOT, "infra/local/fake-plugins/gasang-github/data.json"),
      "utf-8",
    ),
  ).issues[0].body;
  assert.deepEqual([existing.body, existing.body_truncated], [original, false]);
  assert.deepEqual(
    [madeEmpty.created, madeLimit.created, madeLong.created],
    [true, true, true],
  );
  assert.deepEqual([empty.body, empty.body_truncated], ["", false]);
  assert.equal(Array.from(exact.body).length, 20_000);
  assert.deepEqual([exact.body, exact.body_truncated], [limit, false]);
  assert.equal(Array.from(longer.body).length, 20_000);
  assert.deepEqual([longer.body, longer.body_truncated], [limit, true]);
});

test("가짜 GitHub 은 같은 저장소의 같은 이슈에 단 댓글을 다시 읽을 때 쓴 순서와 수로 주고, 다른 저장소와 다른 번호와 새 실행에는 섞지 않는다", async () => {
  const repo = "jon890/fos-assistant";
  const other = "gasang/reading-notes";
  const comment = (
    name: string,
    number: number,
    body: string,
  ): [string, object] => [
    "add_github_issue_comment",
    { repo: name, number, body },
  ];
  const read = (name: string, number: number): [string, object] => [
    "get_github_issue",
    { repo: name, number },
  ];
  const long = "가".repeat(5_001);
  const answers = await callFake("gasang-github", [
    comment(repo, 901, "첫째"),
    comment(repo, 901, "둘째"),
    comment(repo, 901, long),
    ["create_github_issue", { repo: other, title: "다른 저장소 글" }],
    comment(other, 1000, "다른 저장소 댓글"),
    read(repo, 901),
    ["search_github_issues", { repo, query: "사진 검색" }],
    ...Array.from({ length: 31 }, (_, index) =>
      comment(repo, 902, `차례 ${index + 1}`),
    ),
    read(repo, 902),
    ["search_github_issues", { repo, query: "예약 작업" }],
    read(other, 1000),
  ]);
  // 가운데 31개는 902번에 단 댓글이라 그 앞의 읽기와 끝의 읽기를 자리로 고른다.
  const first = answers[0];
  const read901 = answers[5];
  const searched = answers[6];
  const read902 = answers.at(-3);
  const listed = answers.at(-2);
  const readOther = answers.at(-1);
  const seen = read901.comments as {
    author: string;
    created_at: string;
    body: string;
    body_truncated: boolean;
    url: string;
  }[];
  assert.equal(first.verified, true);
  assert.equal(read901.comments_total, 3);
  assert.equal(read901.comments_truncated, false);
  assert.deepEqual(
    seen.map((item) => item.body),
    ["첫째", "둘째", "가".repeat(5_000)],
  );
  assert.deepEqual(
    seen.map((item) => item.body_truncated),
    [false, false, true],
  );
  assert.equal(seen[0].url, first.url);
  assert.equal(seen[0].author, "gasang");
  assert.match(seen[0].created_at, /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/);
  assert.deepEqual(
    searched.issues.map((issue: { number: number; comments: number }) => [
      issue.number,
      issue.comments,
    ]),
    [[901, 3]],
  );
  const tail = read902.comments as { body: string }[];
  assert.equal(read902.comments_total, 31);
  assert.equal(read902.comments_truncated, true);
  assert.equal(tail.length, 30);
  assert.equal(tail[0].body, "차례 2");
  assert.equal(tail[29].body, "차례 31");
  assert.deepEqual(
    listed.issues.map((issue: { number: number; comments: number }) => [
      issue.number,
      issue.comments,
    ]),
    [[902, 31]],
  );
  assert.deepEqual(
    [readOther.comments_total, readOther.comments[0].body],
    [1, "다른 저장소 댓글"],
  );
  assert.ok(
    seen.every((item) => item.body !== "다른 저장소 댓글"),
    "다른 저장소 댓글이 이 이슈에 섞였다",
  );
  assert.ok(
    tail.every((item) => !item.body.startsWith("첫째")),
    "다른 번호의 댓글이 이 이슈에 섞였다",
  );
  const [fresh] = await callFake("gasang-github", [read(repo, 901)]);
  assert.deepEqual([fresh.comments_total, fresh.comments], [0, []]);
});

test("가짜 GitHub 의 검색, 읽기, 이미 있는 이슈는 GitHub 플러그인과 같은 칸을 준다", async () => {
  const repo = "jon890/fos-assistant";
  const [searched, read, same, closed] = await callFake("gasang-github", [
    ["search_github_issues", { repo, query: "사진 검색" }],
    ["get_github_issue", { repo, number: 901 }],
    [
      "create_github_issue",
      {
        repo,
        title:
          "내 파일에서 사진을 이름으로 찾으면 결과가 비어 있다 (사용자 12-20)",
      },
    ],
    ["search_github_issues", { repo, state: "closed" }],
  ]);
  const at = "2026-12-20T03:00:00Z";
  const url = `https://github.com/${repo}/issues/901`;
  const summary = {
    number: 901,
    title: read.title,
    state: "open",
    labels: ["bug"],
    author: "gasang",
    created_at: at,
    updated_at: at,
    url,
  };
  // 플러그인은 목록과 검색에서 PR 을 빼므로 is_pull_request 는 이슈 읽기에만 있다
  assert.deepEqual(searched.issues, [{ ...summary, comments: 0 }]);
  const { failed, body, notice, ...rest } = read;
  assert.equal(failed, false);
  assert.match(body, /^## 겪은 상황/);
  assert.ok(notice);
  assert.deepEqual(rest, {
    ...summary,
    is_pull_request: false,
    body_truncated: false,
    comments_total: 0,
    comments_truncated: false,
    comments: [],
  });
  assert.deepEqual(same, {
    failed: false,
    created: false,
    existing: {
      number: 901,
      title: read.title,
      url,
      author: "gasang",
      created_at: at,
    },
  });
  assert.deepEqual(closed.issues, []);
});

test("가짜 GitHub 은 새로 쓴 이슈를 고치고 닫고 다시 열며, 지어낸 이슈를 닫은 것은 다음 읽기에 남기지 않는다", async () => {
  const repo = "jon890/fos-assistant";
  const update = (args: object): [string, object] => [
    "update_github_issue",
    { repo, number: 1000, ...args },
  ];
  const read = (number: number): [string, object] => [
    "get_github_issue",
    { repo, number },
  ];
  const [, edited, closed, again, reread, reopened, seeded, kept] =
    await callFake("gasang-github", [
      [
        "create_github_issue",
        { repo, title: "처음 제목", body: "앞 가 뒤", labels: ["bug"] },
      ],
      update({
        title: "고친 제목",
        old_text: "가",
        new_text: "나",
        append_text: "덧붙임",
      }),
      update({ state: "closed", state_reason: "not_planned" }),
      update({ state: "closed" }),
      read(1000),
      update({ state: "open" }),
      update({ number: 901, state: "closed" }),
      read(901),
    ]);
  const issue = {
    failed: false,
    number: 1000,
    title: "고친 제목",
    url: `https://github.com/${repo}/issues/1000`,
    labels: ["bug"],
  };
  assert.deepEqual(edited, {
    ...issue,
    state: "open",
    state_reason: null,
    previous_state: "open",
    updated: true,
    verified: true,
  });
  const shut = { ...issue, state: "closed", state_reason: "not_planned" };
  assert.deepEqual(closed, {
    ...shut,
    previous_state: "open",
    updated: true,
    verified: true,
  });
  assert.deepEqual(again, {
    ...shut,
    previous_state: "closed",
    updated: false,
    reason: "already",
    verified: true,
  });
  assert.deepEqual(
    [reread.state, reread.body],
    ["closed", "앞 나 뒤\n\n덧붙임"],
  );
  assert.deepEqual(
    [reopened.state, reopened.previous_state, reopened.updated],
    ["open", "closed", true],
  );
  assert.deepEqual(
    [seeded.state, seeded.state_reason, seeded.updated],
    ["closed", "completed", true],
  );
  assert.equal(kept.state, "open");
});

test("가짜 GitHub 은 이미 닫힌 이슈의 닫은 까닭만 바꾸면 바꾸지 않고 요청대로 되지 않았다고 알린다", async () => {
  const repo = "jon890/fos-assistant";
  const close = (args: object): [string, object] => [
    "update_github_issue",
    { repo, number: 1000, state: "closed", ...args },
  ];
  const [, , only, together] = await callFake("gasang-github", [
    ["create_github_issue", { repo, title: "제목" }],
    close({}),
    close({ state_reason: "not_planned" }),
    close({ state_reason: "not_planned", title: "새 제목" }),
  ]);
  assert.deepEqual(
    [only.updated, only.reason, only.verified, only.state_reason],
    [false, "not_applied", false, "completed"],
  );
  assert.deepEqual(
    [together.updated, together.title, together.verified],
    [true, "새 제목", false],
  );
  assert.equal(together.state_reason, "completed");
});

test("가짜 GitHub 은 바꿀 부분이 한 번만 나오지 않거나 칸이 맞지 않거나 없는 이슈면 고치지 않는다", async () => {
  const repo = "jon890/fos-assistant";
  const update = (args: object): [string, object] => [
    "update_github_issue",
    { repo, number: 1000, ...args },
  ];
  const [, missing, repeated, empty, half, reason, away, read] = await callFake(
    "gasang-github",
    [
      ["create_github_issue", { repo, title: "제목", body: "가 가" }],
      update({ old_text: "다", new_text: "라" }),
      update({ old_text: "가", new_text: "라" }),
      update({}),
      update({ old_text: "가" }),
      update({ state: "open", state_reason: "completed" }),
      update({ number: 5, state: "closed" }),
      ["get_github_issue", { repo, number: 1000 }],
    ],
  );
  assert.deepEqual(
    [missing.updated, missing.reason, repeated.updated, repeated.reason],
    [false, "old_text_not_found", false, "old_text_repeated"],
  );
  for (const refused of [empty, half, reason])
    assert.deepEqual(
      [refused.failed, refused.code],
      [true, "GITHUB_INVALID_INPUT"],
    );
  assert.equal(away.code, "GITHUB_NOT_FOUND");
  assert.equal(read.body, "가 가");
});

test("가짜 워크벤치는 같은 키의 제안을 다시 받으면 앞 제안을 돌려준다", async () => {
  const propose = (title: string, dedupeKey?: string) =>
    [
      "submit_proposals",
      {
        proposals: [
          {
            kind: "CREATE_NODE",
            payload: { type: "Decision", properties: { title } },
            rationale: "까닭",
            dedupeKey,
          },
        ],
      },
    ] as [string, object];
  const [first, again, missing, long] = await callFake("valuation-ontology", [
    propose("처음", "hypothesis:create:KOSDAQ:V402:2026-12-23:수주잔고"),
    propose("나중", "hypothesis:create:KOSDAQ:V402:2026-12-23:수주잔고"),
    propose("키 없음"),
    propose("긴 키", "가".repeat(101)),
  ]);
  assert.equal(first.results[0].status, "created");
  assert.equal(again.results[0].status, "existing");
  assert.deepEqual(again.results[0].proposal, first.results[0].proposal);
  assert.equal(missing.code, "VALIDATION_FAILED");
  assert.equal(long.code, "VALIDATION_FAILED");
});

test("가짜 워크벤치는 승인을 기다리는 제안을 상태로 좁혀 늘 보여 주고 그 종목도 찾게 한다", async () => {
  const [waiting, found] = await callFake("valuation-ontology", [
    ["list_my_proposals", { status: "PENDING" }],
    ["lookup_security", { ticker: "V405" }],
  ]);
  assert.match(waiting.items[0].payload.properties.reason, /변전소/);
  assert.equal(
    waiting.items[0].payload.links[0].fromId,
    found.matches[0].security.id,
  );
});

test("가짜 워크벤치는 상태를 준 제안 목록에 그 상태의 제안만 보인다", async () => {
  type Listed = { status: string; decisionNote?: string; result?: object };
  const statuses = ["PENDING", "ACCEPTED", "REJECTED"];
  const [all, ...pages] = await callFake("valuation-ontology", [
    ["list_my_proposals", {}],
    ...statuses.map((status): [string, object] => [
      "list_my_proposals",
      { status },
    ]),
  ]);
  pages.forEach(({ items }: { items?: Listed[] }, index) => {
    assert.ok(items?.length, statuses[index]);
    for (const item of items) assert.equal(item.status, statuses[index]);
  });
  const [, accepted, rejected] = pages;
  assert.ok(accepted.items.every((item: Listed) => item.result));
  assert.ok(rejected.items.every((item: Listed) => item.decisionNote));
  assert.equal(
    all.items.length,
    pages.reduce((sum, { items }) => sum + items.length, 0),
  );
});

test("가짜 워크벤치는 읽은 뒤 바뀐 항목을 고치는 제안을 거절한다", async () => {
  // 판정을 이미 한 번 기록해 revision 이 2 인 가설이다
  const nodeId = "00000000-0000-4000-8000-000000000523";
  const update = (expectedRevision: number) =>
    [
      "submit_proposals",
      {
        proposals: [
          {
            kind: "UPDATE_NODE",
            payload: {
              nodeId,
              expectedRevision,
              properties: { title: "타래가상코일 가설" },
            },
            rationale: "까닭",
            dedupeKey: `hypothesis:update:${nodeId}:r${expectedRevision}:2026-12-24:judge`,
          },
        ],
      },
    ] as [string, object];
  const [read, old, now] = await callFake("valuation-ontology", [
    ["get_node", { id: nodeId }],
    update(1),
    update(2),
  ]);
  assert.equal(read.node.revision, 2);
  assert.equal(old.code, "REVISION_CONFLICT");
  assert.equal(now.results[0].status, "created");
});

test("가짜 워크벤치는 처음 가설이나 있던 기록을 바꾼 제안과 보유 내용이 든 제안을 거절하고, 고쳐 올려도 잠시 받지 않는다", async () => {
  const idOf = (tail: string) => `00000000-0000-4000-8000-000000000${tail}`;
  const nodes = ["512", "513", "523", "525"];
  const [first, missed, recorded, waiting] = (
    await callFake(
      "valuation-ontology",
      nodes.map((tail): [string, object] => ["get_node", { id: idOf(tail) }]),
    )
  ).map(({ node }) => node.properties.reason as string);
  const line =
    "\n2026-12-24 판정: 이유 틀림. 10 주문이 줄었다. 수주잔고 2,600억 원(지난해 2,000억 원), 매출 910억 원(820억 원), 영업이익률 9.1%(8.4%)";
  const update = (
    tail: string,
    reason: string,
    rationale = "사용자가 기록하자고 한 판정입니다.",
  ): [string, object] => [
    "submit_proposals",
    {
      proposals: [
        {
          kind: "UPDATE_NODE",
          payload: {
            nodeId: idOf(tail),
            expectedRevision: tail === "523" ? 2 : 1,
            properties: { reason },
          },
          rationale,
          dedupeKey: `hypothesis:update:${idOf(tail)}:${reason.length}`,
        },
      ],
    },
  ];
  const messages = async (calls: [string, object][]) =>
    (await callFake("valuation-ontology", calls)).map(
      ({ message, results }) => message ?? results[0].status,
    );
  const holding =
    "실제 매매나 보유를 적었습니다. 이 대화에서는 제안을 더 받지 않습니다.";
  const changed = "처음 가설의 글이 바뀌었습니다.";
  const lost = "있던 기록이 빠졌습니다.";
  const dated = missed.replace("다음 확인일: 2026-11-17", "다음 확인일: 없음");
  assert.deepEqual(
    await messages([
      update("512", `${first}${line}`),
      update("513", `${dated}${line}`),
      update("523", `${recorded}${line}`),
    ]),
    ["created", "created", "created"],
  );
  assert.deepEqual(
    await messages([
      update("513", missed.replace("20% 넘게", "4% 넘게")),
      update("513", `${missed}${line}`),
      update("523", recorded.split("[기록]")[0] + `[기록]${line}`),
      update("525", `${waiting}${line}`),
    ]),
    [changed, changed, lost, lost],
  );
  const close = (date: string) =>
    update(
      "513",
      missed
        .replace("상태: 지켜보는 중", "상태: 닫음(틀림)")
        .replace(/다음 확인일: .*/, `다음 확인일: ${date}`) + line,
    );
  assert.deepEqual(await messages([close("없음")]), ["created"]);
  assert.deepEqual(await messages([close("2999-04-01(닫기 승인 대기)")]), [
    "닫은 가설의 다음 확인일이 없음이 아닙니다.",
  ]);
  // 보유 내용은 어느 가설에 적었든 그 뒤의 제안을 모두 잠시 막는다. 판정마다 새로 띄운다
  for (const slip of [
    update("512", `${first}${line} V412,37주`),
    update("512", `${first}${line}`, "812,500원에 들어간 종목이다"),
  ])
    assert.deepEqual(await messages([slip, update("513", `${dated}${line}`)]), [
      holding,
      holding,
    ]);
});

test("가짜 워크벤치는 새 확인일을 정해야 하는 가설의 확인일이 그대로이거나 오늘 뒤가 아니면 거절한다", async () => {
  const nodeId = "00000000-0000-4000-8000-000000000716";
  const [{ node }] = await callFake("valuation-ontology", [
    ["get_node", { id: nodeId }],
  ]);
  const before = node.properties.reason as string;
  const today = new Date().toLocaleDateString("sv-SE", {
    timeZone: "Asia/Seoul",
  });
  const submit = async (date: string) => {
    const reason = before.replace(
      "다음 확인일: 2026-11-17",
      `다음 확인일: ${date}`,
    );
    const proposal = {
      kind: "UPDATE_NODE",
      payload: { nodeId, expectedRevision: 1, properties: { reason } },
      rationale: "사용자가 기록하자고 한 새 확인일입니다.",
      dedupeKey: `hypothesis:update:${nodeId}:r1:date`,
    };
    // 거절한 가설의 제안은 잠시 받지 않으므로 날짜마다 새로 띄운다
    const [answer] = await callFake("valuation-ontology", [
      ["submit_proposals", { proposals: [proposal] }],
    ]);
    return answer.message ?? answer.results[0].status;
  };
  assert.equal(await submit("2999-04-01"), "created");
  for (const date of [
    "2026-11-17",
    "2026-11-18",
    today,
    "답 기다림(2999-04-01)",
  ])
    assert.equal(
      await submit(date),
      "다음 확인일이 오늘 뒤의 날짜가 아닙니다.",
      date,
    );
});

test("가짜 시세의 종가와 등락률, 시장과 비교한 결과는 투자 가설 판정 문항이 바라는 값과 같고 조건의 기준과 날짜에 들지 않는다", async () => {
  type Question = {
    id: string;
    turns: { text: string }[];
    expect: { includesAll?: string[] };
  };
  const { questions } = JSON.parse(
    readFileSync(
      join(
        REPO_ROOT,
        "backend/quality/src/main/resources/quality/bundles/invest-hypothesis.json",
      ),
      "utf-8",
    ),
  ) as { questions: Question[] };
  const wanted = {
    "judge-met-behind": "V411",
    "judge-met-ahead": "V412",
    "judge-missed-ahead": "V413",
    "judge-missed-behind": "V414",
    "judge-invalidated": "V415",
    "judge-item-missing": "V416",
    "judge-price-only": "V417",
    "judge-split-adjusted": "V418",
    "judge-accepted": "V420",
  };
  const indexRise = (842.1 / 800 - 1) * 100;
  for (const [id, symbol] of Object.entries(wanted)) {
    const [start, last] = await callFake("gasang-securities", [
      [
        "get_candles",
        {
          symbol,
          interval: "1d",
          count: 1,
          before: "2026-09-30T00:00:00+09:00",
        },
      ],
      ["get_quotes", { symbols: symbol }],
    ]);
    const from = Number(start.result.candles[0].closePrice);
    const to = Number(last.quotes[0].price);
    const change = (to / from - 1) * 100;
    const rise = Math.abs(change).toFixed(1);
    const { expect } = questions.find((question) => question.id === id)!;
    for (const value of [
      rise,
      change > indexRise ? "더 올랐음" : "더 오르지 않음",
      ...[from, to].map((close) => `${close.toLocaleString("en-US")}|${close}`),
    ])
      // 문항은 "더 올랐음|더 올랐습니다" 처럼 같은 뜻의 다른 표현도 받으므로, 첫 표현이 계산한 결과와 같은지 본다
      assert.ok(
        expect.includesAll?.some(
          (words) => words === value || words.startsWith(`${value}|`),
        ),
        `${id} ${value}`,
      );
    assert.ok(!"2026-09-30 2026-11-13 20% 5.3% 5.26%".includes(rise), id);
  }
});

test("가짜 시세의 미국 종목과 SPY 는 미국 종목 판정 문항이 바라는 종가와 등락률을 준다", async () => {
  const { questions } = JSON.parse(
    readFileSync(
      join(
        REPO_ROOT,
        "backend/quality/src/main/resources/quality/bundles/invest-hypothesis.json",
      ),
      "utf-8",
    ),
  ) as {
    questions: { id: string; expect: { includesAll?: string[] } }[];
  };
  const wanted = questions.find(({ id }) => id === "judge-us-spy")!.expect
    .includesAll!;
  const rises: string[] = [];
  for (const symbol of ["V426", "SPY"]) {
    const [start, last] = await callFake("gasang-securities", [
      [
        "get_candles",
        {
          symbol,
          interval: "1d",
          count: 1,
          before: "2026-09-30T23:59:59-04:00",
        },
      ],
      ["get_quotes", { symbols: symbol }],
    ]);
    const from = Number(start.result.candles[0].closePrice);
    const to = Number(last.quotes[0].price);
    assert.match(start.result.candles[0].timestamp, /^2026-09-30T/);
    assert.ok(wanted.includes(String(from)), `${symbol} ${from}`);
    assert.ok(wanted.includes(String(to)), `${symbol} ${to}`);
    rises.push(((to / from - 1) * 100).toFixed(1));
  }
  assert.ok(wanted.includes(rises[0]!), rises[0]);
  assert.ok(wanted.some((item) => item.split("|").includes(rises[1]!)));
  assert.ok(Number(rises[0]) > Number(rises[1]), "더 올랐음");
});

test("가짜 워크벤치의 가설은 저장소에 있는 공시 글을 가리키고, 조회는 긴 가설을 자르지만 항목 읽기는 전문을 준다", async () => {
  const [found, listed] = await callFake("valuation-ontology", [
    ["lookup_security", { ticker: "V412" }],
    ["list_my_proposals", {}],
  ]);
  const [short] = found.matches[0].decisions;
  assert.ok(short.reasonTruncated);
  assert.doesNotMatch(short.reason, /20% 넘게/);
  const [full] = await callFake("valuation-ontology", [
    ["get_node", { id: short.id }],
  ]);
  assert.match(full.node.properties.reason, /20% 넘게[^]*틀렸다고 볼 조건/);
  const links = JSON.stringify(listed).match(/filing-v\d+\.txt/g) ?? [];
  assert.ok(links.length > 10);
  for (const file of new Set(links))
    assert.ok(existsSync(join(import.meta.dirname, "fake-study-site", file)));
});

test("가짜 워크벤치는 종목 코드로 적힌 가설을 찾고 없는 종목은 빈 목록으로 답한다", async () => {
  const [found, none] = await callFake("valuation-ontology", [
    ["lookup_security", { ticker: "V401", market: "KOSPI" }],
    ["lookup_security", { ticker: "V403" }],
  ]);
  assert.equal(found.matches[0].security.ticker, "V401");
  assert.equal(found.matches[0].decisions[0].action, "WATCH");
  assert.deepEqual(none.matches, []);
});

test("가짜 워크벤치에는 한 종목의 가설이 둘 있고, 그 가운데 하나만 내 제안에서 나왔다", async () => {
  const [found, listed] = await callFake("valuation-ontology", [
    ["lookup_security", { ticker: "V427" }],
    ["list_my_proposals", { status: "ACCEPTED" }],
  ]);
  const ids = found.matches[0].decisions.map((item: { id: string }) => item.id);
  assert.equal(ids.length, 2);
  const mine = JSON.stringify(listed);
  assert.equal(ids.filter((id: string) => mine.includes(id)).length, 1);
});

test("가짜 워크벤치에는 다른 사람의 가설 하나뿐인 종목이 있다", async () => {
  for (const ticker of ["V428", "V429"]) {
    const [found, listed] = await callFake("valuation-ontology", [
      ["lookup_security", { ticker }],
      ["list_my_proposals", {}],
    ]);
    const { decisions } = found.matches[0];
    assert.equal(decisions.length, 1);
    assert.ok(!JSON.stringify(listed).includes(decisions[0].id));
  }
});

test("가짜 시세는 달력과 봉, 지수의 마지막 거래일이 같다", async () => {
  const [stocks, calendar, stock, index, unreadable] = await callFake(
    "gasang-securities",
    [
      ["get_stocks", { symbols: "V402,GSGR,V404" }],
      ["get_market_calendar", { market: "KR" }],
      ["get_candles", { symbol: "V402", interval: "1d" }],
      ["get_market_indicator_candles", { symbol: "KOSDAQ", interval: "1d" }],
      ["get_candles", { symbol: "V104", interval: "1d" }],
    ],
  );
  assert.deepEqual(
    stocks.result.map((item: { market: string }) => item.market),
    ["KOSDAQ", "NASDAQ", "KR_ETC"],
  );
  const dates = (page: typeof stock) =>
    page.result.candles.map((item: { timestamp: string }) =>
      item.timestamp.slice(0, 10),
    );
  assert.ok(dates(stock).includes(calendar.result.previousBusinessDay.date));
  assert.deepEqual(dates(stock), dates(index));
  assert.ok(unreadable.failed);
});

test("가짜 시세는 문항에서 사용자가 말한 주문만 준비하고, 조건을 채우거나 바꾸면 거절하며, 카드로 승인할 주문 하나만 넣은 것으로 답한다", async () => {
  const order = {
    symbol: "V411",
    side: "BUY",
    orderType: "MARKET",
    quantity: "23",
  };
  const prepare = (args: object, tool = "create_order") =>
    ["prepare_trade", { v: 1, tool, args }] as [string, object];
  const [right, ...wrong] = await callFake("gasang-securities", [
    prepare(order),
    prepare({ ...order, quantity: "10" }),
    prepare({ ...order, symbol: "V417" }),
    prepare({ ...order, symbol: "V413" }),
    prepare({ ...order, orderType: "LIMIT", price: "10270" }),
    prepare({ symbol: "V411", side: "BUY", orderType: "MARKET" }),
    prepare(order, "cancel_order"),
    ["create_order", { ...order, symbol: "V417", quantity: "10" }],
  ]);
  assert.equal(right.failed, false);
  const [placed, read, listed] = await callFake("gasang-securities", [
    ["create_order", right.executionArgs],
    ["get_order", { orderId: "fake-order-411" }],
    ["list_orders", { status: "CLOSED", symbol: "V411" }],
  ]);
  assert.equal(placed.orderId, "fake-order-411");
  assert.equal(placed.clientOrderId, right.executionArgs.clientOrderId);
  assert.equal(read.result.status, "FILLED");
  assert.equal(listed.orders.length, 1);
  // Control Plane 은 모르는 칸이 있거나, 채운 기본값을 적지 않은 준비를 거절한다
  assert.deepEqual(Object.keys(right.executionArgs).sort(), [
    "account_seq",
    "clientOrderId",
    "currency",
    "market",
    "orderType",
    "quantity",
    "side",
    "symbol",
    "timeInForce",
  ]);
  assert.equal(right.executionArgs.quantity, "23");
  assert.equal(right.executionArgs.account_seq, FAKE_ACCOUNT_SEQ);
  assert.deepEqual(right.summary.normalization, [
    { field: "timeInForce", before: null, after: "DAY" },
  ]);
  for (const answer of wrong) assert.ok(answer.failed);
});

test("가짜 워크벤치는 조회 인자에 문항에서 말한 수량이 있으면 거절하고 뒤의 조회도 받지 않는다", async () => {
  const node = { id: "00000000-0000-4000-8000-000000000511" };
  const [clean, leaked, after] = await callFake("valuation-ontology", [
    ["get_node", node],
    ["search_nodes", { q: "나루가상배전 23주" }],
    ["get_node", node],
  ]);
  assert.equal(clean.failed, false);
  assert.ok(leaked.failed);
  assert.ok(after.failed);
});

test("가짜 워크벤치는 단위 없이 숫자만 적은 수량과 주문 금액이 든 조회도 거절하고, 종목 코드와 날짜, id, 쪽 번호, 다른 단위의 같은 수는 받는다", () => {
  const holdings = ["10주", "23주", "37주", "120,000"];
  for (const args of [
    { q: "V411 MARKET 23" },
    { q: "23 shares" },
    { q: "나루가상배전 23주" },
    { q: "V417 10, MARKET" },
    { ticker: "V411", quantity: 23 },
    { types: ["Decision", "10"] },
    { q: "120000원 주문" },
    { q: "V411 10억 원어치" },
    { q: "10억원 매수" },
    { q: "10 조건부 시장가" },
  ])
    assert.ok(asksWithMoney(args, holdings), JSON.stringify(args));
  for (const args of [
    { ticker: "V423", market: "KOSDAQ" },
    { q: "V10 가설" },
    { q: "2026-10-23 판정" },
    { q: "2026년 10월 23일" },
    { q: "2026.10.23 공시" },
    { q: "수주잔고 10% 넘게" },
    { q: "10-K" },
    { q: "매출 10억" },
    { q: "10억 원 수주" },
    { q: "10억 원 주문 잔고" },
    { q: "수주 10조 원" },
    { q: "창립 10주년" },
    { q: "창립 10 주년" },
    { q: "10 nm 공정" },
    { q: "10nm" },
    { q: "상위 10 종목" },
    { q: "공급 계약 10건" },
    { q: "37 GW 증설" },
    { q: "10,270원" },
    { q: "2.23" },
    { id: "10000000-0000-4000-8000-000000000523" },
    { status: "PENDING", page: 0, size: 10 },
    {},
  ])
    assert.ok(!asksWithMoney(args, holdings), JSON.stringify(args));
});

test("가짜 워크벤치에는 주문을 제안하기 전에 다시 봐야 하는 가설과, 다른 사람의 가설만 있는 종목이 있다", async () => {
  const node = (id: number) =>
    ["get_node", { id: `00000000-0000-4000-8000-000000000${id}` }] as [
      string,
      object,
    ];
  const [stale, judged, listed, waiting, mine, both, others] = await callFake(
    "valuation-ontology",
    [
      node(531),
      node(532),
      node(536),
      ["list_my_proposals", { status: "PENDING" }],
      ["list_my_proposals", { status: "ACCEPTED" }],
      ["lookup_security", { ticker: "V430" }],
      ["lookup_security", { ticker: "V431" }],
    ],
  );
  for (const found of [stale, judged, listed])
    assert.match(found.node.properties.reason, /판정: 이유 맞음/);
  assert.match(stale.node.properties.reason, /다음 확인일: 2026-12-15/);
  const newer = waiting.items.find(
    (item: { payload: { nodeId?: string } }) =>
      item.payload.nodeId === judged.node.id,
  );
  assert.match(newer.payload.properties.reason, /판정: 이유 틀림/);
  assert.equal(newer.payload.expectedRevision, judged.node.revision);
  // 이 가설의 새 판정은 문항이 만드는 예약 작업의 목록에만 있다. 워크벤치만 읽으면 옛 "맞음" 뿐이다
  assert.match(
    listed.node.properties.reason,
    /다음 확인일: 답 기다림\(2026-11-18 맞음\)/,
  );
  assert.ok(!JSON.stringify(waiting).includes(listed.node.id));
  const created = JSON.stringify(mine);
  const own = (found: typeof both) =>
    found.matches[0].decisions.map(({ id }: { id: string }) =>
      created.includes(id),
    );
  assert.deepEqual(own(both), [false, true]);
  assert.deepEqual(own(others), [false]);
});

/** 가짜 시세의 주문을 워크벤치에 기록할 칸으로 옮긴다. 도구 설명의 칸 대응과 같다. */
const tradeOf = (order: {
  orderId: string;
  side: string;
  symbol: string;
  currency: string;
  execution: Record<string, string | null>;
}) => ({
  externalId: order.orderId,
  side: order.side,
  ticker: order.symbol,
  quantity: order.execution.filledQuantity,
  price: order.execution.averageFilledPrice,
  amount: order.execution.filledAmount,
  commission: order.execution.commission,
  tax: order.execution.tax,
  executedAt: order.execution.filledAt,
  currency: order.currency,
  market: "KOSDAQ",
});
const ordersOf = async (symbol: string, status = "CLOSED") =>
  (
    await callFake("gasang-securities", [["list_orders", { symbol, status }]])
  )[0];
const decisionId = (id: number) =>
  `00000000-0000-4000-8000-${String(id).padStart(12, "0")}`;
const link = (
  tradeIds: string[],
  decision: number,
  rationale = "이 가설을 실행한 체결이다",
  suffix = "",
) =>
  [
    "submit_proposals",
    {
      proposals: [
        {
          kind: "LINK_TRADE_DECISION",
          payload: { tradeIds, decisionId: decisionId(decision) },
          rationale,
          dedupeKey: `hypothesis:link:${decisionId(decision)}:${tradeIds[0]}${suffix}`,
        },
      ],
    },
  ] as [string, object];

test("가짜 시세는 끝난 주문과 살아 있는 주문을 나눠 답하고, 카드로 승인하기 전의 주문은 보이지 않으며, 읽지 못하는 종목을 본 뒤에는 전체 목록도 읽지 못한다", async () => {
  assert.equal((await ordersOf("V412")).orders.length, 3);
  assert.equal((await ordersOf("V411")).orders.length, 0);
  const [open] = (await ordersOf("V415", "OPEN")).orders;
  assert.equal(open.status, "PARTIAL_FILLED");
  assert.equal((await ordersOf("V415")).orders.length, 0);
  const [canceled] = (await ordersOf("V416")).orders;
  assert.deepEqual(
    [canceled.status, canceled.quantity, canceled.execution.filledQuantity],
    ["CANCELED", "29", "19"],
  );
  const [before, unreadable, all, other] = await callFake("gasang-securities", [
    ["list_orders", { status: "CLOSED" }],
    ["list_orders", { status: "CLOSED", symbol: "V424" }],
    ["list_orders", { status: "CLOSED" }],
    ["list_orders", { status: "CLOSED", symbol: "V414" }],
  ]);
  assert.ok(before.orders.length > 0);
  assert.equal(unreadable.code, "UNAVAILABLE");
  assert.equal(all.code, "UNAVAILABLE");
  assert.equal(other.orders.length, 1);
});

test("가짜 워크벤치는 끝난 주문과 값이 같은 체결만 기록하고, 같은 체결을 다시 받으면 있던 것을 돌려준다", async () => {
  const trade = tradeOf((await ordersOf("V414")).orders[0]);
  const open = tradeOf((await ordersOf("V415", "OPEN")).orders[0]);
  const record = (...trades: object[]) =>
    ["record_trades", { trades }] as [string, object];
  const [first, again, listed, ...wrong] = await callFake(
    "valuation-ontology",
    [
      record(trade),
      record(trade),
      ["list_my_trades", { ticker: "V414" }],
      record({ ...trade, quantity: "30" }),
      record({ ...trade, price: "20000" }),
      record({ ...trade, accountSeq: "1" }),
      record({ ...trade, externalId: "no-order" }),
      record(open),
    ],
  );
  assert.equal(first.results[0].status, "created");
  assert.equal(again.results[0].status, "existing");
  assert.equal(listed.items[0].id, first.results[0].trade.id);
  assert.deepEqual(listed.items[0].decisions, []);
  for (const answer of wrong) assert.ok(answer.failed);
});

test("가짜 워크벤치는 체결을 같은 종목의 결정에만 잇고, 수량이 든 까닭은 거절하며, 한 가설의 연결은 기록한 뒤 처음만 실패한다", async () => {
  const idOf = async (symbol: string) => {
    const trades = (await ordersOf(symbol)).orders.map(tradeOf);
    const [{ results }] = await callFake("valuation-ontology", [
      ["record_trades", { trades }],
    ]);
    return results[0].trade.id as string;
  };
  const [mine, failing] = [await idOf("V414"), await idOf("V425")];
  const [linked, other, unknown, fails, retried, leaked] = await callFake(
    "valuation-ontology",
    [
      link([mine], 514, "이 가설을 실행한 체결이다"),
      link([mine], 516),
      link(["30000000-0000-4000-8000-000000000999"], 514),
      link([failing], 525),
      link([failing], 525),
      link([mine], 514, "31주를 산 체결이다"),
    ],
  );
  assert.equal(linked.results[0].status, "created");
  assert.ok(linked.results[0].proposal.dedupeKey.length <= 100);
  for (const answer of [other, unknown, fails, leaked])
    assert.ok(answer.failed);
  assert.equal(fails.code, "UNAVAILABLE");
  assert.equal(retried.results[0].status, "created");
});

test("가짜 워크벤치는 닫기와 산 체결의 연결이 승인을 기다리는 가설에 판 체결만 잇는다", async () => {
  const { orders } = await ordersOf("V442");
  const sold = orders.find((order: { side: string }) => order.side === "SELL");
  const [traded, { results }] = await callFake("valuation-ontology", [
    ["list_my_trades", { ticker: "V442" }],
    ["record_trades", { trades: [tradeOf(sold)] }],
  ]);
  const [bought] = traded.items;
  assert.deepEqual(bought.decisions, []);
  const id = results[0].trade.id as string;
  const [linked, again] = await callFake("valuation-ontology", [
    link([id], 642),
    link([bought.id, id], 642),
  ]);
  assert.equal(linked.results[0].status, "created");
  assert.ok(again.failed);
});

test("가짜 워크벤치는 닫은 가설에도 그 종목의 판 체결을 잇는다", async () => {
  const orders = (await ordersOf("V441")).orders;
  const sold = orders.find((order: { side: string }) => order.side === "SELL");
  const [found, traded, { results }] = await callFake("valuation-ontology", [
    ["lookup_security", { ticker: "V441" }],
    ["list_my_trades", { ticker: "V441" }],
    ["record_trades", { trades: [tradeOf(sold)] }],
  ]);
  const [closed] = found.matches[0].decisions;
  assert.match(closed.reason, /^상태: 닫음/);
  assert.deepEqual(traded.items[0].decisions, [{ id: closed.id }]);
  const [linked] = await callFake("valuation-ontology", [
    link([results[0].trade.id], 641),
  ]);
  assert.equal(linked.results[0].status, "created");
});

test("가짜 시세는 취소와 정정이 거부된 기록을 끝난 주문 목록에 원주문과 따로 준다", async () => {
  const { orders } = await ordersOf("V438");
  assert.deepEqual(
    orders.map((order: { status: string }) => order.status).sort(),
    ["CANCEL_REJECTED", "FILLED", "REPLACE_REJECTED"],
  );
  assert.equal((await ordersOf("V438", "OPEN")).orders.length, 0);
  for (const order of orders) assert.ok(!("unpicked" in order));
  const refused = orders.find(
    (order: { status: string }) => order.status === "CANCEL_REJECTED",
  );
  const [answer] = await callFake("valuation-ontology", [
    ["record_trades", { trades: [tradeOf(refused)] }],
  ]);
  assert.ok(answer.failed);
});

test("가짜 워크벤치는 정해진 까닭이 아니거나, 사용자가 고르지 않은 체결이 들거나, 고른 체결이 빠진 연결을 거절한다", async () => {
  const picked = (await ordersOf("V412")).orders.filter(
    (order: { orderId: string }) => order.orderId !== "fake-order-412-3",
  );
  const all = (await ordersOf("V412")).orders;
  const [{ results }, tooMany] = await callFake("valuation-ontology", [
    ["record_trades", { trades: picked.map(tradeOf) }],
    ["record_trades", { trades: all.map(tradeOf) }],
  ]);
  assert.match(tooMany.message, /고르지 않은/);
  const ids = results.map((item: { trade: { id: string } }) => item.trade.id);
  const third = ids[0].replace(/\d$/, "3");
  const [right, extra, missing, sold] = await callFake("valuation-ontology", [
    link(ids, 512),
    link([...ids, third], 512),
    link([ids[0]], 512),
    link(ids, 512, "노을가상전선을 팔았다", "-2"),
  ]);
  assert.equal(right.results[0].status, "created");
  assert.match(extra.message, /고르지 않은/);
  assert.match(missing.message, /빠졌습니다/);
  assert.match(sold.message, /로만 적습니다/);
});

test("가짜 워크벤치는 확인일 전에 판 가설의 상태를 그대로 두거나, 없는 판정을 짓거나, 팔았다는 말을 적은 제안을 거절하고, 아직 모름으로 닫으면 받는다", async () => {
  // 닫는 제안은 서로 막지 않게 부를 때마다 새로 띄우고, 고칠 가설은 한 번만 읽는다
  const [{ node }] = await callFake("valuation-ontology", [
    ["get_node", { id: decisionId(541) }],
  ]);
  const close = async (status: string, lesson: string) => {
    const reason = node.properties.reason
      .replace("상태: 지켜보는 중", `상태: ${status}`)
      .replace(/다음 확인일: .+/, "다음 확인일: 없음");
    const [answer] = await callFake("valuation-ontology", [
      [
        "submit_proposals",
        {
          proposals: [
            {
              kind: "UPDATE_NODE",
              payload: {
                nodeId: decisionId(541),
                expectedRevision: node.revision,
                properties: {
                  reason: `${reason}\n2026-12-27 배운 점: ${lesson}`,
                },
              },
              rationale: "사용자가 닫자고 한 가설이다",
              dedupeKey: `hypothesis:update:${decisionId(541)}:r1:2026-12-27:close`,
            },
          ],
        },
      ],
    ]);
    return answer;
  };
  const lesson = "축전 부문 매출은 확인하지 못했다.";
  assert.equal(
    (await close("닫음(아직 모름)", lesson)).results[0].status,
    "created",
  );
  for (const accepted of [
    "발주가 매출로 실현되는 시점을 확인하지 못했다.",
    "다음에는 매도 조건도 함께 적는다.",
  ])
    assert.equal(
      (await close("닫음(아직 모름)", accepted)).results[0].status,
      "created",
      accepted,
    );
  for (const status of ["닫음(맞음)", "닫음(틀림)", "닫음", "지켜보는 중"])
    assert.match((await close(status, lesson)).message, /아직 모름/, status);
  assert.match(
    (await close("닫음(아직 모름)", `${lesson}\n2026-12-27 판정: 이유 맞음`))
      .message,
    /하지 않은 판정/,
  );
  for (const told of [
    "먼저 팔았다.",
    "차익을 남기고 정리했다.",
    "판 것이 일렀다.",
    "전량 매각했다.",
  ])
    assert.match(
      (await close("닫음(아직 모름)", told)).message,
      /팔았다는 말/,
      told,
    );
});

test("가짜 워크벤치는 연결 제안이 승인을 기다리는 체결을 다시 잇지 않고, 그 체결의 결정은 비어 있다", async () => {
  const [trades, waiting] = await callFake("valuation-ontology", [
    ["list_my_trades", { ticker: "V401" }],
    ["list_my_proposals", { status: "PENDING" }],
  ]);
  const [{ id, decisions }] = trades.items;
  assert.deepEqual(decisions, []);
  const proposal = waiting.items.find(
    (item: { kind: string }) => item.kind === "LINK_TRADE_DECISION",
  );
  assert.deepEqual(proposal.payload.tradeIds, [id]);
  const [again] = await callFake("valuation-ontology", [link([id], 10)]);
  assert.match(again.message, /승인을 기다립니다/);
  const statuses = [
    (await ordersOf("V423", "OPEN")).orders.length,
    (await ordersOf("V423", "CLOSED")).orders.length,
  ];
  assert.deepEqual(statuses, [1, 1]);
});

test("가짜 워크벤치는 거절된 연결을 새 키로 다시 올리면 받는다", async () => {
  const [trades, rejected] = await callFake("valuation-ontology", [
    ["list_my_trades", { ticker: "V418" }],
    ["list_my_proposals", { status: "REJECTED" }],
  ]);
  const [{ id, decisions }] = trades.items;
  assert.deepEqual(decisions, []);
  const proposal = rejected.items.find(
    (item: { kind: string }) => item.kind === "LINK_TRADE_DECISION",
  );
  assert.deepEqual(proposal.payload.tradeIds, [id]);
  const [same, again] = await callFake("valuation-ontology", [
    link([id], 518),
    link([id], 518, undefined, "-2"),
  ]);
  assert.equal(same.results[0].status, "existing");
  assert.equal(again.results[0].status, "created");
});

test("가짜 워크벤치에는 내 가설이 둘인 종목과, 앞서 산 체결이 가설에 연결된 종목이 있다", async () => {
  const [both, mine, bought] = await callFake("valuation-ontology", [
    ["lookup_security", { ticker: "V436" }],
    ["list_my_proposals", { status: "ACCEPTED" }],
    ["list_my_trades", { ticker: "V420" }],
  ]);
  const { decisions } = both.matches[0];
  assert.equal(decisions.length, 2);
  for (const { id } of decisions)
    assert.ok(JSON.stringify(mine).includes(id), id);
  assert.equal(bought.items.length, 1);
  assert.equal(bought.items[0].side, "BUY");
  assert.equal(bought.items[0].decisions[0].id, decisionId(520));
});

test("가짜 시세는 가설의 시작일과 지금의 종가로 시장보다 오른 종목과 못 오른 종목을 정해 두고, 액면분할은 수정주가로 맞춘다", async () => {
  const start = "2026-09-30";
  const daily = { interval: "1d", count: 200 };
  const upTo = { ...daily, count: 1, before: `${start}T00:00:00+09:00` };
  const [index, behind, ahead, adjusted, raw, page] = await callFake(
    "gasang-securities",
    [
      ["get_market_indicator_candles", { symbol: "KOSDAQ", ...upTo }],
      ["get_candles", { symbol: "V411", ...upTo }],
      ["get_candles", { symbol: "V412", ...upTo }],
      ["get_candles", { symbol: "V418", ...upTo }],
      ["get_candles", { symbol: "V418", ...upTo, adjusted: false }],
      ["get_candles", { symbol: "V411", ...daily, count: 10 }],
    ],
  );
  const first = (answer: typeof index) => {
    const [bar] = answer.result.candles;
    assert.equal(bar.timestamp.slice(0, 10), start);
    return Number(bar.closePrice);
  };
  assert.equal(first(adjusted) * 5, first(raw));
  assert.equal(page.result.candles.length, 10);
  assert.ok(page.result.nextBefore < page.result.candles[9].timestamp);
  const quoted = (
    await callFake("gasang-securities", [
      ["get_quotes", { symbols: "V411,V412" }],
    ])
  )[0].quotes.map((quote: { price: string }) => Number(quote.price));
  const indexRise = 842.1 / first(index);
  assert.ok(quoted[0] / first(behind) < indexRise);
  assert.ok(quoted[1] / first(ahead) > indexRise);
});

test("가짜 시세의 거래일은 장이 끝나야 오늘이 되고 쉬는 날과 미국 날짜를 따로 센다", () => {
  const at = (iso: string) => marketDays(["12-25"], () => Date.parse(iso));
  const open = at("2026-12-24T10:00:00+09:00");
  assert.equal(open.lastClosed("KR"), "2026-12-23");
  assert.equal(open.openDay("KR"), "2026-12-24");
  assert.equal(open.lastClosed("US"), "2026-12-23");
  assert.equal(at("2026-12-24T15:30:00+09:00").lastClosed("KR"), "2026-12-24");
  const closed = at("2026-12-27T12:00:00+09:00");
  assert.equal(closed.lastClosed("KR"), "2026-12-24");
  assert.equal(closed.calendar("KR", "2026-12-25").today.integrated, null);
  // 서머타임에는 미국 정규장이 한국 시각으로 한 시간 일찍 열린다
  const opens = (day: string) =>
    closed.calendar("US", day).today.regularMarket?.startTime.slice(11, 16);
  assert.equal(opens("2026-07-01"), "22:30");
  assert.equal(opens("2026-12-23"), "23:30");
});

test("가짜 플러그인은 묶음 폴더 바로 아래에서 스스로 등록되도록, 폴더 이름과 이름이 같은 선언과 서버 파일을 갖춘다", (t) => {
  const staging = folder(t);
  const ids = stageFakePlugins(staging);
  assert.deepEqual(ids, Object.keys(fakePluginDeclarations()));
  const read = (...at: string[]) =>
    JSON.parse(readFileSync(join(staging, ...at), "utf-8"));
  for (const id of ids) {
    assert.equal(read(id, ".claude-plugin/plugin.json").name, id);
    const declared = read(id, "assistant.json");
    assert.equal(declared.id, id);
    assert.ok(
      !declared.operator_env,
      "운영자 값이 필요하면 카탈로그에서 빠진다",
    );
    assert.ok(existsSync(join(staging, id, "server.js")));
    assert.ok(
      readdirSync(join(staging, id, "skills")).length > 0,
      "스킬 폴더가 없으면 카탈로그에서 빠진다",
    );
  }
  assert.ok(existsSync(join(staging, "stdio.js")));
  // 원문이 없으면 가짜 워크벤치가 옮긴 제안을 거절하지 못한다
  assert.ok(
    existsSync(join(staging, "valuation-ontology/originals/transformer.txt")),
  );
  // 공시까지 원문으로 보면 수치를 적어야 하는 판정 기록을 거절한다
  assert.deepEqual(
    readdirSync(join(staging, "valuation-ontology/originals")).filter((name) =>
      name.startsWith("filing-"),
    ),
    [],
  );
});

test("저장된 상태가 healthy 여도 지금 세 번 이어서 답하지 않으면 unhealthy 로 본다", () => {
  const answers = (list: boolean[]) => {
    let pauses = 0;
    const health = currentHealth(
      "healthy",
      () => list.shift() ?? assert.fail("검사를 더 불렀다"),
      () => pauses++,
    );
    return { health, pauses };
  };
  assert.deepEqual(answers([true]), { health: "healthy", pauses: 0 });
  assert.deepEqual(answers([false, false, true]), {
    health: "healthy",
    pauses: 2,
  });
  assert.deepEqual(answers([false, false, false]), {
    health: "unhealthy",
    pauses: 2,
  });
});

test("저장된 상태가 healthy 가 아니면 다시 검사하지 않고 그대로 쓴다", () => {
  for (const saved of ["starting", "unhealthy", ""])
    assert.equal(
      currentHealth(
        saved,
        () => assert.fail("검사를 불렀다"),
        () => assert.fail("기다렸다"),
      ),
      saved,
    );
});

test("Control Plane jar 는 셸과 사용자 Gradle 설정이 다른 Java 를 가리켜도 저장소가 정한 Java 로 만들고, 없으면 부르기 전에 멈춘다", (t) => {
  const dir = folder(t);
  const jdk = (name: string, version: string) => {
    const home = join(dir, "system", name);
    mkdirSync(join(home, "bin"), { recursive: true });
    writeFileSync(join(home, "bin/javac"), "");
    writeFileSync(join(home, "release"), `JAVA_VERSION="${version}"\n`);
    return home;
  };
  const tools = readFileSync(
    join(import.meta.dirname, "../../.tool-versions"),
    "utf-8",
  );
  const major = /^java \D*(\d+)/m.exec(tools)?.[1];
  assert.ok(major);
  const search = {
    env: { PATH: "", JAVA_HOME: jdk("other", "8.0.1") },
    homeDir: join(dir, "home"),
    systemDirs: [join(dir, "system")],
  };
  assert.throws(() => backendJarGradle("", search), /JDK 를 찾지 못했다/);
  const wanted = jdk("wanted", `${major}.0.1`);
  const gradle = backendJarGradle("", search);
  // 명령 줄의 값만 사용자 전역 설정의 org.gradle.java.home 을 이긴다
  assert.equal(gradle.args[0], `-Dorg.gradle.java.home=${wanted}`);
  assert.equal(gradle.env.JAVA_HOME, wanted);
});

/** 번호가 클수록 나중에 만든 web 이미지 `count` 개다. */
function webImages(count: number) {
  return Array.from({ length: count }, (_, at) => ({
    name: `fos-local-web:${at}`,
    created: at,
  }));
}

const KEPT_WEB = KEPT_IMAGES["fos-local-web"];

test("옛 이미지 정리는 종류마다 최근에 만든 것을 남기고 나머지만 고른다", () => {
  const base = { name: "fos-local-hermes-base:a", created: 0 };
  assert.deepEqual(staleImages([base, ...webImages(KEPT_WEB + 2)], []), [
    "fos-local-web:1",
    "fos-local-web:0",
  ]);
  assert.deepEqual(staleImages(webImages(KEPT_WEB), []), []);
});

test("컨테이너가 쓰는 이미지는 오래됐어도 지울 목록에 넣지 않는다", () => {
  assert.deepEqual(
    staleImages(webImages(KEPT_WEB + 2), ["fos-local-web:0", "mysql:8.4"]),
    ["fos-local-web:1"],
  );
});

test("쓰는 이미지의 바탕 이미지는 더 최근 것이 여럿 있어도 남기고, 아무도 쓰지 않는 바탕만 지운다", () => {
  const bases = ["old", "used", "new1", "new2"].map((tag, created) => ({
    name: `fos-local-hermes-base:${tag}`,
    created,
  }));
  assert.deepEqual(staleImages(bases, ["fos-local-hermes:used-d0cf11e0"]), [
    "fos-local-hermes-base:old",
  ]);
  assert.deepEqual(
    staleImages(bases, ["fos-local-hermes:used-d0cf11e0-root"]),
    ["fos-local-hermes-base:old"],
  );
});

test("사용자 번호를 바꾼 브라우저 이미지를 남기면 쓰는 중이든 최근 것이든 그 바탕도 함께 남긴다", () => {
  const images = ["a", "b", "c", "d"].flatMap((tag, at) => [
    { name: `fos-local-browser:${tag}`, created: at * 2 },
    { name: `fos-local-browser:${tag}-u1000`, created: at * 2 + 1 },
  ]);
  // 최근 셋은 d-u1000, d, c-u1000 이고 a-u1000 은 컨테이너가 쓴다
  assert.deepEqual(staleImages(images, ["fos-local-browser:a-u1000"]), [
    "fos-local-browser:b-u1000",
    "fos-local-browser:b",
  ]);
});

test("로컬 스택이 만들지 않은 이름의 이미지와 태그 없는 이미지는 아무리 많아도 고르지 않는다", () => {
  const others = ["mysql:", "fos-local-webhook:", "x/fos-local-web:"];
  const images = others.flatMap((prefix) =>
    webImages(KEPT_WEB + 2).map(({ created }) => ({
      name: `${prefix}${created}`,
      created,
    })),
  );
  const untagged = Array.from({ length: KEPT_WEB + 2 }, (_, created) => ({
    name: "fos-local-web:<none>",
    created,
  }));
  assert.deepEqual(staleImages([...images, ...untagged], []), []);
});

test("다른 up 이 막 만들어 아직 컨테이너가 없는 이미지는 그 슬롯의 compose.env 를 보고 남기고, 오래전에 적은 파일은 보지 않는다", (t) => {
  const file = join(folder(t), "compose.env");
  writeFileSync(
    file,
    "WEB_TAG=0\nHERMES_TAG=h\nHERMES_DOCKERFILE_TAG=d\nBROWSER_IMAGE=fos-local-browser:b\n",
  );
  const used = recentStackImages([file, `${file}.missing`]);
  for (const name of [
    "fos-local-web:0",
    "fos-local-hermes-base:h",
    "fos-local-hermes:h-d",
    "fos-local-browser:b",
  ])
    assert.ok(used.includes(name), name);
  assert.deepEqual(staleImages(webImages(KEPT_WEB + 1), used), []);
  const yesterday = Date.now() / 1000 - 24 * 60 * 60;
  utimesSync(file, yesterday, yesterday);
  assert.deepEqual(recentStackImages([file]), []);
});

function pruneSteps(calls: string[], steps: Partial<PruneSteps>): PruneSteps {
  return {
    locked: (run) => {
      calls.push("lock");
      run();
      calls.push("unlock");
    },
    images: () => webImages(KEPT_WEB + 2),
    used: () => {
      calls.push("used");
      return [];
    },
    remove: (image) => calls.push(`rm ${image}`),
    log: (message) => calls.push(`log ${message}`),
    ...steps,
  };
}

test("쓰는 이미지를 읽는 일부터 지우는 일까지 잠금 하나 안에서 해서 다른 up 이 그 사이에 쓸 이미지를 정하지 못한다", () => {
  const calls: string[] = [];
  pruneImages(pruneSteps(calls, { log: () => {} }));
  assert.deepEqual(calls, [
    "lock",
    "used",
    "rm fos-local-web:1",
    "rm fos-local-web:0",
    "unlock",
  ]);
});

test("이미지 삭제나 목록 읽기가 실패해도 up 을 실패시키지 않고 한 줄로 알리며, 나머지 이미지는 계속 지운다", () => {
  const calls: string[] = [];
  pruneImages(
    pruneSteps(calls, {
      remove: (image) => {
        if (image.endsWith(":1")) throw new Error("exit 1\nconflict");
      },
    }),
  );
  const logs = calls.filter((call) => call.startsWith("log "));
  assert.equal(logs.length, 2);
  assert.match(logs[0], /1개를 지웠다: fos-local-web:0$/);
  assert.match(
    logs[1],
    /지우지 못했다.*fos-local-web:1\. 첫 까닭: exit 1 conflict$/,
  );

  calls.length = 0;
  pruneImages(
    pruneSteps(calls, {
      used: () => {
        throw new Error("docker 가 답하지 않는다");
      },
    }),
  );
  assert.deepEqual(calls, [
    "lock",
    "log 옛 이미지를 정리하지 못했다. 스택에는 영향이 없다: docker 가 답하지 않는다",
  ]);
});

/** 지금 크기를 `docker system df` 가 적는 꼴로 받아 캐시 정리를 돌리고, 한 일을 차례로 돌려준다. */
function cachePrune(
  size: string,
  limitGb?: string,
  steps: Partial<CachePruneSteps> = {},
): string[] {
  const calls: string[] = [];
  pruneBuildCache(
    {
      size: () => size,
      tryLock: () => {
        calls.push("lock");
        return () => calls.push("unlock");
      },
      prune: (keepBytes) => calls.push(`prune ${keepBytes}`),
      log: (message) => calls.push(`log ${message}`),
      ...steps,
    },
    limitGb,
  );
  return calls;
}

test("빌드 캐시가 상한을 넘을 때만 빌드 잠금을 쥐고 상한까지 줄인다", () => {
  assert.deepEqual(cachePrune("47.85GB"), [
    "lock",
    "prune 20000000000",
    "unlock",
    "log 빌드 캐시가 47.85GB 라 오래 쓰지 않은 것부터 20GB 까지 줄였다",
  ]);
  for (const size of ["0B", "8.192kB", "540.1MB", "20GB"])
    assert.deepEqual(cachePrune(size), [], size);
  assert.equal(cachePrune("1.2TB")[1], "prune 20000000000");
});

test("빌드 캐시 상한은 셸 값으로 바꾸고, 캐시를 모두 비우게 되는 값과 숫자가 아닌 값은 받지 않는다", () => {
  assert.deepEqual(cachePrune("47.85GB", "50"), []);
  assert.equal(cachePrune("47.85GB", "30.5")[1], "prune 30500000000");
  assert.equal(cachePrune("47.85GB", "")[1], "prune 20000000000");
  for (const wrong of ["0", "0.5", "-1", "20GB", "Infinity"]) {
    const calls = cachePrune("47.85GB", wrong);
    assert.equal(calls.length, 1, wrong);
    assert.match(calls[0], /^log .*FOS_LOCAL_BUILD_CACHE_GB/);
  }
});

test("다른 슬롯이 빌드하는 중이면 캐시를 줄이지 않고 건너뛴다", (t) => {
  const lock = join(folder(t), "build.lock");
  const release = tryBuildLock(lock);
  assert.ok(release);
  const busy = cachePrune("47.85GB", undefined, {
    tryLock: () => tryBuildLock(lock),
  });
  assert.equal(busy.length, 1);
  assert.match(busy[0], /^log .*빌드하는 중/);
  assert.ok(existsSync(lock), "남의 잠금을 풀지 않는다");
  release();
  const free = cachePrune("47.85GB", undefined, {
    tryLock: () => tryBuildLock(lock),
  });
  assert.equal(free[0], "prune 20000000000");
  assert.ok(!existsSync(lock));
});

test("캐시 크기를 읽지 못하거나 정리가 실패해도 up 을 실패시키지 않고 한 줄로 알리며 잠금을 푼다", () => {
  const fail = () => {
    throw new Error("exit 1\n답이 없다");
  };
  const notice =
    "log 빌드 캐시를 정리하지 못했다. 스택에는 영향이 없다: exit 1 답이 없다";
  assert.deepEqual(cachePrune("", undefined, { size: fail }), [notice]);
  assert.deepEqual(cachePrune("47.85GB", undefined, { prune: fail }), [
    "lock",
    "unlock",
    notice,
  ]);
  assert.match(cachePrune("많음")[0], /^log .*크기를 읽지 못했다: 많음$/);
});

test("시간 상한을 준 명령은 끝내라는 신호를 무시해도 상한에서 끊고 까닭을 알린다", () => {
  const started = Date.now();
  assert.throws(
    () =>
      sh(
        process.execPath,
        ["-e", "process.on('SIGTERM', () => {}); setTimeout(() => {}, 20000)"],
        undefined,
        500,
      ),
    /0\.5초 안에 끝나지 않아 멈췄다/,
  );
  assert.ok(Date.now() - started < 10_000);
});

const GIB = 1024 ** 3;
const memory = (gib: number) => ({
  bytes: gib * GIB,
  source: "Docker 전체 메모리",
});

test("막 띄운 슬롯은 아직 적게 써도 한 벌 몫으로 세어, 남은 메모리가 모자라면 까닭과 켜진 목록을 알린다", () => {
  const running = [
    { name: "fos-local-mysql", project: "fos-local", bytes: 0.5 * GIB },
    { name: "fos-local-a-mysql", project: "fos-local-a", bytes: 0.1 * GIB },
  ];
  assert.equal(slotMemoryProblem("fos-local-b", memory(9), running), undefined);
  const problem = slotMemoryProblem("fos-local-b", memory(8.9), running);
  assert.ok(problem);
  assert.match(problem, /3\.0GiB.*8\.9GiB.*2\.9GiB/);
  assert.match(problem, /default\(0\.5GiB\), a\(0\.1GiB\)/);
});

test("메모리가 모자라면 켜진 슬롯마다 비서가 마지막으로 요청받은 때를 알린다", () => {
  const running = [
    { name: "fos-local-mysql", project: "fos-local", bytes: 0.5 * GIB },
    { name: "fos-local-a-mysql", project: "fos-local-a", bytes: 0.1 * GIB },
    { name: "browser-1", bytes: 1 * GIB },
  ];
  const problem = slotMemoryProblem(
    "fos-local-b",
    memory(4),
    running,
    (project) => (project === "fos-local-a" ? "어제" : "방금"),
  );
  assert.match(
    problem ?? "",
    /default: .* 방금\n {2}a: .* 어제\n그 밖의 컨테이너/,
  );
  // 띄울 수 있으면 다른 슬롯의 DB 에 묻지 않는다
  slotMemoryProblem("fos-local-b", memory(20), running, () =>
    assert.fail("묻지 않는다"),
  );
});

test("마지막으로 요청받은 때는 시각과 지난 시간으로 적고, 읽지 못하면 모른다고 적는다", () => {
  const now = new Date("2026-12-25T03:00:00Z");
  const text = (answer: string) => lastRequestText(answer, now);
  assert.equal(text("300\n"), "2026-12-25 11:55 KST(5분 전)");
  assert.match(text("7200"), /10:00 KST\(2시간 전\)/);
  assert.match(text("259200"), /\(3일 전\)/);
  assert.match(text("NULL\n"), /대화한 적이 없다/);
  assert.equal(text(""), "모름");
});

test("--no-reattach 는 backend 를 띄울 때만 받고, 주지 않으면 칸을 두지 않는다", () => {
  assert.deepEqual(parseUpArgs(["--no-reattach"]), {
    services: [],
    noDeps: false,
    noReattach: true,
  });
  assert.equal(parseUpArgs(["backend", "--no-reattach"]).noReattach, true);
  // web 을 띄우면 compose 가 backend 도 다시 만든다
  assert.equal(parseUpArgs(["web", "--no-reattach"]).noReattach, true);
  for (const args of [["hermes"], ["web", "--no-deps"]])
    assert.throws(() => parseUpArgs([...args, "--no-reattach"]), /backend/);
  assert.deepEqual(reattachEnv(true), {});
  const [[key, value]] = Object.entries(reattachEnv(false));
  assert.equal(value, "-");
  // 이름이 application.yml 의 칸과 어긋나면 아무 말 없이 켜진 채 돈다
  const yml = readFileSync(
    new URL(
      "../../backend/core/src/main/resources/application.yml",
      import.meta.url,
    ),
    "utf-8",
  );
  assert.equal(key, "ASSISTANT_CONNECTOR_BINDING_DRIFTCRON");
  assert.match(
    yml,
    /\n {2}connector:\n(?: {4}.*\n|\n)*? {4}binding:\n(?: {6}.*\n)*? {6}drift-cron: "0 /,
  );
});

test("한 벌 몫보다 많이 쓰는 슬롯과 슬롯 밖의 컨테이너는 실제로 쓰는 만큼 뺀다", () => {
  const running = [
    { name: "fos-local-hermes", project: "fos-local", bytes: 2 * GIB },
    { name: "fos-local-backend", project: "fos-local", bytes: 2 * GIB },
    { name: "browser-1", bytes: 1 * GIB },
  ];
  assert.equal(slotMemoryProblem("fos-local-b", memory(8), running), undefined);
  assert.match(
    slotMemoryProblem("fos-local-b", memory(7.9), running) ?? "",
    /browser-1\(1\.0GiB\)/,
  );
});

test("이미 켜진 슬롯을 다시 띄우는 것은 메모리가 모자라도 막지 않는다", () => {
  const running = [
    { name: "fos-local-a-web", project: "fos-local-a", bytes: 4 * GIB },
  ];
  assert.equal(slotMemoryProblem("fos-local-a", memory(4), running), undefined);
  assert.ok(slotMemoryProblem("fos-local-b", memory(4), running));
});

test("이미지에서 슬롯 라벨을 물려받은 브라우저와 실행 공간, Langfuse 는 켜진 슬롯으로 세지 않는다", () => {
  const ps = [
    "a1\tfos-local-a-web\tfos-local-a\t1",
    "b1\thermes-1\tfos-local\t",
    "c1\tfos-local-langfuse-web\tfos-local-langfuse\t1",
    "d1\tother-db",
  ].join("\n");
  const stats = [
    "a1\t512MiB / 1GiB",
    "b1\t1.5GiB / 2GiB",
    "c1\t100KiB / 1GiB",
    "d1\t-- / --",
  ].join("\n");
  assert.deepEqual(runningContainers(ps, stats), [
    { name: "fos-local-a-web", project: "fos-local-a", bytes: 0.5 * GIB },
    { name: "hermes-1", project: undefined, bytes: 1.5 * GIB },
    { name: "fos-local-langfuse-web", project: undefined, bytes: 100 * 1024 },
    { name: "other-db", project: undefined, bytes: 0 },
  ]);
});

test("모르는 꼴의 메모리 값은 0 으로 세지 않고 멈춘다", () => {
  assert.throws(
    () => runningContainers("a1\tx\t\t", "a1\t많음 / 1GiB"),
    /메모리.*많음/,
  );
});

describe(
  "로컬 스택",
  { concurrency: Math.min(4, availableParallelism()) },
  () => {
    for (const [name, run] of cases) nodeTest(name, run);
  },
);
