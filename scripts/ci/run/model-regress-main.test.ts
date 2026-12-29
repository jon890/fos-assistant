import "../../../infra/local/shared/test-slot.ts";

import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import { publishFailure } from "../browser/e2e-ci.mjs";
import { readQualityBundles } from "../../../infra/local/shared/quality-bundles.ts";
import { parseScenario, type Scenario } from "../../dev/regress/scenario.ts";
import {
  COMMON_INPUTS,
  ISSUE,
  INTERVAL_MS,
  RECHECK_MS,
  chooseQueue,
  dailyQueue,
  inputValues,
  inputsIn,
  leftover,
  nextQueue,
  parseState,
  previousRun,
  openNotices,
  pausedScenarios,
  recordEnvironment,
  type Results,
  reasonToWait,
  reportable,
  reusable,
  reusableForPull,
  settledResults,
} from "./model-regress-main.ts";
import {
  ALLOWED_SCENARIOS,
  mainResult,
  type MainResult,
} from "./model-regress.ts";

const SHA = "a".repeat(40);
const NOW = Date.parse("2026-12-28T12:00:00Z");
const state = (ago: number, pending: string[] = []) => ({
  startedAt: new Date(NOW - ago).toISOString(),
  commit: SHA,
  pending,
  results: {},
});

test("앞 실행이 시작된 지 두 시간이 넘고 돌 시나리오가 있을 때만 시작한다", () => {
  assert.equal(INTERVAL_MS, 7_200_000);
  const over = state(INTERVAL_MS + 1);
  assert.equal(reasonToWait(undefined, ["a"], false, NOW), undefined);
  assert.equal(reasonToWait(over, ["a"], false, NOW), undefined);
  assert.match(
    reasonToWait(state(INTERVAL_MS), ["a"], false, NOW)!,
    /두 시간이 넘지 않았다/,
  );
  assert.match(reasonToWait(over, [], false, NOW)!, /시나리오가 없다/);
});

test("하루 한 번의 정기 검사는 두 시간 간격을 보지 않지만 돌 것이 없거나 사람이 시작했으면 돌지 않는다", () => {
  const just = state(1);
  assert.equal(reasonToWait(just, ["a"], false, NOW, true), undefined);
  assert.match(reasonToWait(just, [], false, NOW, true)!, /시나리오가 없다/);
  assert.match(reasonToWait(just, ["a"], true, NOW, true)!, /사람이 시작한/);
});

test("사람이 시작한 실행이 돌거나 기다리면 시작하지 않는다", () => {
  assert.match(
    reasonToWait(undefined, ["a"], true, NOW)!,
    /사람이 시작한 실행/,
  );
});

test("지난번에 남은 시나리오를 먼저 돌고 새로 걸린 것을 뒤에 한 번만 붙인다", () => {
  assert.deepEqual(nextQueue(["c", "d"], ["a", "c", "e"]), [
    "c",
    "d",
    "a",
    "e",
  ]);
});

test("끝내지 못한 맨 앞의 시나리오는 맨 뒤로 가서 뒤의 것을 막지 않는다", () => {
  assert.deepEqual(leftover(["a", "b", "c", "d"], ["a"]), ["c", "d", "b"]);
  assert.deepEqual(leftover(["a", "b"], ["a", "b"]), []);
  // 하나도 끝내지 못하는 실행이 이어져도 모두 한 번씩 맨 앞에 온다
  let queue = ["a", "b", "c"];
  const heads = [];
  for (let i = 0; i < 3; i += 1) {
    heads.push(queue[0]);
    queue = leftover(queue, []);
  }
  assert.deepEqual(heads, ["a", "b", "c"]);
});

test("상태의 모양이 다르면 없는 것으로 보고, 허용 목록에서 빠진 시나리오는 버린다", () => {
  const good = state(0, ["chat-today-date", "no-such"]);
  assert.deepEqual(parseState(JSON.stringify(good)), {
    ...good,
    pending: ["chat-today-date"],
  });
  for (const bad of [
    "",
    "{}",
    "null",
    JSON.stringify({ ...good, commit: "--output=x" }),
    JSON.stringify({ ...good, startedAt: "어제" }),
    JSON.stringify({ ...good, pending: "chat-today-date" }),
    JSON.stringify({ ...good, results: undefined }),
    JSON.stringify({ ...good, results: null }),
  ])
    assert.equal(parseState(bad), undefined, bad);
});

const artifact = (id: number, over: object = {}, expired = false) => ({
  expired,
  created_at: `2026-12-28T0${id}:00:00Z`,
  workflow_run: {
    id,
    head_branch: "main",
    repository_id: 1,
    head_repository_id: 1,
    ...over,
  },
});
const OWN = {
  event: "workflow_run",
  path: ".github/workflows/model-regress.yml",
  status: "completed",
};

test("상태는 main 에서 저절로 시작한 실행이 올린 것만, 가장 최근 것으로 읽는다", async () => {
  const runs: Record<number, typeof OWN> = {
    1: OWN,
    // 하루 한 번의 정기 검사다
    2: { ...OWN, event: "schedule" },
    // PR 의 코드가 도는, 사람이 시작한 실행과 다른 workflow 다
    3: { ...OWN, event: "workflow_dispatch" },
    4: { ...OWN, path: ".github/workflows/ci.yml" },
  };
  const find = (list: ReturnType<typeof artifact>[]) =>
    previousRun(list, async (id) => runs[id] ?? OWN);
  assert.equal(await find([artifact(1), artifact(2)]), 2);
  assert.equal(
    await find([
      artifact(8, { head_repository_id: 2 }),
      artifact(7, { head_branch: "feature" }),
      artifact(6, {}, true),
      artifact(4),
      artifact(3),
      artifact(1),
    ]),
    1,
  );
  assert.equal(await find([artifact(3)]), undefined);
  assert.equal(await find([]), undefined);
});

test("틀린 시나리오와 까닭을 모르는 멈춤만 이슈로 알리고, 한도와 시간 상한, 취소는 알리지 않는다", () => {
  const failures = [{ scenario: "a", lines: ["- a/q: 통과 0/3"] }];
  const wrong = { name: "a", lines: ["- a/q: 통과 0/3"] };
  for (const stopped of [
    undefined,
    "모델 한도에 걸려 멈췄다",
    "run 단계가 시간 상한 90분을 넘었다",
  ])
    assert.deepEqual(
      reportable(
        { finished: ["a"], passed: [], failures, unjudged: [], stopped },
        "failure",
      ),
      [wrong],
    );
  assert.deepEqual(
    reportable(
      {
        finished: ["a"],
        passed: [],
        failures,
        unjudged: ["- b/q: 통과 2/3, 실행 실패 1번"],
        stopped: "스택을 띄우지 못했다(build-images)",
      },
      "failure",
    ),
    [
      wrong,
      {
        name: "(실행)",
        lines: [
          "- 까닭: 스택을 띄우지 못했다(build-images)",
          "- b/q: 통과 2/3, 실행 실패 1번",
        ],
      },
    ],
  );
  assert.deepEqual(reportable(null, "cancelled"), []);
  assert.deepEqual(reportable(null, "failure"), [
    { name: "(실행)", lines: ["- 까닭: 앞 단계가 멈췄다(까닭 모름)"] },
  ]);
});

test("확인한 커밋과 남은 시나리오를 다음 실행이 읽을 파일로 남기고, 결과가 없으면 모두 남긴다", () => {
  const BEFORE = { value: "b".repeat(64) };
  const settle = (result: string) => {
    const file = join(
      mkdtempSync(join(tmpdir(), "fos-model-regress-")),
      "state/state.json",
    );
    const { status, stderr } = spawnSync(
      process.execPath,
      ["scripts/ci/run/model-regress-main.ts", "settle"],
      {
        encoding: "utf8",
        env: {
          ...process.env,
          GITHUB_SHA: SHA,
          QUEUE: "chat-today-date connected-facts workspace-shell",
          STARTED_AT: "2026-12-28T12:00:00.000Z",
          RESULT: result,
          WAITING: "subtask-retry",
          RESULTS: JSON.stringify({ "connected-facts": BEFORE }),
          STATE_FILE: file,
        },
      },
    );
    assert.equal(status, 0, stderr);
    return parseState(readFileSync(file, "utf8"));
  };
  const at = "2026-12-28T12:00:00.000Z";
  const models = ["claude-sonnet-5-6"];
  assert.deepEqual(
    settle(
      JSON.stringify({
        finished: ["chat-today-date"],
        passed: [{ scenario: "chat-today-date", models, count: 3 }],
        failures: [],
      }),
    ),
    {
      startedAt: at,
      commit: SHA,
      pending: ["subtask-retry", "workspace-shell", "connected-facts"],
      results: {
        "connected-facts": BEFORE,
        "chat-today-date": {
          value: inputsIn(process.cwd()).get("chat-today-date"),
          pass: { commit: SHA, models, count: 3, at },
        },
      },
    },
  );
  const none = settle("");
  assert.equal(none?.pending.length, 4);
  assert.deepEqual(none?.results, { "connected-facts": BEFORE });
});

// ---------- 앞 결과를 다시 쓰기 ----------

const BUNDLE = "backend/quality/src/main/resources/quality/bundles";
const scenario = (name: string, paths: string[], source: string): Scenario =>
  parseScenario(name, JSON.stringify({ useBundle: source, paths }), [
    `${BUNDLE}/${source}.json`,
  ]);
/** 앞의 둘만 여기서 돈다. 셋째는 허용 목록에 없는 시나리오다. */
const SCENARIOS = [
  scenario(
    "chat-today-date",
    [
      "backend/chat/",
      "backend/core/src/main/resources/db/instructions/connected-facts.md",
    ],
    "one",
  ),
  scenario("connected-facts", ["backend/facts/"], "two"),
  scenario("no-such", ["backend/other/"], "three"),
];
const FILES: Record<string, string> = {
  "infra/local/model-account/personal-subscription.ts": "0",
  "infra/local/stack/up.ts": "0",
  "hermes/judge-profile/config.yaml.template": "0",
  "backend/core/src/main/resources/db/instructions/connected-facts.md": "0",
  "backend/core/src/main/resources/db/instructions/changes/answer-format/1.md":
    "0",
  "backend/chat/Chat.java": "0",
  "backend/facts/Facts.java": "0",
  "backend/other/Other.java": "0",
  "backend/unknown/New.java": "0",
  [`${BUNDLE}/one.json`]: "0",
  [`${BUNDLE}/two.json`]: "0",
  [`${BUNDLE}/three.json`]: "0",
  "docs/prd.md": "0",
  "backend/core/src/test/java/ATest.java": "0",
  "web/src/app/page.tsx": "0",
};
const valuesWith = (over: Record<string, string> = {}) =>
  inputValues(
    SCENARIOS,
    Object.entries({ ...FILES, ...over }).map(
      ([file, content]) => `100644 blob ${content}\t${file}`,
    ),
  );
const passAt = (ago: number, count = 3) => ({
  commit: SHA,
  models: ["claude-sonnet-5-6"],
  count,
  at: new Date(NOW - ago).toISOString(),
});
const DAY = 24 * 60 * 60_000;

test("모델 설정, 받는 글, 코드, 문항 가운데 하나라도 바뀌면 다시 돌고 모두 같으면 앞 결과를 쓴다", () => {
  const before = valuesWith();
  const again = (over: Record<string, string>) => {
    const after = valuesWith(over);
    return [...before.keys()].filter(
      (name) =>
        !reusable(
          { value: before.get(name)!, pass: passAt(0) },
          after.get(name),
          3,
        ),
    );
  };
  const both = ["chat-today-date", "connected-facts"];
  assert.deepEqual(again({}), []);
  for (const [file, names] of [
    // 답하는 모델과 판단 모델
    ["infra/local/model-account/personal-subscription.ts", both],
    ["hermes/judge-profile/config.yaml.template", both],
    // 지시문과 도구 설명. 한 시나리오만 적었어도 모든 실행이 받는다
    [
      "backend/core/src/main/resources/db/instructions/connected-facts.md",
      both,
    ],
    [
      "backend/core/src/main/resources/db/instructions/changes/answer-format/1.md",
      both,
    ],
    // 코드
    ["backend/chat/Chat.java", ["chat-today-date"]],
    ["backend/facts/Facts.java", ["connected-facts"]],
    ["infra/local/stack/up.ts", both],
    // 문항과 통과 기준
    [`${BUNDLE}/one.json`, ["chat-today-date"]],
    [`${BUNDLE}/two.json`, ["connected-facts"]],
    [`${BUNDLE}/three.json`, []],
    // 문서와 테스트, 화면은 답에 닿지 않는다
    ["docs/prd.md", []],
    ["backend/core/src/test/java/ATest.java", []],
    ["web/src/app/page.tsx", []],
  ] as const)
    assert.deepEqual(again({ [file]: "1" }), names, file);
});

test("어느 시나리오에 걸리는지 모르는 파일이 바뀌거나 생기면 모든 시나리오를 다시 돌게 한다", () => {
  const before = valuesWith();
  // 여기서 돌지 않는 시나리오만 적은 파일도 모르는 파일이다
  for (const file of [
    "backend/unknown/New.java",
    "backend/other/Other.java",
    "new-folder/a.txt",
  ])
    for (const [name, value] of valuesWith({ [file]: "1" }))
      assert.notEqual(value, before.get(name), `${file} ${name}`);
});

test("허용한 시나리오는 모두 입력의 값이 있고, 함께 쓰는 설정의 경로는 저장소에 있다", () => {
  assert.deepEqual(
    [...inputsIn(process.cwd()).keys()].toSorted(),
    [...ALLOWED_SCENARIOS].toSorted(),
  );
  const files = spawnSync("git", ["ls-files"], { encoding: "utf8" })
    .stdout.split("\n")
    .filter(Boolean);
  for (const prefix of COMMON_INPUTS)
    assert.ok(
      files.some((file) => file.startsWith(prefix)),
      prefix,
    );
  // 실제 묶음에서 모든 실행에 닿는 파일을 바꾸면, 그 경로를 적지 않은 시나리오의 값도 달라진다
  const real = [...readQualityBundles().scenarios].map(
    ([name, { text, sources }]) => parseScenario(name, text, sources),
  );
  const main = "backend/core/src/main";
  const code = `${main}/java/com/bifos/assistant`;
  for (const file of [
    "infra/local/model-account/personal-subscription.ts",
    "infra/local/stack/prepare.ts",
    "hermes/profile-template/config.yaml.template",
    "backend/core/src/main/resources/db/instructions/changes/answer-format/1.md",
    "backend/core/src/main/resources/db/instructions/connected-facts.md",
    `${code}/context/application/SharedInstructions.java`,
    // 한 시나리오만 `paths` 에 적었거나 폴더째 적은 코드다
    `${code}/chat/turn/application/ChatDeliveryInput.java`,
    `${code}/usage/execution/domain/AgentExecution.java`,
    `${code}/connector/payment/application/PaymentFlows.java`,
    `${main}/resources/mcp/browser-tools.json`,
    `${main}/resources/mcp/schemas/agent_delegate_steps.json`,
    `${main}/resources/application.yml`,
  ]) {
    assert.ok(files.includes(file), `${file} 이 저장소에 없다`);
    const at = (blob: string) =>
      inputValues(real, [`100644 blob ${blob}\t${file}`]);
    const before = at("0");
    assert.equal(before.size, ALLOWED_SCENARIOS.length);
    for (const [name, value] of at("1"))
      assert.notEqual(value, before.get(name), `${file} ${name}`);
  }
});

test("실패했거나 정한 횟수를 채우지 못한 결과는 입력이 같아도 다시 쓰지 않는다", () => {
  assert.ok(reusable({ value: "v", pass: passAt(0) }, "v", 3));
  assert.equal(reusable({ value: "v" }, "v", 3), undefined);
  assert.equal(reusable({ value: "v", pass: passAt(0, 2) }, "v", 3), undefined);
  assert.equal(reusable({ value: "v", pass: passAt(0) }, "w", 3), undefined);
  assert.equal(reusable(undefined, undefined, 3), undefined);
});

test("사람이 고른 PR 은 이레가 넘은 통과를 쓰지 않는다", () => {
  const at = (ago: number) =>
    reusableForPull({ value: "v", pass: passAt(ago) }, "v", 3, NOW);
  assert.ok(at(0));
  assert.ok(at(RECHECK_MS));
  assert.equal(at(RECHECK_MS + 1), undefined);
  assert.equal(reusableForPull({ value: "v" }, "v", 3, NOW), undefined);
  assert.equal(
    reusableForPull({ value: "v", pass: passAt(0) }, "w", 3, NOW),
    undefined,
  );
});

test("끝난 시나리오만 결과를 남기고, 틀린 시나리오는 앞의 통과를 지우고, 판정하지 못한 것은 적지 않는다", () => {
  const before = {
    a: { value: "old", pass: passAt(DAY) },
    b: { value: "v", pass: passAt(DAY) },
    c: { value: "old", pass: passAt(DAY) },
  };
  const values = new Map(["a", "b", "c", "d"].map((name) => [name, "v"]));
  const models = ["claude-sonnet-5-6"];
  assert.deepEqual(
    settledResults(
      before,
      values,
      {
        finished: ["a", "b"],
        passed: [{ scenario: "a", models, count: 3 }],
        failures: [{ scenario: "b", lines: [] }],
        unjudged: ["- d/q: 실행 실패 1번"],
      },
      SHA,
      passAt(0).at,
    ),
    { a: { value: "v", pass: passAt(0) }, b: { value: "v" }, c: before.c },
  );
  assert.deepEqual(settledResults(before, values, null, SHA, ""), before);
});

test("정기 검사는 달라졌는데 돌지 않은 것을 먼저, 통과한 지 이레가 넘은 것을 오래된 순서로 고른다", () => {
  assert.equal(RECHECK_MS, 7 * DAY);
  const values = new Map(
    ["recent", "week", "old", "oldest", "wrong", "changed", "never"].map(
      (name) => [name, "v"],
    ),
  );
  const results = {
    recent: { value: "v", pass: passAt(6 * DAY) },
    week: { value: "v", pass: passAt(RECHECK_MS) },
    old: { value: "v", pass: passAt(8 * DAY) },
    oldest: { value: "v", pass: passAt(20 * DAY) },
    // 틀린 채 입력이 그대로다
    wrong: { value: "v" },
    changed: { value: "u", pass: passAt(DAY) },
  };
  assert.deepEqual(dailyQueue(results, values, NOW), {
    changed: ["changed", "never"],
    old: ["oldest", "old"],
  });
});

test("남은 것과 새로 걸린 것 가운데 앞 결과가 있으면 돌지 않고, 정기 검사는 달라진 것을 먼저 돈다", () => {
  const passOf = (name: string) =>
    name.startsWith("same") ? passAt(0) : undefined;
  assert.deepEqual(chooseQueue([], ["same-1", "new"], passOf), {
    queue: ["new"],
    reused: ["same-1"],
    waiting: [],
  });
  assert.deepEqual(
    chooseQueue(["new"], ["same-1"], passOf, {
      changed: ["changed"],
      old: ["same-2"],
    }),
    { queue: ["new", "changed", "same-2"], reused: ["same-1"], waiting: [] },
  );
});

test("끝내지 못한 재확인 하나가 다음 정기 검사에서 뒤의 재확인을 막지 않는다", () => {
  const passOf = () => passAt(8 * DAY);
  const daily = { changed: [], old: ["a", "b", "c"] };
  const first = chooseQueue([], [], passOf, daily).queue;
  assert.deepEqual(first, ["a", "b", "c"]);
  // a 에서 멈췄다. 사이에 머지된 뒤의 실행이 끼어도 순서를 지킨다
  const merged = chooseQueue(leftover(first, []), [], passOf);
  assert.deepEqual(merged.queue, []);
  assert.deepEqual(merged.waiting, ["b", "c", "a"]);
  assert.deepEqual(
    chooseQueue(merged.waiting, [], passOf, daily).queue,
    merged.waiting,
  );
});

test("입력이 달라진 시나리오 둘이 계속 멈춰도 이레가 지난 재확인은 돈다", () => {
  const passOf = (name: string) =>
    name.startsWith("x") ? undefined : passAt(8 * DAY);
  const daily = { changed: ["x1", "x2"], old: ["b", "c"] };
  // 맨 앞의 것이 x 면 거기서 멈추고, 아니면 재확인이 돈 것이다
  let pending: string[] = [];
  const heads = [];
  for (let day = 0; day < 3; day += 1) {
    const { queue } = chooseQueue(pending, [], passOf, daily);
    heads.push(queue[0]);
    pending = leftover(queue, []);
    for (let merge = 0; merge < 2; merge += 1) {
      const next = chooseQueue(pending, [], passOf);
      pending = [...next.waiting, ...leftover(next.queue, [])];
    }
  }
  assert.deepEqual(heads, ["x1", "b", "c"]);
});

test("상태에서 모양이 다른 결과와 허용하지 않은 시나리오의 결과는 버린다", () => {
  const value = "c".repeat(64);
  const results = {
    "chat-today-date": { value, pass: passAt(0) },
    "connected-facts": { value },
    "workspace-shell": { value: "짧은 값", pass: passAt(0) },
    "subtask-retry": { value, pass: { ...passAt(0), at: "어제" } },
    "no-such": { value, pass: passAt(0) },
  };
  assert.deepEqual(
    Object.keys(parseState(JSON.stringify({ ...state(0), results }))!.results),
    ["chat-today-date", "connected-facts"],
  );
});

test("같은 입력에서 같은 스택 오류가 세 번 이어지면 처음과 쉬는 때만 알리고 맨 앞 시나리오만 쉰다", async () => {
  const [a, b] = ALLOWED_SCENARIOS;
  const values = new Map([
    [a, "a".repeat(64)],
    [b, "b".repeat(64)],
  ]);
  const result = {
    finished: [],
    passed: [],
    failures: [],
    unjudged: [],
    stopped: "스택을 띄우지 못했다(build-images)",
  };
  let results: Results = {};
  const issue = {
    number: 7,
    state: "open",
    user: { login: "github-actions[bot]" },
    body: `<!-- model-regress-failure:${createHash("sha256").update("(실행)").digest("hex")} -->\n<!-- model-regress-run:1:1 -->`,
  };
  let comment = "";
  const read = async (method: string, route: string) => {
    assert.equal(method, "GET");
    assert.ok(route.startsWith("repos/owner/project/issues"));
    return route.includes("/comments")
      ? [{ ...issue, body: comment }]
      : [issue];
  };
  for (const count of [1, 2, 3]) {
    results = recordEnvironment(results, values, [a, b], result, count + ":1");
    const notices = reportable(result, "failure", results, [a, b]);
    assert.equal(notices.length, count === 2 ? 0 : 1);
    if (count === 1) issue.body += "\n" + notices[0].lines.join("\n");
    if (count === 3) comment = notices[0].lines.join("\n");
    if (count === 3) assert.match(notices[0].lines.join(" "), /3회.*쉽니다/);
    results = parseState(
      JSON.stringify({ ...state(0, [a, b]), results }),
    )!.results;
    const paused = await pausedScenarios(
      results,
      values,
      read,
      "owner/project",
    );
    assert.deepEqual(paused, count === 3 ? [a] : []);
    for (const daily of [undefined, { changed: [a, b], old: [] }]) {
      const plan = chooseQueue([a, b], [a], () => undefined, daily, paused);
      assert.deepEqual(plan.queue, count === 3 ? [b] : [a, b]);
      assert.deepEqual(plan.waiting, paused);
    }
  }
  const check = (reply: (method: string, route: string) => Promise<unknown>) =>
    pausedScenarios(structuredClone(results), values, reply, "owner/project");
  assert.deepEqual(await check(async () => []), []);
  assert.deepEqual(
    await check(async () => [{ ...issue, state: "closed" }]),
    [],
  );
  assert.deepEqual(
    await check(async () => [{ ...issue, user: { login: "someone" } }]),
    [],
  );
  assert.deepEqual(
    await check(async () => {
      throw Error("조회 실패");
    }),
    [],
  );
  values.set(a, "c".repeat(64));
  assert.deepEqual(await check(read), []);
});

test("환경 문제는 시나리오마다 세고 다른 원인과 입력에서는 처음부터 센다", () => {
  const [a, b] = ALLOWED_SCENARIOS;
  const values = new Map([
    [a, "a".repeat(64)],
    [b, "b".repeat(64)],
  ]);
  const result = {
    finished: [a],
    passed: [],
    failures: [{ scenario: a, lines: ["기준 미달"] }],
    unjudged: [`- ${b}/q: 통과 0/3, 환경 문제 1번 (모델 모름)`],
  };
  const record = (before: Results, raw: MainResult | null = result) =>
    recordEnvironment(before, values, [a, b], raw, "1:1");
  const twice = record(record({}));
  assert.equal(twice[b].environment?.count, 2);
  assert.deepEqual(reportable(result, "failure", twice, [a, b]), [
    { name: a, lines: ["기준 미달"] },
  ]);
  const stack = {
    ...result,
    finished: [],
    failures: [],
    unjudged: [],
    stopped: "스택을 띄우지 못했다(compose-up)",
  };
  assert.equal(
    recordEnvironment(twice, values, [b], stack, "2:1")[b].environment?.count,
    1,
  );
  const waiting = recordEnvironment(twice, values, [a, b], stack, "3:1");
  assert.deepEqual(waiting[b], twice[b]);
  assert.deepEqual(
    reportable(stack, "failure", waiting, [a, b]).map((it) => ({
      ...it,
      lines: it.lines.filter((line) => !line.startsWith("<!--")),
    })),
    reportable(stack, "failure"),
  );
  for (const stopped of [
    "모델 한도에 걸려 멈췄다",
    "run 단계가 시간 상한 90분을 넘었다",
    "비공개 원문",
  ]) {
    const recorded = record(twice, { ...result, unjudged: [], stopped });
    assert.deepEqual(recorded, twice);
    assert.ok(!JSON.stringify(recorded).includes("비공개 원문"));
  }
  assert.deepEqual(record(twice, null), twice);
  assert.ok(
    !record(twice, {
      ...result,
      unjudged: [`- ${b}/q: 통과 0/3, 실행 실패 1번 (모델 모름)`],
    })[b]?.environment,
  );
  values.set(b, "c".repeat(64));
  assert.equal(record(twice)[b].environment?.count, 1);
});

test("첫 차례에서 환경 문제로 번갈아 멈춰도 뒤에서 기다린 횟수를 지우지 않고 각각 세 번째에 쉰다", () => {
  const [a, b] = ALLOWED_SCENARIOS;
  const values = new Map([
    [a, "a".repeat(64)],
    [b, "b".repeat(64)],
  ]);
  let results: Results = {};
  let queue = [a, b];
  const notices: string[] = [];
  for (let turn = 1; turn <= 6; turn++) {
    const name = queue[0];
    const result = {
      finished: [],
      passed: [],
      failures: [],
      unjudged: [`- ${name}/(실행): 통과 0/1, 환경 문제 1번 (모델 모름)`],
      stopped:
        "회귀 실행기가 멈췄다. 실행이 연이어 실패했거나 환경을 되돌리지 못했다. 모델 한도인지는 확인되지 않았다",
    };
    const retry = recordEnvironment(
      results,
      values,
      queue,
      result,
      turn + ":2",
    );
    results = recordEnvironment(results, values, queue, result, turn + ":1");
    notices.push(
      ...reportable(result, "failure", results, queue).map((it) =>
        it.lines.join(" "),
      ),
    );
    const sent = new Set(
      notices.flatMap((body) =>
        [
          ...body.matchAll(
            /<!-- model-regress-environment:([0-9a-f]{64}) -->/g,
          ),
        ].map((match) => match[1]),
      ),
    );
    assert.deepEqual(
      reportable(result, "failure", retry, queue, false, sent),
      [],
    );
    queue = leftover(queue, []).filter(
      (it) => results[it]?.environment?.count !== 3,
    );
  }
  assert.deepEqual(queue, []);
  assert.equal(notices.length, 4);
  assert.equal(notices.filter((line) => line.includes("쉽니다")).length, 2);
});

test("세 번째 실패 뒤 상태를 올리지 않는 재실행은 쉬는 알림을 되풀이하지 않고 답변 실패를 알린다", async () => {
  const [a, b] = ALLOWED_SCENARIOS;
  const result = {
    finished: [b],
    passed: [],
    failures: [{ scenario: b, lines: ["기준 미달"] }],
    unjudged: [],
    stopped: "스택을 띄우지 못했다(build-images)",
  };
  const posts: string[] = [];
  const api = async (
    method: string,
    route: string,
    data?: { body: string },
  ) => {
    if (route.includes("/labels")) return [{ name: ISSUE.label }];
    if (method === "GET") return [];
    posts.push(data!.body);
  };
  for (const attempt of ["1", "2"]) {
    const results = {
      [a]: {
        value: "a".repeat(64),
        environment: {
          cause: result.stopped,
          count: 3,
          notice: "9:" + attempt,
        },
      },
    };
    for (const { name, lines } of reportable(
      result,
      "failure",
      results,
      [a, b],
      attempt === "1",
    ))
      await publishFailure(
        name,
        api,
        {
          repository: "owner/project",
          runId: "9",
          attempt,
          serverUrl: "https://example.org",
        },
        ISSUE,
        lines,
      );
  }
  assert.equal(posts.filter((body) => body.includes("쉽니다")).length, 1);
  assert.equal(posts.filter((body) => body.includes("기준 미달")).length, 2);
});

for (const [reason, stopped] of [
  ["모델 한도로", "모델 한도에 걸려 멈췄다"],
  ["시간 상한으로", "run 단계가 시간 상한 90분을 넘었다"],
  ["취소로", null],
] as const) {
  test(`${reason} 첫 차례에서 멈추면 다음 시나리오의 환경 실패 두 번을 유지하고 다음 실패 때 쉰다`, () => {
    const [a, b] = ALLOWED_SCENARIOS;
    const values = new Map([
      [a, "a".repeat(64)],
      [b, "b".repeat(64)],
    ]);
    const failure = {
      finished: [],
      passed: [],
      failures: [],
      unjudged: [`- ${b}/q: 통과 0/3, 환경 문제 1번 (모델 모름)`],
    };
    const fail = (before: Results) =>
      recordEnvironment(before, values, [b], failure, "1:1");
    const twice = fail(fail({}));
    const result = stopped
      ? { ...failure, finished: [a], unjudged: [], stopped }
      : null;
    const job = stopped ? "success" : "cancelled";
    const next = recordEnvironment(twice, values, [a, b], result, "2:1");
    assert.deepEqual(next, twice);
    assert.deepEqual(reportable(result, job, next, [a, b]), []);
    assert.equal(fail(next)[b].environment?.count, 3);
  });
  test(`${reason} 뒤 차례에서 멈춰도 먼저 확인한 환경 오류는 세 번 누적해 한 번만 중단을 알린다`, () => {
    const [a, b] = ALLOWED_SCENARIOS;
    const values = new Map([
      [a, "a".repeat(64)],
      [b, "b".repeat(64)],
    ]);
    const queue = [a, b];
    const result = mainResult(
      new Map(queue.map((name) => [name, { questions: ["q"], repeat: 1 }])),
      (name) =>
        name === a
          ? {
              commit: SHA,
              cells: [
                {
                  scenario: a,
                  question: "q",
                  passed: 0,
                  runs: 1,
                  elapsedMs: 10,
                  models: [],
                  failures: ["ENVIRONMENT"],
                },
              ],
            }
          : undefined,
      SHA,
      stopped ?? undefined,
    );
    const job = stopped ? "failure" : "cancelled";
    let results: Results = {};
    const alerts: string[] = [];
    for (const turn of [1, 2, 3]) {
      const before = recordEnvironment(
        results,
        values,
        queue,
        result,
        turn + ":1",
      );
      results = settledResults(
        before,
        values,
        result,
        SHA,
        new Date(NOW).toISOString(),
      );
      assert.equal(results[a]?.environment?.count, turn);
      assert.equal(results[b], undefined);
      alerts.push(
        ...reportable(result, job, results, queue).flatMap((it) => it.lines),
      );
    }
    assert.equal(alerts.filter((line) => line.includes("쉽니다")).length, 1);
    assert.equal(alerts.filter((line) => line.includes("환경 문제")).length, 2);
  });
}

test("첫 환경 실패를 다시 돌리면 이미 알린 건만 빼고 게시 실패와 다른 원인은 다시 알린다", async () => {
  const [a, b] = ALLOWED_SCENARIOS;
  const values = new Map([
    [a, "a".repeat(64)],
    [b, "b".repeat(64)],
  ]);
  const posts: string[] = [];
  let rejectPost = false;
  const api = async (
    method: string,
    route: string,
    data?: { body: string },
  ) => {
    if (route.includes("/labels")) return [{ name: ISSUE.label }];
    if (method === "GET")
      return posts
        .filter((body) => body.includes("(실행)"))
        .map((body, index) => ({
          number: index + 1,
          state: "open",
          body,
          user: { login: "github-actions[bot]" },
        }));
    if (rejectPost && data!.body.includes("스택을 띄우지 못했다"))
      throw Error("게시 실패");
    posts.push(data!.body);
  };
  const run = async (attempt: string, stage = "build-images", runId = "31") => {
    const result = {
      finished: [b],
      passed: [],
      failures: [{ scenario: b, lines: ["기준 미달"] }],
      unjudged: [],
      stopped: `스택을 띄우지 못했다(${stage})`,
    };
    const results = recordEnvironment(
      {},
      values,
      [a, b],
      result,
      runId + ":" + attempt,
    );
    const sent = await openNotices(api, "owner/project");
    for (const { name, lines } of reportable(
      result,
      "failure",
      results,
      [a, b],
      attempt === "1",
      sent,
    ))
      await publishFailure(
        name,
        api,
        {
          repository: "owner/project",
          runId,
          attempt,
          serverUrl: "https://example.org",
        },
        ISSUE,
        lines,
      );
  };
  const count = () =>
    posts.filter((body) => body.includes("스택을 띄우지 못했다")).length;
  await run("1");
  await run("2");
  assert.equal(count(), 1);
  assert.equal(posts.filter((body) => body.includes("기준 미달")).length, 2);
  await run("3", "compose-up");
  assert.equal(count(), 2);
  await run("1", "build-images", "32");
  assert.equal(count(), 3);
  posts.length = 0;
  rejectPost = true;
  await assert.rejects(run("1"), /게시 실패/);
  rejectPost = false;
  await run("2");
  await run("3");
  assert.equal(count(), 1);
});
