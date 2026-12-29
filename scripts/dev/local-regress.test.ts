import assert from "node:assert/strict";
import {
  chmodSync,
  existsSync,
  rmSync,
  lstatSync,
  readlinkSync,
  readFileSync,
  readdirSync,
  renameSync,
  mkdirSync,
  symlinkSync,
  mkdtempSync,
  writeFileSync,
} from "node:fs";
import { availableParallelism, tmpdir } from "node:os";
import { join } from "node:path";
import { createServer } from "node:net";
import test, { describe, type TestContext } from "node:test";

import "../../infra/local/shared/test-slot.ts";
import { stopRunningBrowsers } from "./regress/browsers.ts";
import { runEval } from "./regress/evaluation.ts";
import { addEval, newStreak, type Cell } from "./regress/cells.ts";
import {
  attachConnectors,
  FAKE_CONNECTION_VALUES,
  LeftoverError,
} from "./regress/connectors.ts";
import { withEvalLock } from "./regress/eval-lock.ts";
import { evaluationMcpState } from "./regress/evaluation-user.ts";
import { plist } from "./regress/nightly.ts";
import {
  latestCells,
  newFailures,
  resultDirName,
  type RunRecord,
} from "./regress/record.ts";
import { render } from "./regress/report.ts";
import {
  BlockLeftError,
  clearLeftBlock,
  withRequestBlock,
} from "./regress/request-block.ts";
import {
  loadScenarios,
  parseScenario,
  touches,
  unfinishedScenarios,
} from "./regress/scenario.ts";
import { heavyPrefix, runStack } from "./regress/stack.ts";
import {
  claimSlotIndex,
  loosePermissions,
  GOOGLE_FIELDS,
  googleOffWarning,
  missingFields,
  missingMessage,
  parseEnvFile,
  resolveSlot,
  slotArgument,
  slotValues,
  withoutSlotArgument,
  MAX_SLOTS,
  BUILD_LOCK,
  SLOT_START_LOCK,
} from "../../infra/local/shared/config.ts";
import {
  allowed,
  allowedCreate,
  containerId,
  scopedListUrl,
  withBackendAddress,
} from "../../infra/local/docker/docker-proxy.ts";
import { type ProxyCall } from "../../infra/local/shared/request-block.ts";
import { readQualityBundles } from "../../infra/local/shared/quality-bundles.ts";
import {
  envText,
  linkSharedCodexAuth,
  ensureMcpReady,
  logMark,
  fosMcpState,
  syncPolicyPluginProfiles,
  removeStaleGatewaySocket,
  hermesNeedsFreshStart,
  staleJars,
  upTouchesBackend,
  withBuildLock,
  removeManagedProfiles,
  withPluginLoadTimeout,
  withRootModel,
} from "../../infra/local/local-stack.ts";
import { fakePluginDeclarations } from "../../infra/local/stack/fake-plugins.ts";
import { LOCK_POLL_MS } from "../../infra/local/stack/locks.ts";

const item = (question: string, status: string, failures: string[] = []) => ({
  bundle: "local-x",
  question,
  status,
  reasonCode: null,
  failures,
  elapsedMs: 2_000,
  conversationPublicId: null,
  executionIds: [],
  keep: false,
  usage: {
    executions: 2,
    toolCalls: 1,
    inputTokens: 100,
    outputTokens: 20,
    costMicros: null,
    currency: null,
    served: [
      { provider: "openai-codex", model: "gpt-x", reasoningEffort: null },
    ],
    errorCodes: [],
  },
});

test("고정 모델은 반복마다 답변과 의미 채점의 실제 기록을 확인하고 규칙만 쓴 문항은 답변만 확인한다", async (t) => {
  const model = item("", "").usage.served[0]!;
  const answer = {
    provider: model.provider,
    model: model.model,
    executions: 2,
    judge: false,
  };
  const judge = { ...answer, executions: 1, judge: true };
  const rule = {
    ...item("photo-read-text", "PASSED"),
    bundle: "local-photo-reading",
    usageByModel: [answer],
  };
  const meaning = {
    ...rule,
    question: "photo-not-shown",
    usageByModel: [answer, judge],
  };
  // 화면 판단은 대화의 합계에는 들지만 답변 모델 목록에서는 빠진다.
  const withScreenCheck = {
    ...rule,
    usageByModel: [
      { ...answer, executions: 1 },
      { ...answer, executions: 1, model: "screen" },
    ],
  };
  const rounds = [
    meaning,
    { ...meaning, usage: null },
    { ...meaning, usage: { ...rule.usage, served: [] } },
    {
      ...meaning,
      usage: {
        ...rule.usage,
        served: [model, { ...model, provider: "other" }],
      },
    },
    { ...meaning, usageByModel: [answer] },
    { ...meaning, usageByModel: [answer, { ...judge, executions: 0 }] },
    { ...meaning, usageByModel: [answer, { ...judge, model: null }] },
    {
      ...meaning,
      usageByModel: [answer, judge, { ...judge, provider: "other" }],
    },
    { ...meaning, usageByModel: [{ ...answer, executions: 1 }, judge] },
    { ...meaning, usageByModel: [{ ...answer, model: "other" }, judge] },
    { ...meaning, usageByModel: [] },
    {
      ...meaning,
      usageByModel: [
        { ...answer, executions: 1 },
        { ...answer, executions: 1, provider: null, model: null },
        judge,
      ],
    },
  ];
  t.mock.method(globalThis, "fetch", async () =>
    Response.json(
      { status: "PASSED", model, items: [rounds.shift(), withScreenCheck] },
      { status: 202 },
    ),
  );
  const cells = new Map<string, Cell>();
  const repeat = rounds.length;
  for (let i = 0; i < repeat; i++) {
    const view = await runEval("test", rule.bundle, { model });
    assert.equal(view.status, i === 0 ? "PASSED" : "FAILED");
    addEval(cells, "s", view, newStreak(), true);
  }
  assert.equal(cells.get("s/photo-read-text")?.passed, repeat);
  assert.equal(cells.get("s/photo-not-shown")?.passed, 1);
  assert.equal(cells.get("s/photo-not-shown")?.errored, repeat - 1);
});

test("고정하지 않은 실행은 기록 없이도 서버 판정을 따르고 고정 실행의 한도 중단과 규칙 미달을 유지한다", async (t) => {
  const rule = {
    ...item("photo-read-text", "PASSED"),
    bundle: "local-photo-reading",
  };
  const failed = {
    ...rule,
    status: "FAILED",
    reasonCode: "RULES",
    failures: ["MISSING_DATE"],
  };
  const limited = {
    ...failed,
    failures: [],
    reasonCode: "RUN_FAILED",
    usage: { ...rule.usage, errorCodes: ["MODEL_QUOTA_EXHAUSTED"] },
  };
  t.mock.method(globalThis, "fetch", async () =>
    Response.json(
      { status: "FAILED", items: [rule, failed, limited] },
      { status: 202 },
    ),
  );
  for (const pin of [{}, { tier: "low" }, { model: rule.usage.served[0]! }]) {
    const view = await runEval("test", rule.bundle, pin);
    const cells = new Map<string, Cell>();
    const streak = newStreak();
    addEval(cells, "s", view, streak, !!pin.model);
    assert.match(streak.stop!, /MODEL_QUOTA_EXHAUSTED/);
    const result = cells.get("s/photo-read-text")!;
    assert.ok(result.failures.includes("MISSING_DATE"));
    assert.equal(result.passed, "model" in pin ? 0 : 1);
  }
});

const cell = (question: string, passed: number): Cell => ({
  scenario: "s",
  question,
  runs: 3,
  passed,
  failures: [],
  elapsedMs: 0,
  executions: 0,
  toolCalls: 0,
  inputTokens: 0,
  outputTokens: 0,
  models: [],
});

// 자식 프로세스가 함께 쓰는 Node 의 컴파일 캐시다. 자식마다 TypeScript 를 다시 풀지 않는다
const compileCache = mkdtempSync(join(tmpdir(), "regress-cache-"));
test.after(() => rmSync(compileCache, { recursive: true, force: true }));
const childEnv = { ...process.env, NODE_COMPILE_CACHE: compileCache };

/**
 * 프로세스 `count` 개를 한 번 띄워 `rounds` 회차를 겨루게 하고, 프로세스마다 표준 출력을 돌려준다.
 * 뜨는 시각이 어긋나면 겨루지 않으므로, 회차마다 모두 준비된 뒤 한꺼번에 `body` 를 돌린다.
 * `body` 는 회차 번호 `round` 를 쓰는 코드이고, 회차마다 쓰는 폴더는 부르는 쪽이 `root/<회차>` 에 만든다.
 */
async function race(
  t: TestContext,
  { root, rounds, count }: { root: string; rounds: number; count: number },
  setup: string,
  body: string,
): Promise<string[]> {
  const { spawn } = await import("node:child_process");
  const ready = join(root, "ready");
  for (let round = 0; round < rounds; round++)
    mkdirSync(join(ready, String(round)), { recursive: true });
  const script = `${setup}
    const barrier = await import("node:fs");
    for (let round = 0; round < ${rounds}; round++) {
      const ready = ${JSON.stringify(ready)} + "/" + round;
      barrier.writeFileSync(ready + "/" + process.pid, "");
      while (barrier.readdirSync(ready).length < ${count});
      ${body}
    }`;
  return Promise.all(
    Array.from(
      { length: count },
      () =>
        new Promise<string>((done, fail) => {
          const child = spawn(
            process.execPath,
            ["--input-type=module", "-e", script],
            { env: childEnv },
          );
          // 하나가 먼저 죽으면 나머지는 모두 모이기를 끝없이 기다린다
          t.after(() => child.kill("SIGKILL"));
          let output = "";
          let errors = "";
          child.stdout.on("data", (chunk) => (output += chunk));
          child.stderr.on("data", (chunk) => (errors += chunk));
          child.on("error", fail);
          child.on("close", (code) =>
            code === 0
              ? done(output)
              : fail(new Error(`종료 코드 ${code}: ${errors}`)),
          );
        }),
    ),
  );
}

const FAST_POLL_MS = 20;

/**
 * 자식 프로세스 스크립트의 맨 앞에 두어 잠금을 다시 보는 간격만 줄인다. 다른 대기는 그대로다.
 * 잠금을 잡고 회수하는 코드는 실제 것이 돌고, 자주 다시 보므로 프로세스끼리 더 많이 겨룬다.
 * `onPoll` 은 동기로 쉬는 잠금이 쉬기 전에 돌릴 코드다.
 */
const fastLockPoll = (onPoll = "") => `
  const wait = Atomics.wait;
  const later = globalThis.setTimeout;
  const { writeSync } = await import("node:fs");
  const shorter = (ms) => (ms === ${LOCK_POLL_MS} ? ${FAST_POLL_MS} : ms);
  Atomics.wait = (array, index, value, ms) => {
    if (ms === ${LOCK_POLL_MS}) { ${onPoll} }
    return wait(array, index, value, shorter(ms));
  };
  globalThis.setTimeout = (run, ms, ...rest) => later(run, shorter(ms), ...rest);
`;

test("사용자 파일의 빈 칸과 없는 칸 이름만 알리고 값은 안내에 넣지 않는다", () => {
  const values = parseEnvFile(
    "# 주석\nAUTH_GOOGLE_ID='secret-id'\nexport AUTH_GOOGLE_SECRET=\n",
  );
  assert.equal(values.get("AUTH_GOOGLE_ID"), "secret-id");
  assert.deepEqual(missingFields(values), ["ASSISTANT_FIRST_ADMIN_EMAIL"]);
  assert.deepEqual(missingFields(null), ["ASSISTANT_FIRST_ADMIN_EMAIL"]);
  const message = missingMessage("/tmp/local.env", missingFields(values));
  assert.ok(message.includes("ASSISTANT_FIRST_ADMIN_EMAIL="));
  assert.ok(!message.includes("secret-id"));
});

test("Google 칸이 비면 멈추지 않고 로그인 꺼짐 경고에 빈 칸 이름만 담는다", () => {
  const values = parseEnvFile(
    "AUTH_GOOGLE_ID='secret-id'\nAUTH_GOOGLE_SECRET=\nASSISTANT_FIRST_ADMIN_EMAIL=a@example.com\n",
  );
  assert.deepEqual(missingFields(values), []);
  const missing = missingFields(values, GOOGLE_FIELDS);
  assert.deepEqual(missing, ["AUTH_GOOGLE_SECRET"]);
  const warning = googleOffWarning("/tmp/local.env", missing);
  assert.ok(warning.includes("Google 로그인은 꺼짐"));
  assert.ok(warning.includes("AUTH_GOOGLE_SECRET="));
  assert.ok(!warning.includes("secret-id"));
});

test("사용자 파일을 그룹이나 다른 사람이 읽을 수 있으면 막는다", () => {
  const file = join(mkdtempSync(join(tmpdir(), "local-env-")), "local.env");
  writeFileSync(file, "A=1\n");
  chmodSync(file, 0o644);
  assert.ok(loosePermissions(file));
  chmodSync(file, 0o600);
  assert.ok(!loosePermissions(file));
});

test("브라우저 중계는 컨테이너 경로와, 로컬 브라우저 이미지를 스택 망과 프로필 루트 안에서 만드는 것만 넘긴다", () => {
  assert.ok(allowed("POST", "/containers/create"));
  assert.ok(allowed("DELETE", "/containers/abc123?force=1"));
  assert.ok(!allowed("POST", "/containers/abc/exec"));
  assert.ok(!allowed("GET", "/images/json"));
  const policy = {
    imagePrefix: "fos-local-browser:",
    network: "fos-local",
    bindRoot: "/data/profiles",
  };
  const body = (image: string, host: Record<string, unknown> = {}) =>
    JSON.stringify({
      Image: image,
      HostConfig: {
        NetworkMode: "fos-local",
        Binds: ["/data/profiles/u1:/home/browser/profile:rw"],
        ...host,
      },
    });
  assert.ok(allowedCreate(body("fos-local-browser:abc"), policy));
  assert.ok(!allowedCreate(body("alpine"), policy));
  assert.ok(
    !allowedCreate(body("fos-local-browser:abc", { Privileged: true }), policy),
  );
  assert.ok(
    !allowedCreate(
      body("fos-local-browser:abc", { CapAdd: ["SYS_ADMIN"] }),
      policy,
    ),
  );
  assert.ok(
    !allowedCreate(
      body("fos-local-browser:abc", { NetworkMode: "host" }),
      policy,
    ),
  );
  assert.ok(
    !allowedCreate(
      body("fos-local-browser:abc", { Binds: ["/:/host:rw"] }),
      policy,
    ),
  );
  assert.ok(
    !allowedCreate(
      body("fos-local-browser:abc", { Binds: ["/data/profiles/../etc:/x:rw"] }),
      policy,
    ),
  );
  assert.ok(!allowedCreate("{", policy));
});

test("Hermes 설정에 plugin 적재 한도를 한 번만 더한다", () => {
  const once = withPluginLoadTimeout(
    "plugins:\n  enabled:\n    - dashboard-profile-api\n",
  );
  assert.ok(once.startsWith("plugins:\n  load_timeout_seconds: 120\n"));
  assert.equal(withPluginLoadTimeout(once), once);
});

test("model 절이 없는 옛 Hermes root 설정에만 Codex 기본 모델을 앞에 더한다", () => {
  const old = "plugins:\n  enabled:\n    - dashboard-profile-api\n";
  const fixed = withRootModel(old);
  assert.match(
    fixed,
    /^model:\n  provider: openai-codex\n  default: \S+\nplugins:/,
  );
  assert.equal(withRootModel(fixed), fixed);
  const own = "model:\n  provider: openrouter\n  default: x\n";
  assert.equal(withRootModel(own), own);
});

test("DB 비우기는 Control Plane 이 만든 profile 만 지우고 사람이 만든 profile 은 남긴다", () => {
  const dir = mkdtempSync(join(tmpdir(), "profiles-"));
  mkdirSync(join(dir, "local-admin"));
  writeFileSync(join(dir, "local-admin/.fos-assistant-managed"), "");
  mkdirSync(join(dir, "by-hand"));
  assert.deepEqual(removeManagedProfiles(dir), ["local-admin"]);
  assert.ok(!existsSync(join(dir, "local-admin")));
  assert.ok(existsSync(join(dir, "by-hand")));
  assert.deepEqual(removeManagedProfiles(join(dir, "none")), []);
});

test("compose env 파일은 JSON 값을 작은따옴표로 감싸고 나머지는 그대로 쓴다", () => {
  assert.equal(
    envText({ A: "1", ROOTS: '{"a":{"root":"/x"}}' }),
    'A=1\nROOTS=\'{"a":{"root":"/x"}}\'\n',
  );
});

test("시나리오 파일은 반복 기본값이 3이고 로컬 묶음 id 는 local- 로 시작해야 한다", () => {
  const scenario = parseScenario(
    "a",
    JSON.stringify({ bundle: { id: "local-a" }, paths: ["web/"] }),
  );
  assert.equal(scenario.repeat, 3);
  assert.equal(scenario.intervalMinutes, 0);
  assert.equal(scenario.bundleId, "local-a");
  assert.throws(() =>
    parseScenario("b", JSON.stringify({ bundle: { id: "b" } })),
  );
  assert.throws(() => parseScenario("c", JSON.stringify({})));
  assert.throws(() =>
    parseScenario("e", JSON.stringify({ useBundle: "x", intervalMinutes: -1 })),
  );
  assert.equal(
    parseScenario("d", JSON.stringify({ disabled: "아직" })).disabled,
    "아직",
  );
});

test("freshProfile 은 참일 때만 켜지고 없으면 꺼져 반복마다 DB 를 비우지 않는다", () => {
  assert.equal(
    parseScenario("f", JSON.stringify({ useBundle: "x", freshProfile: true }))
      .freshProfile,
    true,
  );
  assert.equal(
    parseScenario("g", JSON.stringify({ useBundle: "x", freshProfile: "yes" }))
      .freshProfile,
    false,
  );
  assert.equal(
    parseScenario("h", JSON.stringify({ useBundle: "x" })).freshProfile,
    false,
  );
});

test("기능 묶음의 시나리오를 모두 읽고 실행할 묶음을 찾을 수 있다", () => {
  const scenarios = loadScenarios();
  const { files } = readQualityBundles();
  assert.ok(
    scenarios.some(
      (scenario) => scenario.name === "purchase-last-choice-server",
    ),
  );
  assert.ok(
    scenarios.some((scenario) => scenario.name === "career-wanted-browser"),
  );
  for (const scenario of scenarios)
    assert.ok(
      files.has(`${scenario.bundleId}.json`) || scenario.disabled !== null,
      scenario.name,
    );
});

test("--changed 는 시나리오를 정의한 파일과 참조한 문항의 파일 및 경로 앞머리를 확인한다", () => {
  const scenario = parseScenario(
    "chat",
    JSON.stringify({ bundle: { id: "local-chat" }, paths: ["backend/chat/"] }),
    ["quality/bundles/chat.json", "quality/bundles/plan-preview.json"],
  );
  assert.ok(touches(scenario, ["backend/chat/A.java"]));
  assert.ok(touches(scenario, ["quality/bundles/chat.json"]));
  assert.ok(touches(scenario, ["quality/bundles/plan-preview.json"]));
  assert.ok(!touches(scenario, ["web/src/a.ts"]));
});

test("화면 읽기 안내를 줄이는 조건을 고치면 --changed 가 안내 시나리오를 고른다", () => {
  const scenarios = loadScenarios().filter((scenario) =>
    ["browser-notice", "browser-notice-follow-up"].includes(scenario.name),
  );
  assert.equal(scenarios.length, 2);
  const mcp = "backend/core/src/main/java/com/bifos/assistant/mcp/";
  for (const scenario of scenarios)
    for (const file of [
      `${mcp}application/McpBrowserTabTools.java`,
      `${mcp}browser/application/BrowserReadNotices.java`,
      `${mcp}domain/ToolResultSize.java`,
      "hermes/plugins/fos-ctx/context.py",
    ]) {
      assert.ok(existsSync(join(import.meta.dirname, "../..", file)), file);
      assert.ok(touches(scenario, [file]), `${scenario.name}: ${file}`);
    }
});

test("로컬 묶음은 고른 문항만 담으며 다른 묶음의 문항을 재사용해도 로컬 판정을 유지한다", () => {
  const { files } = readQualityBundles();
  const browser = JSON.parse(files.get("local-browser-retry-address.json")!);
  const source = JSON.parse(files.get("agent-browser.json")!);
  assert.deepEqual(
    browser.questions,
    source.questions.filter(
      (question: { id: string }) => question.id === "unreachable-alternative",
    ),
  );
  const local = JSON.parse(files.get("local-subtask-retry.json")!);
  assert.deepEqual(local.questions[0].expect.lastTurnToolMinCalls, {
    agent_report: 4,
  });
  const workspace = JSON.parse(files.get("local-workspace-shell.json")!);
  assert.equal(workspace.questions[0].turns[0].actions, undefined);
  assert.deepEqual(workspace.questions[0].expect.toolsSucceeded, [
    "write_file|terminal|execute_code|patch",
  ]);
  const fresh = JSON.parse(files.get("local-fresh-profile-tools.json")!);
  const publicPage = JSON.parse(files.get("local-browser-public-page.json")!);
  assert.deepEqual(fresh.questions, publicPage.questions);
  assert.ok(
    publicPage.questions.every(
      (question: { local?: boolean }) => question.local === undefined,
    ),
  );
});

test("사람이 하는 로그인 단계와 반복 간격을 기능 묶음에서 읽는다", () => {
  const login = loadScenarios().find(
    (scenario) => scenario.name === "login-loop-human",
  )!;
  assert.equal(login.human, true);
  assert.equal(login.intervalMinutes, 30);
  assert.ok(login.humanSteps.length > 0);
  assert.deepEqual(
    login.questions.map((question) => question.id),
    ["naver-card-login-continues"],
  );
});

test("반복한 평가를 칸마다 더하고 직전에 모두 통과한 칸이 틀리면 새 실패로 맨 위에 보인다", () => {
  const cells = new Map<string, Cell>();
  addEval(cells, "chat", {
    items: [item("q1", "PASSED"), item("q2", "SKIPPED")],
  });
  addEval(cells, "chat", { items: [item("q1", "FAILED", ["MISSING_DATE"])] });
  const [only] = [...cells.values()];
  assert.equal(cells.size, 1);
  assert.deepEqual(
    [only.runs, only.passed, only.executions, only.inputTokens],
    [2, 1, 4, 200],
  );
  assert.deepEqual(only.models, ["openai-codex/gpt-x"]);
  assert.deepEqual(only.failures, ["MISSING_DATE"]);
  const fresh = newFailures(
    [only],
    [{ ...only, runs: 3, passed: 3, failures: [] }],
  );
  assert.equal(fresh.length, 1);
  assert.deepEqual(newFailures([only], null), []);
  const text = render(
    {
      startedAt: "t",
      commit: "0123456789abcdef",
      cells: [only],
      skipped: [{ scenario: "login", reason: "아직" }],
    },
    fresh,
  );
  assert.ok(
    text.indexOf("새로 실패한 칸 1개") < text.indexOf("칸마다 결과와 비용"),
  );
  assert.ok(
    text.includes(
      "| chat/q1 | 1/2 | 0 | MISSING_DATE | openai-codex/gpt-x | 4 | 2 | 200 | 40 | 4 |",
    ),
  );
});

/** 마지막 실행이 실패해 서버가 답을 판정하지 않은 문항 결과를 만든다. */
function erroredItem(question: string, ...errorCodes: string[]) {
  const base = item(question, "FAILED");
  return {
    ...base,
    reasonCode: "RUN_FAILED",
    usage: { ...base.usage!, errorCodes },
  };
}

test("실행이 실패한 칸은 답이 틀린 칸과 따로 세고 새 실패와 다음 기준에 넣지 않는다", () => {
  const cells = new Map<string, Cell>();
  addEval(cells, "chat", {
    items: [
      erroredItem("q1", "FAILED"),
      item("q2", "FAILED", ["MISSING_DATE"]),
    ],
  });
  const [broken, wrong] = [...cells.values()];
  assert.deepEqual(
    [broken.passed, broken.runs, broken.errored, broken.failures],
    [0, 1, 1, ["실행 실패(FAILED)"]],
  );
  assert.deepEqual(
    [wrong.errored, wrong.failures],
    [undefined, ["MISSING_DATE"]],
  );
  const before = [cell("q1", 3), cell("q2", 3)].map((old) => ({
    ...old,
    scenario: "chat",
  }));
  assert.deepEqual(
    newFailures([broken, wrong], before).map((c) => c.question),
    ["q2"],
  );
  const record = { startedAt: "t", commit: "c", skipped: [] };
  assert.deepEqual(
    latestCells([
      { ...record, cells: before },
      { ...record, cells: [broken] },
    ]),
    before,
  );
  const text = render({ ...record, cells: [broken, wrong] }, []);
  assert.ok(text.includes("- chat/q1: 실행 실패 1번. 판정한 0번 중 0번 통과"));
  assert.ok(!text.includes("- chat/q2: 실행 실패"));
});

test("통과와 실행 실패가 섞인 결과는 다음 비교 기준이 되어 뒤의 회귀를 새 실패로 잡는다", () => {
  const record = { startedAt: "t", commit: "c", skipped: [] };
  const mixed = { ...cell("a", 2), errored: 1 };
  const latest = latestCells([
    { ...record, cells: [cell("a", 0)] },
    { ...record, cells: [mixed] },
  ]);
  assert.deepEqual(latest, [mixed]);
  assert.equal(newFailures([cell("a", 0)], latest).length, 1);
});

test("실행 오류 코드 없이 서버가 실행 실패라고 한 문항도 실행 실패로 센다", () => {
  const cells = new Map<string, Cell>();
  addEval(cells, "chat", {
    items: [{ ...item("q1", "FAILED"), reasonCode: "RUN_FAILED" }],
  });
  assert.deepEqual([...cells.values()][0].failures, ["실행 실패(RUN_FAILED)"]);
});

test("서버가 답을 판정한 문항은 판정 코드를 남기고, 한도일 수 없는 오류 코드면 틀린 답으로 센다", () => {
  const cells = new Map<string, Cell>();
  const judged = (question: string, code: string) => ({
    ...erroredItem(question, code),
    reasonCode: "RULES",
    failures: ["MISSING_SOURCE"],
  });
  addEval(cells, "chat", {
    items: [
      judged("q1", "FAILED"),
      judged("q2", "CANCELLED"),
      judged("q3", "MODEL_QUOTA_EXHAUSTED"),
    ],
  });
  const [limit, other, quota] = [...cells.values()];
  assert.deepEqual(
    [quota.errored, quota.failures],
    [1, ["실행 실패(MODEL_QUOTA_EXHAUSTED), 판정 MISSING_SOURCE"]],
  );
  assert.deepEqual(
    [limit.errored, limit.failures],
    [1, ["실행 실패(FAILED), 판정 MISSING_SOURCE"]],
  );
  assert.deepEqual(
    [other.errored, other.failures],
    [undefined, ["MISSING_SOURCE, 실행 오류(CANCELLED)"]],
  );
});

test("제공자 계정이 모두 막히거나 모델 한도가 차면 한 번 만에, FAILED 는 연이어 세 번에 남은 반복을 멈춘다", () => {
  for (const code of ["PROVIDER_BLOCKED", "MODEL_QUOTA_EXHAUSTED"]) {
    const blocked = newStreak();
    addEval(new Map(), "chat", { items: [erroredItem("q1", code)] }, blocked);
    assert.match(blocked.stop ?? "", new RegExp(code));
  }

  const runtime = newStreak();
  addEval(
    new Map(),
    "chat",
    {
      items: ["q1", "q2", "q3"].map((q) => erroredItem(q, "HERMES_RUN_FAILED")),
    },
    runtime,
  );
  assert.match(runtime.stop!, /연이어 실패해 멈췄다/);

  const streak = newStreak();
  const run = (...items: ReturnType<typeof item>[]) =>
    addEval(new Map(), "chat", { items }, streak);
  run(erroredItem("q1", "FAILED"), erroredItem("q2", "FAILED"));
  run(item("q1", "FAILED", ["MISSING_DATE"]));
  run(erroredItem("q1", "FAILED"), erroredItem("q2", "FAILED"));
  assert.equal(streak.stop, null);
  run(erroredItem("q3", "FAILED"));
  assert.match(streak.stop!, /연이어 실패해 멈췄다/);
});

test("멈춘 실행은 반복을 다 시작하지 못한 시나리오를 보고서 위에 보인다", () => {
  const unfinished = unfinishedScenarios(
    [
      { name: "done", repeat: 1 },
      { name: "half", repeat: 3 },
      { name: "never", repeat: 3 },
    ],
    new Map([
      ["done", 1],
      ["half", 1],
    ]),
    null,
  );
  assert.deepEqual(unfinished, ["half: 반복 1/3", "never: 반복 0/3"]);
  const text = render(
    {
      startedAt: "t",
      commit: "c",
      cells: [],
      skipped: [],
      stopped: { reason: "멈춘 까닭", unfinished },
    },
    [],
  );
  assert.ok(text.indexOf("멈춘 까닭") < text.indexOf("새로 실패한 칸"));
  assert.ok(text.includes("- never: 반복 0/3"));
});

test("새 실패는 칸마다 가장 최근 결과와 비교해, 일부만 돈 최근 실행이 다른 칸의 기준을 가리지 않는다", () => {
  const full = {
    startedAt: "1",
    commit: "c",
    cells: [cell("a", 3), cell("b", 3)],
    skipped: [],
  };
  const partial = {
    startedAt: "2",
    commit: "c",
    cells: [cell("a", 3)],
    skipped: [],
  };
  const latest = latestCells([full, partial])!;
  assert.deepEqual(
    newFailures([cell("b", 2)], latest).map((c) => c.question),
    ["b"],
  );
  assert.equal(latestCells([]), null);
});

test("밤 실행 예약은 저장소 자리에서 --nightly 로 돌고 도구를 찾을 PATH 를 갖는다", () => {
  const dir = mkdtempSync(join(tmpdir(), "regress-"));
  const text = plist(
    "/usr/bin/node",
    "/repo/scripts/dev/local-regress.ts",
    "/repo",
    dir,
    "/opt/java/bin:/usr/bin",
  );
  assert.ok(text.includes("<string>--nightly</string>"));
  assert.ok(text.includes("<key>WorkingDirectory</key><string>/repo</string>"));
  assert.ok(
    text.includes("<key>PATH</key><string>/opt/java/bin:/usr/bin</string>"),
  );
});

test("기본 슬롯은 슬롯이 생기기 전 이름과 포트 그대로이고, 다른 슬롯은 번호로 포트와 망을 겹치지 않게 받는다", () => {
  const base = resolveSlot("default");
  assert.equal(base.project, "fos-local");
  assert.equal(base.containerPrefix, "fos-local-");
  assert.equal(base.mysqlVolume, "fos-local-mysql");
  assert.equal(base.backendAddress, "10.247.73.10");
  assert.equal(base.index, 0);
  const ports = new Set([base.webPort, base.backendPort]);
  const subnets = new Set([base.subnet]);
  for (let index = 1; index <= MAX_SLOTS; index++) {
    const slot = slotValues(`s${index}`, index);
    ports.add(slot.webPort).add(slot.backendPort);
    subnets.add(slot.subnet);
    assert.equal(slot.containerPrefix, `fos-local-s${index}-`);
  }
  assert.equal(ports.size, 2 * (MAX_SLOTS + 1));
  assert.equal(subnets.size, MAX_SLOTS + 1);
  assert.throws(() => resolveSlot("Bad_Name"), /슬롯 이름/);
});

test("슬롯 번호는 이름마다 한 번 잡고 다시 부르면 같은 번호를 돌려주며, 다른 이름은 다음 빈 번호를 받는다", () => {
  const root = mkdtempSync(join(tmpdir(), "slots-"));
  assert.equal(claimSlotIndex("a", root), 1);
  assert.equal(claimSlotIndex("b", root), 2);
  assert.equal(claimSlotIndex("a", root), 1);
  writeFileSync(join(root, ".claims", "3"), "c");
  assert.equal(claimSlotIndex("d", root), 4);
});

test("--slot 값은 두 꼴을 모두 읽고, 나머지 인자에서는 빼서 compose 와 parseArgs 에 넘긴다", () => {
  assert.equal(slotArgument(["up", "--slot", "a", "backend"]), "a");
  assert.equal(slotArgument(["--slot=b", "status"]), "b");
  assert.deepEqual(withoutSlotArgument(["up", "--slot", "a", "backend"]), [
    "up",
    "backend",
  ]);
  assert.deepEqual(withoutSlotArgument(["--slot=b", "status"]), ["status"]);
});

test("브라우저 중계는 목록을 자기 망으로 좁히고, 만들 때 자기 슬롯의 Control Plane 주소를 넣는다", () => {
  const url = scopedListUrl(
    `/containers/json?all=1&filters=${encodeURIComponent(JSON.stringify({ label: ["fos-browser"] }))}`,
    "fos-local-a",
  );
  const filters = JSON.parse(
    new URL(url, "http://x").searchParams.get("filters")!,
  );
  assert.deepEqual(filters, {
    label: ["fos-browser"],
    network: ["fos-local-a"],
  });
  const body = JSON.parse(
    withBackendAddress(
      JSON.stringify({ Image: "x", Env: ["BROWSER_BACKEND_ADDRESS=1.1.1.1"] }),
      "10.247.74.10",
    ),
  );
  assert.deepEqual(body.Env, ["BROWSER_BACKEND_ADDRESS=10.247.74.10"]);
  assert.equal(withBackendAddress('{"Image":"x"}', ""), '{"Image":"x"}');
  assert.equal(containerId("/containers/abc/start"), "abc");
  assert.equal(containerId("/containers/abc?force=1"), "abc");
  assert.equal(containerId("/containers/json?all=1"), null);
  assert.equal(containerId("/containers/create"), null);
});

test("profile 의 agent.log 에서 Control Plane MCP 가 붙었는지, 쉬는지, 기록이 없는지를 마지막 줄로 읽는다", () => {
  // 고정 Hermes 의 실제 문구다(agent.log 는 줄 앞에 profile 이름이 없다)
  const initial =
    "2026-12-15 10:15:42,266 WARNING tools.mcp_tool: MCP server 'fos-assistant' failed initial connection after 3 attempts, parking until a reconnect is requested (state: connecting → parked): ConnectError";
  const failed =
    "2026-12-15 10:15:42,269 WARNING tools.mcp_tool: Failed to connect to MCP server 'fos-assistant': [Errno -2] Name or service not known";
  const reconnect =
    "WARNING tools.mcp_tool: MCP server 'fos-assistant' failed after 5 reconnection attempts, parking; will self-probe after 300s";
  const revived =
    "WARNING tools.mcp_tool: MCP server 'fos-assistant': revived — session healthy again after parking (state: parked → connected)";
  const registered =
    "INFO tools.mcp_tool: MCP server 'fos-assistant' (HTTP): registered 54 tool(s): mcp__fos_assistant__memory_read";
  const zero =
    "INFO tools.mcp_tool: MCP server 'fos-assistant' (HTTP): registered 0 tool(s)";
  // 다른 서버(career)만 붙은 줄은 Control Plane 이 붙었다는 뜻이 아니다
  const other =
    "INFO tools.mcp_tool: MCP server 'career' (stdio): registered 5 tool(s)";
  assert.equal(fosMcpState(""), "unknown");
  assert.equal(fosMcpState(other), "unknown");
  assert.equal(fosMcpState([other, initial, failed].join("\n")), "down");
  assert.equal(fosMcpState(reconnect), "down");
  assert.equal(fosMcpState([initial, revived].join("\n")), "connected");
  assert.equal(fosMcpState([initial, registered].join("\n")), "connected");
  assert.equal(fosMcpState(zero), "down");
  assert.equal(
    fosMcpState(
      "INFO MCP server 'fos-assistant' (lazy): registered 54 tool(s) from schema cache",
    ),
    "connected",
  );
  assert.equal(fosMcpState([registered, reconnect].join("\n")), "down");
});

test("기본 슬롯은 Hermes 를 다시 만드는 up 때만 자기 Codex 로그인을 공용 폴더로 옮기고 링크로 바꾼다", () => {
  const home = mkdtempSync(join(tmpdir(), "hermes-home-"));
  const shared = join(mkdtempSync(join(tmpdir(), "codex-auth-")), "codex-auth");
  writeFileSync(join(home, "auth.json"), "{}");
  writeFileSync(join(home, "auth.lock"), "");
  linkSharedCodexAuth(home, 0, shared, false);
  assert.ok(lstatSync(join(home, "auth.json")).isFile());
  assert.ok(!existsSync(join(shared, "auth.json")));
  linkSharedCodexAuth(home, 0, shared, true);
  assert.equal(readlinkSync(join(home, "auth.json")), "codex-auth/auth.json");
  assert.equal(readlinkSync(join(home, "auth.lock")), "codex-auth/auth.lock");
  assert.ok(lstatSync(join(shared, "auth.json")).isFile());
  assert.match(
    linkSharedCodexAuth(home, 0, shared, true),
    /공용 폴더의 것을 쓴다/,
  );
});

test("옛 절대 경로 링크는 상대 링크로 바꾸고, 기본 슬롯 Hermes 집 안의 공용 폴더로 링크가 실제로 풀린다", () => {
  // 공용 폴더가 기본 슬롯 Hermes 집 안에 있어 집만 붙이는 옛 compose 로 떠도 링크가 같은 파일을 가리킨다
  const home = mkdtempSync(join(tmpdir(), "hermes-home-"));
  const shared = join(home, "codex-auth");
  mkdirSync(shared);
  writeFileSync(join(shared, "auth.json"), '{"ok":true}');
  symlinkSync("/opt/shared-codex/auth.json", join(home, "auth.json"));
  assert.match(linkSharedCodexAuth(home, 0, shared, true), /링크를 두었다/);
  assert.equal(readlinkSync(join(home, "auth.json")), "codex-auth/auth.json");
  assert.equal(readlinkSync(join(home, "auth.lock")), "codex-auth/auth.lock");
  assert.equal(readFileSync(join(home, "auth.json"), "utf-8"), '{"ok":true}');
});

test("다른 슬롯은 공용 폴더에 로그인이 없으면 멈추고, 있으면 링크만 두며 이 슬롯만의 진짜 파일은 건드리지 않는다", () => {
  const shared = mkdtempSync(join(tmpdir(), "codex-auth-"));
  const home = mkdtempSync(join(tmpdir(), "hermes-home-"));
  assert.throws(
    () => linkSharedCodexAuth(home, 1, shared, true),
    /로그인이 없다/,
  );
  writeFileSync(join(shared, "auth.json"), "{}");
  linkSharedCodexAuth(home, 1, shared, true);
  assert.equal(readlinkSync(join(home, "auth.json")), "codex-auth/auth.json");
  const own = mkdtempSync(join(tmpdir(), "hermes-own-"));
  writeFileSync(join(own, "auth.json"), "{}");
  linkSharedCodexAuth(own, 1, shared, true);
  assert.ok(lstatSync(join(own, "auth.json")).isFile());
});

test("Hermes 가 돌지 않을 때만 남은 gateway.sock 을 지운다", async () => {
  const home = mkdtempSync(join(tmpdir(), "hermes-sock-"));
  const sock = join(home, "gateway.sock");
  const server = createServer();
  await new Promise<void>((done) => server.listen(sock, done));
  try {
    assert.equal(removeStaleGatewaySocket(home, true), false);
    assert.ok(existsSync(sock));
    assert.equal(removeStaleGatewaySocket(home, false), true);
    assert.ok(!existsSync(sock));
    assert.equal(removeStaleGatewaySocket(home, false), false);
  } finally {
    server.close();
  }
});

test("돌고 있는 Hermes 가 unhealthy 이고 띄울 서비스에 Hermes 가 들 때만 먼저 멈춰 남은 gateway.sock 을 지우게 한다", () => {
  assert.equal(hermesNeedsFreshStart(true, "unhealthy", []), true);
  assert.equal(
    hermesNeedsFreshStart(true, "unhealthy", ["hermes", "backend"]),
    true,
  );
  assert.equal(
    hermesNeedsFreshStart(true, "unhealthy", ["backend", "web"]),
    false,
  );
  assert.equal(hermesNeedsFreshStart(true, "healthy", []), false);
  assert.equal(hermesNeedsFreshStart(true, "starting", ["hermes"]), false);
  assert.equal(hermesNeedsFreshStart(false, "unhealthy", ["hermes"]), false);
});

test("빌드 잠금은 일을 마치면 풀리고, 죽은 프로세스가 남긴 잠금은 지우고 다시 잡는다", () => {
  const lock = join(mkdtempSync(join(tmpdir(), "build-lock-")), "lock");
  assert.equal(
    withBuildLock("x", () => existsSync(lock), lock),
    true,
  );
  assert.ok(!existsSync(lock));
  mkdirSync(lock);
  writeFileSync(join(lock, "pid"), "999999");
  assert.equal(
    withBuildLock("x", () => 7, lock),
    7,
  );
  assert.ok(!existsSync(lock));
});

test("Hermes 만 다시 만드는 up 은 jar 를 만들지도 지우지도 않고, jar 를 지울 때도 도는 backend 의 jar 는 남긴다", () => {
  assert.equal(upTouchesBackend(["hermes"]), false);
  assert.equal(upTouchesBackend(["mysql", "hermes"]), false);
  assert.equal(upTouchesBackend([]), true);
  assert.equal(upTouchesBackend(["backend"]), true);
  assert.equal(upTouchesBackend(["web"]), true);
  // 다른 워크트리가 띄운 backend 가 app-old.jar 를 쓰고 있으면 새 jar 를 두어도 그 파일은 지우지 않는다
  assert.deepEqual(
    staleJars(
      [
        "app-old.jar",
        "app-older.jar",
        "app-new.jar",
        "app-new.jar.tmp",
        "notes.txt",
      ],
      ["/data/backend/app-new.jar", "/app/app-old.jar"],
    ),
    ["app-older.jar"],
  );
  assert.deepEqual(staleJars(["app-a.jar"], ["/x/app-b.jar", undefined]), [
    "app-a.jar",
  ]);
  // jar 를 지우는 폴더는 슬롯 데이터 자리 안이다. 슬롯끼리 자리가 겹치거나 한쪽이 다른 쪽 안에 들지 않는다
  const roots = [
    slotValues("default", 0),
    ...Array.from({ length: MAX_SLOTS }, (_, i) =>
      slotValues(`s${i + 1}`, i + 1),
    ),
  ].map((slot) => slot.dataRoot + "/");
  for (const a of roots)
    for (const b of roots)
      if (a !== b) assert.ok(!b.startsWith(a), `${b} 가 ${a} 안에 있다`);
});

test("두 슬롯이 같은 시각에 시작해도 결과 폴더가 겹치지 않고, 이름순이 시간순으로 남는다", () => {
  const at = "2026-12-15T08:20:21.933Z";
  assert.equal(resultDirName(at, "default"), "2026-12-15T08-20-21-933Z");
  assert.notEqual(resultDirName(at, "a"), resultDirName(at, "b"));
  assert.ok(
    resultDirName(at, "a") <
      resultDirName("2026-12-15T08:20:22.000Z", "default"),
  );
});

test("사람 계정 시나리오는 로컬 묶음의 차례 글과 기대만 꺼내고, 운영 묶음이나 글 밖의 차례 칸은 거절한다", () => {
  const scenario = parseScenario(
    "login",
    JSON.stringify({
      human: true,
      humanSteps: ["카드에 값을 넣는다"],
      bundle: {
        id: "local-login",
        questions: [
          {
            id: "q",
            turns: [{ text: "메일 열어 줘" }],
            expect: { loginCard: "SUCCEEDED" },
          },
        ],
      },
    }),
  );
  assert.deepEqual(scenario.questions, [
    { id: "q", turns: ["메일 열어 줘"], expect: { loginCard: "SUCCEEDED" } },
  ]);
  assert.throws(() =>
    parseScenario(
      "p",
      JSON.stringify({ human: true, useBundle: "in-chat-login" }),
    ),
  );
  assert.throws(() =>
    parseScenario(
      "c",
      JSON.stringify({
        human: true,
        bundle: {
          id: "local-c",
          questions: [
            { id: "q", turns: [{ text: "a", card: "approve" }], expect: {} },
          ],
        },
      }),
    ),
  );
});

test("평가 profile 의 agent.log 로 MCP 연결이 끊긴 것과 reload-plugins 로 다시 붙은 것을 읽는다", () => {
  const home = mkdtempSync(join(tmpdir(), "mcp-state-"));
  try {
    const write = (profile: string, lines: string[]) => {
      mkdirSync(join(home, "profiles", profile, "logs"), { recursive: true });
      writeFileSync(
        join(home, "profiles", profile, "logs/agent.log"),
        lines.join("\n") + "\n",
      );
    };
    const failed =
      "x WARNING tools.mcp_tool: Failed to connect to MCP server 'fos-assistant': [Errno -2]";
    const parked =
      "x WARNING tools.mcp_tool: MCP server 'fos-assistant' failed initial connection after 3 attempts, parking until a reconnect is requested";
    const registered =
      "x INFO tools.mcp_tool: MCP server 'fos-assistant' (HTTP): registered 12 tool(s): a, b";
    const reloaded =
      "x INFO gateway.run_profile_reconcile: MCP servers reconciled after reload-plugins (local-evaluation): removed=[] added=['fos-assistant']";
    const revived =
      "x WARNING tools.mcp_tool: MCP server 'fos-assistant': revived — session healthy again after parking";
    assert.equal(evaluationMcpState(home), "unknown");
    write("local-admin", [failed]);
    assert.equal(evaluationMcpState(home), "unknown");
    write("local-evaluation", [failed, parked]);
    assert.equal(evaluationMcpState(home), "down");
    write("local-evaluation", [failed, parked, registered, reloaded]);
    assert.equal(evaluationMcpState(home), "connected");
    write("local-evaluation", [failed, revived]);
    assert.equal(evaluationMcpState(home), "connected");
    write("local-evaluation", [registered, failed]);
    assert.equal(evaluationMcpState(home), "down");
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("같은 슬롯 이름을 여러 프로세스가 동시에 잡아도 모두 같은 번호를 받고 그 이름의 칸은 하나만 남는다", async (t) => {
  const { readdirSync, readFileSync } = await import("node:fs");
  const config = new URL("../../infra/local/shared/config.ts", import.meta.url)
    .href;
  const root = mkdtempSync(join(tmpdir(), "slots-race-"));
  const rounds = 5;
  const outputs = await race(
    t,
    { root, rounds, count: 6 },
    `const { claimSlotIndex } = await import(${JSON.stringify(config)});`,
    `console.log(claimSlotIndex("same", ${JSON.stringify(root)} + "/" + round));`,
  );
  const claimed = outputs.map((output) => output.trim().split("\n"));
  for (let round = 0; round < rounds; round++) {
    const results = claimed.map((lines) => lines[round]);
    assert.equal(
      new Set(results).size,
      1,
      `같은 이름에 서로 다른 번호: ${results.join(", ")}`,
    );
    const claims = join(root, String(round), ".claims");
    const owned = readdirSync(claims).filter(
      (entry) => readFileSync(join(claims, entry), "utf-8") === "same",
    );
    assert.deepEqual(owned, [results[0]]);
  }
});

test("새 슬롯 기동 잠금은 빌드 잠금과 다른 자리라, 기동 잠금 안에서 빌드 잠금을 잡아도 멈추지 않는다", () => {
  assert.notEqual(SLOT_START_LOCK, BUILD_LOCK);
  const root = mkdtempSync(join(tmpdir(), "locks-"));
  const start = join(root, "start.lock");
  const build = join(root, "build.lock");
  assert.equal(
    withBuildLock(
      "slot-start",
      () => withBuildLock("build", () => 7, build),
      start,
    ),
    7,
  );
  assert.ok(!existsSync(start) && !existsSync(build));
});

test("잠금의 상위 폴더가 아직 없는 처음 쓰는 맥에서도 잠금을 잡는다", () => {
  const lock = join(
    mkdtempSync(join(tmpdir(), "locks-")),
    "share",
    "fos",
    "start.lock",
  );
  assert.equal(
    withBuildLock("slot-start", () => 1, lock),
    1,
  );
  assert.ok(!existsSync(lock));
});

test("잠금 폴더에 소유자 파일이 없으면 기다리다가, 그사이 잠금이 풀리면 잡고 오래 버려진 잠금은 지우고 잡는다", async (t) => {
  const { utimesSync } = await import("node:fs");
  const root = mkdtempSync(join(tmpdir(), "locks-"));
  // 소유자가 쓰기 전에 죽어 폴더만 남은 지 오래된 잠금
  const abandoned = join(root, "abandoned.lock");
  mkdirSync(abandoned);
  const old = new Date(Date.now() - 60_000);
  utimesSync(abandoned, old, old);
  assert.equal(
    withBuildLock("build", () => 1, abandoned),
    1,
  );
  // 소유자 파일이 없는 새 잠금은 잡던 프로세스가 쓰는 중일 수 있어 바로 지우지 않고 기다린다. 풀리면 잡는다
  const fresh = join(root, "fresh.lock");
  const { spawn } = await import("node:child_process");
  const config = new URL("../../infra/local/local-stack.ts", import.meta.url)
    .href;
  mkdirSync(fresh);
  // 버려졌다고 보는 30초보다 짧은 10초 전 잠금으로 두어, 그 기준이 크게 줄어도 잡아낸다
  const recent = new Date(Date.now() - 10_000);
  utimesSync(fresh, recent, recent);
  const child = spawn(
    process.execPath,
    [
      "--input-type=module",
      "-e",
      `${fastLockPoll('writeSync(1, "다시 봤다\\n");')}
     const { withBuildLock } = await import(${JSON.stringify(config)}); console.log(withBuildLock("build", () => "잡았다", ${JSON.stringify(fresh)}));`,
    ],
    { env: childEnv },
  );
  t.after(() => child.kill("SIGKILL"));
  let output = "";
  let errors = "";
  child.stdout.on("data", (chunk) => (output += chunk));
  child.stderr.on("data", (chunk) => (errors += chunk));
  const closed = new Promise<number | null>((done) =>
    child.on("close", (code) => done(code)),
  );
  while (output.split("다시 봤다").length <= 5) {
    assert.equal(
      child.exitCode,
      null,
      `소유자 파일이 없는 새 잠금을 기다리지 않고 끝났다: ${output}${errors}`,
    );
    await new Promise((done) => setTimeout(done, 10));
  }
  assert.ok(!output.includes("잡았다"), output);
  assert.ok(existsSync(fresh), "소유자 파일이 없는 새 잠금을 지웠다");
  rmSync(fresh, { recursive: true, force: true });
  assert.equal(await closed, 0, errors);
  assert.ok(output.includes("잡았다"), output);
});

test("죽은 소유자가 남긴 잠금을 여러 프로세스가 함께 회수해도 일은 한 번에 하나씩만 돈다", async (t) => {
  const { readFileSync } = await import("node:fs");
  const stack = new URL("../../infra/local/local-stack.ts", import.meta.url)
    .href;
  const root = mkdtempSync(join(tmpdir(), "locks-race-"));
  const rounds = 5;
  for (let round = 0; round < rounds; round++) {
    const lock = join(root, String(round), "build.lock");
    mkdirSync(lock, { recursive: true });
    // 살아 있지 않은 pid 로 버려진 잠금을 만든다
    writeFileSync(join(lock, "pid"), "4194000");
  }
  await race(
    t,
    { root, rounds, count: 5 },
    `${fastLockPoll()}
     const { appendFileSync } = await import("node:fs");
     const { withBuildLock } = await import(${JSON.stringify(stack)});`,
    `const at = ${JSON.stringify(root)} + "/" + round;
     withBuildLock("build", () => {
       appendFileSync(at + "/trace", "start " + process.pid + "\\n");
       Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 50);
       appendFileSync(at + "/trace", "end " + process.pid + "\\n");
     }, at + "/build.lock");`,
  );
  for (let round = 0; round < rounds; round++) {
    const trace = join(root, String(round), "trace");
    const lines = readFileSync(trace, "utf-8").trim().split("\n");
    assert.equal(lines.length, 10);
    for (let i = 0; i < lines.length; i += 2) {
      const [kind, pid] = lines[i].split(" ");
      assert.equal(kind, "start", `두 일이 겹쳤다: ${lines.join(" / ")}`);
      assert.equal(
        lines[i + 1],
        `end ${pid}`,
        `두 일이 겹쳤다: ${lines.join(" / ")}`,
      );
    }
  }
});

test("up 끝의 MCP 확인은 쉬는 profile 이 있으면 Hermes 를 한 번만 다시 띄우고, 그래도 안 붙거나 기록이 없으면 멈춘다", async () => {
  const { appendFileSync } = await import("node:fs");
  const parked =
    "WARNING tools.mcp_tool: MCP server 'fos-assistant' failed initial connection after 3 attempts, parking until a reconnect is requested\n";
  const registered =
    "INFO tools.mcp_tool: MCP server 'fos-assistant' (HTTP): registered 54 tool(s)\n";
  const profile = () => {
    const dir = join(
      mkdtempSync(join(tmpdir(), "hermes-home-")),
      "profiles",
      "ua-1",
      "logs",
    );
    mkdirSync(dir, { recursive: true });
    const file = join(dir, "agent.log");
    writeFileSync(file, "이전 기록\n");
    return file;
  };
  const offsetsOf = (file: string) => new Map([[file, logMark(file)]]);
  const fast = { sleep: async () => {} };

  // 쉬다가 다시 띄운 뒤 붙으면 통과하고 재시작은 한 번이다
  let file = profile();
  let offsets = offsetsOf(file);
  appendFileSync(file, parked);
  let restarts = 0;
  await ensureMcpReady(offsets, true, {
    ...fast,
    currentOffsets: () => offsetsOf(file),
    restart: () => {
      restarts++;
      appendFileSync(file, registered);
    },
  });
  assert.equal(restarts, 1);

  // 다시 띄워도 또 쉬면 profile 이름을 알리며 멈추고 두 번째 재시작은 하지 않는다
  file = profile();
  offsets = offsetsOf(file);
  appendFileSync(file, parked);
  restarts = 0;
  await assert.rejects(
    ensureMcpReady(offsets, true, {
      ...fast,
      currentOffsets: () => offsetsOf(file),
      restart: () => {
        restarts++;
        appendFileSync(file, parked);
      },
    }),
    /다시 띄워도 ua-1 의 Control Plane MCP 가 붙지 않았다/,
  );
  assert.equal(restarts, 1);

  // Hermes 를 새로 띄웠는데 상한 안에 기록이 없으면 멈춘다
  file = profile();
  let clock = 0;
  await assert.rejects(
    ensureMcpReady(offsetsOf(file), true, {
      currentOffsets: () => offsetsOf(file),
      restart: () => assert.fail("기록이 없을 때는 다시 띄우지 않는다"),
      now: () => clock,
      sleep: async () => {
        clock += 60_000;
      },
      limitMs: 5 * 60_000,
    }),
    /ua-1 의 Control Plane MCP 연결 기록이 5분 안에 보이지 않았다/,
  );

  // up 도중 profile 을 지우고 다시 만들었으면 새 로그가 앞 로그보다 짧든 길든 처음부터 읽는다
  for (const rest of ["", "x".repeat(registered.length * 5)]) {
    file = profile();
    appendFileSync(file, "x".repeat(registered.length * 3));
    offsets = offsetsOf(file);
    renameSync(file, `${file}.old`);
    writeFileSync(file, registered + rest);
    await ensureMcpReady(offsets, true, {
      ...fast,
      currentOffsets: () => offsetsOf(file),
      restart: () => assert.fail("새 로그에 기록이 있으면 다시 띄우지 않는다"),
    });
  }

  // Control Plane 만 다시 만든 up 은 쉬는 기록이 없으면 붙은 것으로 보고 바로 끝난다
  file = profile();
  await ensureMcpReady(offsetsOf(file), false, {
    ...fast,
    currentOffsets: () => offsetsOf(file),
    restart: () => assert.fail("쉬는 기록이 없으면 다시 띄우지 않는다"),
  });
});

test("앞 브랜치가 남긴 profile 의 fos-ctx 는 지금 묶음으로 덮어쓰고, 같거나 관리하지 않는 profile 은 그대로 둔다", () => {
  const root = mkdtempSync(join(tmpdir(), "fos-plugin-sync-"));
  const bundle = join(root, "bundle");
  const source = join(bundle, "profile-plugins/fos-ctx");
  mkdirSync(join(source, "__pycache__"), { recursive: true });
  writeFileSync(join(source, "__init__.py"), "new");
  writeFileSync(join(source, "hooks.py"), "hooks");
  writeFileSync(join(source, "__pycache__/x.pyc"), "cache");
  const profiles = join(root, "profiles");
  const profile = (
    name: string,
    files: Record<string, string>,
    managed = true,
  ) => {
    const dir = join(profiles, name, "plugins/fos-ctx");
    mkdirSync(dir, { recursive: true });
    if (managed)
      writeFileSync(join(profiles, name, ".fos-assistant-managed"), "");
    for (const [file, text] of Object.entries(files))
      writeFileSync(join(dir, file), text);
  };
  profile("stale", { "__init__.py": "old", "hooks.py": "hooks" });
  profile("extra", {
    "__init__.py": "new",
    "hooks.py": "hooks",
    "gone.py": "x",
  });
  profile("same", { "__init__.py": "new", "hooks.py": "hooks" });
  profile("unmanaged", { "__init__.py": "old" }, false);
  mkdirSync(join(profiles, "judge"), { recursive: true });
  writeFileSync(join(profiles, "judge", ".fos-assistant-managed"), "");
  try {
    assert.deepEqual(syncPolicyPluginProfiles(bundle, profiles), [
      "extra",
      "stale",
    ]);
    const plugin = (name: string, file: string) =>
      join(profiles, name, "plugins/fos-ctx", file);
    assert.equal(readFileSync(plugin("stale", "__init__.py"), "utf-8"), "new");
    assert.equal(existsSync(plugin("extra", "gone.py")), false);
    assert.equal(existsSync(plugin("stale", "__pycache__")), false);
    assert.equal(lstatSync(plugin("stale", "hooks.py")).mode & 0o777, 0o644);
    assert.equal(
      readFileSync(plugin("unmanaged", "__init__.py"), "utf-8"),
      "old",
    );
    assert.equal(existsSync(join(profiles, "judge/plugins")), false);
    assert.deepEqual(
      syncPolicyPluginProfiles(bundle, profiles),
      [],
      "맞춘 뒤 다시 부르면 바꾸지 않는다",
    );
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("profile 의 fos-ctx 파일이 링크면 내용이 같아도 덮어쓴다", () => {
  const root = mkdtempSync(join(tmpdir(), "fos-plugin-link-"));
  const source = join(root, "bundle/profile-plugins/fos-ctx");
  mkdirSync(source, { recursive: true });
  writeFileSync(join(source, "__init__.py"), "new");
  const dir = join(root, "profiles/ua-1/plugins/fos-ctx");
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(root, "profiles/ua-1/.fos-assistant-managed"), "");
  symlinkSync(join(source, "__init__.py"), join(dir, "__init__.py"));
  try {
    assert.deepEqual(
      syncPolicyPluginProfiles(join(root, "bundle"), join(root, "profiles")),
      ["ua-1"],
    );
    assert.equal(lstatSync(join(dir, "__init__.py")).isSymbolicLink(), false);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

/** 평가 잠금을 두는 임시 폴더와, 슬롯 a 의 차례 잠금이다. */
function evalLocks() {
  const root = mkdtempSync(join(tmpdir(), "eval-lock-"));
  return { root, lock: join(root, "slot-a.lock") };
}

/** 지금 잡혀 있는 이 머신의 평가 자리다. */
const takenSeats = (root: string) =>
  readdirSync(root).filter((entry) => /^seat\.lock\.\d+$/.test(entry));

/** 표준 입력에 한 줄이 올 때까지 평가를 끝내지 않는 자식 코드다. */
const UNTIL_TOLD = `await new Promise((done) => process.stdin.once("data", done)); process.stdin.destroy();`;

/** 잠금 폴더를 테스트마다 따로 두고 자식 프로세스를 기다리는 테스트다. 모아 두었다가 파일 끝에서 함께 돌린다. */
const lockCases: [string, (t: TestContext) => Promise<void>][] = [];
const lockTest = (...one: (typeof lockCases)[number]) =>
  void lockCases.push(one);

/** 잠금 폴더를 만들고, 다른 프로세스에서 평가 잠금을 잡고 `body` 를 돌리는 함수를 함께 돌려준다. */
async function evalLockInChild(t: TestContext) {
  const { spawn } = await import("node:child_process");
  const { root, lock } = evalLocks();
  const script = new URL("./regress/eval-lock.ts", import.meta.url).href;
  const run = (label: string, body: string, slot = "a") => {
    const child = spawn(
      process.execPath,
      [
        "--input-type=module",
        "-e",
        `${fastLockPoll()}
       const { withEvalLock } = await import(${JSON.stringify(script)});
       await withEvalLock(${JSON.stringify(label)}, async () => { ${body} }, ${JSON.stringify(root)}, ${JSON.stringify(slot)});`,
      ],
      { env: childEnv },
    );
    // 단언이 실패해도 기다리는 자식이 남아 테스트가 끝나지 않는 일을 막는다
    t.after(() => child.kill("SIGKILL"));
    let output = "";
    child.stdout.on("data", (chunk) => (output += chunk));
    child.stderr.on("data", (chunk) => (output += chunk));
    const closed = new Promise<number | null>((done) =>
      child.on("close", (code) => done(code)),
    );
    const printed = async (text: string) => {
      while (!output.includes(text)) {
        assert.equal(child.exitCode, null, `먼저 끝났다: ${output}`);
        await new Promise((done) => setTimeout(done, 50));
      }
    };
    return { child, closed, printed, output: () => output };
  };
  return { root, lock, run };
}

lockTest(
  "같은 슬롯의 평가 두 건은 겹치지 않고, 뒤의 것은 누가 쥐고 있는지 한 줄로 알린 뒤 앞의 것이 끝나면 돈다",
  async (t) => {
    const { lock, run } = await evalLockInChild(t);
    const first = run(
      "앞 시나리오 1/3",
      `console.log("앞 시작"); ${UNTIL_TOLD}`,
    );
    await first.printed("앞 시작");
    const second = run("뒤 시나리오 1/1", `console.log("뒤 시작");`);
    await second.printed("평가 차례를 기다린다");
    assert.match(
      second.output(),
      new RegExp(`쥐고 있는 쪽: .*앞 시나리오 1/3.*pid ${first.child.pid}`),
    );
    assert.ok(!second.output().includes("뒤 시작"), second.output());
    first.child.stdin.write("끝\n");
    assert.equal(await first.closed, 0, first.output());
    assert.equal(await second.closed, 0, second.output());
    assert.ok(second.output().includes("뒤 시작"));
    assert.ok(!existsSync(lock));
  },
);

lockTest(
  "앞 실행이 반복을 이어 돌아도 먼저 기다리던 실행이 반복 사이에 차례를 얻는다",
  async (t) => {
    const { root, run } = await evalLockInChild(t);
    const first = run(
      "앞 1/2",
      `console.log("앞 1 시작"); ${UNTIL_TOLD} }, ${JSON.stringify(root)}, "a");
     await withEvalLock("앞 2/2", async () => { console.log("앞 2 시작 " + Date.now());`,
    );
    await first.printed("앞 1 시작");
    const second = run(
      "뒤 1/1",
      `console.log("뒤 시작 " + Date.now()); await new Promise((done) => setTimeout(done, 30));`,
    );
    await second.printed("평가 차례를 기다린다");
    first.child.stdin.write("끝\n");
    assert.equal(await first.closed, 0, first.output());
    assert.equal(await second.closed, 0, second.output());
    const at = (output: string, label: string) =>
      Number(output.match(new RegExp(`${label} 시작 (\\d+)`))![1]);
    assert.ok(
      at(second.output(), "뒤") < at(first.output(), "앞 2"),
      "앞 실행의 두 번째 반복이 기다리던 실행을 앞질렀다",
    );
  },
);

test("차례를 기다리다 죽은 프로세스의 번호표는 뒤의 평가를 막지 않고, 기다리는 동안 이벤트 루프가 돈다", async (t) => {
  const { root, lock } = evalLocks();
  mkdirSync(`${lock}.line`);
  writeFileSync(join(`${lock}.line`, "1000000000000-4194000"), "");
  const later = globalThis.setTimeout;
  t.mock.method(globalThis, "setTimeout", (run: () => void, ms: number) =>
    later(run, ms === LOCK_POLL_MS ? FAST_POLL_MS : ms),
  );
  // 잠금은 타이머가 여섯 번 돈 뒤에 푼다. 시간으로 풀면 머신이 바쁠 때 타이머가 덜 돈 채 풀려 실패한다
  const enough = 6;
  let ticks = 0;
  await withEvalLock(
    "앞",
    async () => {
      const timer = setInterval(() => {
        ticks += 1;
        if (ticks === enough) rmSync(lock, { recursive: true, force: true });
      }, 20);
      t.after(() => clearInterval(timer));
      // 기다림이 이벤트 루프를 막으면 위 타이머가 잠금을 풀지 못한다. 다른 프로세스가 늦게 풀어 아래 단언이 실패하게 한다
      const { spawn } = await import("node:child_process");
      const fallback = spawn(process.execPath, [
        "-e",
        `setTimeout(() => require("node:fs").rmSync(${JSON.stringify(lock)}, { recursive: true, force: true }), 10_000)`,
      ]);
      t.after(() => fallback.kill("SIGKILL"));
      assert.equal(await withEvalLock("뒤", async () => 7, root, "a"), 7);
      assert.ok(ticks >= enough, "기다리는 동안 타이머가 돌지 않았다");
    },
    root,
    "a",
  );
  assert.deepEqual(readdirSync(`${lock}.line`), []);
});

lockTest(
  "평가를 돌리던 프로세스가 강제로 죽어도 다음 평가가 잠금을 회수하고 돈다",
  async (t) => {
    const { root, lock, run } = await evalLockInChild(t);
    const killed = run(
      "죽을 시나리오",
      `console.log("시작"); await new Promise((done) => setTimeout(done, 600_000));`,
    );
    await killed.printed("시작");
    killed.child.kill("SIGKILL");
    await killed.closed;
    assert.ok(existsSync(lock), "강제로 죽으면 슬롯의 잠금 폴더가 남는다");
    assert.equal(takenSeats(root).length, 1, "강제로 죽으면 자리도 남는다");
    assert.equal(await withEvalLock("다음", async () => 7, root, "a"), 7);
    assert.ok(!existsSync(lock));
    assert.deepEqual(takenSeats(root), []);
  },
);

test("평가가 실패로 끝나도 잠금이 풀리고 실패는 그대로 전해진다", async () => {
  const { root, lock } = evalLocks();
  await assert.rejects(
    withEvalLock(
      "실패",
      async () => {
        assert.ok(existsSync(lock));
        throw new Error("평가를 시작하지 못했다");
      },
      root,
      "a",
    ),
    /평가를 시작하지 못했다/,
  );
  assert.ok(!existsSync(lock));
  assert.deepEqual(takenSeats(root), []);
});

test("죽은 소유자의 pid 를 나중에 뜬 다른 프로세스가 받았으면 버려진 잠금으로 보고 회수한다", async () => {
  const { utimesSync } = await import("node:fs");
  const { root, lock } = evalLocks();
  mkdirSync(lock);
  // 지금 살아 있는 이 테스트 프로세스의 pid 를, 이 프로세스가 뜨기 전에 만든 잠금에 적는다
  writeFileSync(join(lock, "pid"), String(process.pid));
  const old = new Date(Date.now() - 24 * 60 * 60_000);
  utimesSync(lock, old, old);
  assert.equal(await withEvalLock("다음", async () => 7, root, "a"), 7);
});

lockTest(
  "슬롯이 다른 평가 셋은 함께 돌고, 넷째 슬롯은 쥐고 있는 셋을 알리며 기다리다 한 자리가 비면 돈다",
  async (t) => {
    const { root, run } = await evalLockInChild(t);
    const running = ["a", "b", "c"].map((slot) =>
      run(`시나리오 ${slot}`, `console.log("시작"); ${UNTIL_TOLD}`, slot),
    );
    // 셋 다 끝내라는 말을 듣기 전이라, 모두 시작했으면 함께 도는 것이다
    for (const one of running) await one.printed("시작");
    assert.equal(takenSeats(root).length, 3);
    const fourth = run("시나리오 d", `console.log("넷째 돌았다");`, "d");
    await fourth.printed("평가 자리 3개의 차례를 기다린다");
    for (const slot of ["a", "b", "c"])
      assert.ok(
        fourth.output().includes(`슬롯 ${slot}, 시나리오 ${slot}`),
        fourth.output(),
      );
    await new Promise((done) => setTimeout(done, FAST_POLL_MS * 10));
    assert.ok(!fourth.output().includes("넷째 돌았다"), fourth.output());
    running[1].child.stdin.write("끝\n");
    assert.equal(await running[1].closed, 0, running[1].output());
    assert.equal(await fourth.closed, 0, fourth.output());
    assert.ok(fourth.output().includes("넷째 돌았다"));
    for (const one of [running[0], running[2]]) {
      assert.equal(one.child.exitCode, null, "나머지 둘은 계속 돈다");
      one.child.stdin.write("끝\n");
      assert.equal(await one.closed, 0, one.output());
    }
    assert.deepEqual(takenSeats(root), []);
  },
);

lockTest(
  "같은 슬롯의 차례를 기다리는 평가는 자리를 쥐지 않아, 뒤에 온 다른 슬롯이 먼저 돈다",
  async (t) => {
    const { root, run } = await evalLockInChild(t);
    const first = run("앞", `console.log("시작"); ${UNTIL_TOLD}`);
    await first.printed("시작");
    const waiting = [run("뒤 1", ""), run("뒤 2", "")];
    for (const one of waiting)
      await one.printed("슬롯 a 의 평가 차례를 기다린다");
    assert.equal(takenSeats(root).length, 1);
    const other = run("다른 슬롯", "", "b");
    assert.equal(await other.closed, 0, other.output());
    first.child.stdin.write("끝\n");
    for (const one of [first, ...waiting])
      assert.equal(await one.closed, 0, one.output());
  },
);

lockTest(
  "자리 셋이 모두 찼을 때 한 프로세스가 강제로 죽으면 기다리던 다른 슬롯이 그 자리를 되찾는다",
  async (t) => {
    const { root, run } = await evalLockInChild(t);
    const running = ["a", "b", "c"].map((slot) =>
      run(`시나리오 ${slot}`, `console.log("시작"); ${UNTIL_TOLD}`, slot),
    );
    for (const one of running) await one.printed("시작");
    const fourth = run("시나리오 d", "", "d");
    await fourth.printed("평가 자리 3개의 차례를 기다린다");
    running[2].child.kill("SIGKILL");
    await running[2].closed;
    assert.equal(await fourth.closed, 0, fourth.output());
    assert.equal(takenSeats(root).length, 2);
  },
);

test("orch 가 있으면 무거운 구간을 대기열로 감싸고 오래 걸리는 줄은 아는 버전에만 주며, 없는 머신에서는 바로 돌린다", (t) => {
  const bin = mkdtempSync(join(tmpdir(), "orch-bin-"));
  const before = process.env.PATH;
  t.after(() => {
    process.env.PATH = before;
  });
  process.env.PATH = bin;
  assert.deepEqual(heavyPrefix(), []);
  writeFileSync(join(bin, "orch"), "#!/bin/sh\nexit 0\n");
  chmodSync(join(bin, "orch"), 0o755);
  assert.deepEqual(heavyPrefix(), ["orch", "slot", "heavy", "--"]);
  writeFileSync(join(bin, "orch"), '#!/bin/sh\necho "[--long] -- <명령>"\n');
  assert.deepEqual(heavyPrefix(), ["orch", "slot", "heavy", "--long", "--"]);
});

test("스택을 다시 띄우는 명령은 고른 슬롯을 붙여 대기열로 넘기고, 실패하면 어느 명령인지 알린다", (t) => {
  const bin = mkdtempSync(join(tmpdir(), "orch-bin-"));
  const calls = join(bin, "calls");
  const before = process.env.PATH;
  t.after(() => {
    process.env.PATH = before;
  });
  // --help 확인에는 성공하고, 감싼 명령은 돌리지 않고 인자만 적은 뒤 실패하는 가짜 orch 다
  writeFileSync(
    join(bin, "orch"),
    `#!/bin/sh\n[ "$3" = "--help" ] && exit 0\necho "$@" > "${calls}"\nexit 3\n`,
  );
  chmodSync(join(bin, "orch"), 0o755);
  process.env.PATH = bin;
  // 가짜 orch 를 타지 못해도 실제 스택을 바꾸지 않게, 읽기만 하는 명령으로 본다
  assert.throws(() => runStack(["status"]), /local-stack status 실패/);
  assert.match(
    readFileSync(calls, "utf-8"),
    /^slot heavy -- \S*node\S* \S+infra\/local\/local-stack\.ts --slot default status\n$/,
  );
});

test("무거운 검사 자리를 쥔 채 부르면 평가 차례를 기다리지 않고 감싸지 말라고 알리며 멈춘다", async () => {
  const { spawnSync } = await import("node:child_process");
  const { fileURLToPath } = await import("node:url");
  const run = spawnSync(
    process.execPath,
    [fileURLToPath(new URL("./local-regress.ts", import.meta.url))],
    { encoding: "utf-8", env: { ...process.env, HEAVY_SLOT_HELD: "1" } },
  );
  assert.equal(run.status, 2, run.stderr);
  assert.match(run.stderr, /orch slot heavy 로 감싸지 않고 부른다/);
});

/** 연결 API 의 흉내다. `ownAgent` 에 적은 플러그인만 자기 에이전트가 생기고 나머지는 기본 비서에 붙는다. */
const fakeConnections = (
  ownAgent: string[] = [],
  view: (agent: string, bound: string[]) => Response = (_agent, bound) =>
    Response.json({
      connections: bound.map((connectorId) => ({
        connectorId,
        status: "READY",
      })),
    }),
) => {
  const agents = new Set(["primary"]);
  const bound = new Map<string, string>();
  const calls: string[] = [];
  const request = async (_token: string, method: string, route: string) => {
    if (method === "GET" && route === "/agents")
      return Response.json([...agents].map((code) => ({ code })));
    const [, kind, id] = route.split("/");
    if (method === "GET")
      return view(
        id,
        [...bound].filter(([, agent]) => agent === id).map(([it]) => it),
      );
    calls.push(`${method} ${route}`);
    if (method === "POST") {
      const agentCode = ownAgent.includes(id) ? `${id}-agent` : "primary";
      agents.add(agentCode);
      bound.set(id, agentCode);
      return Response.json({
        bindings: [{ agentCode }],
        attachment: { status: "ATTACHED", reason: null },
      });
    }
    if (kind === "agents") agents.delete(id);
    else bound.delete(id);
    return new Response(null, { status: 204 });
  };
  return { agents, bound, calls, request };
};

test("시나리오가 적은 가짜 플러그인은 기본 비서에 붙은 채 준비를 기다리고, 끝나면 연결만 지우고 비서는 남긴다", async () => {
  let reads = 0;
  const api = fakeConnections([], (_agent, bound) => {
    reads += 1;
    if (reads === 1) return new Response(null, { status: 503 });
    const status = reads === 2 ? "PENDING" : "READY";
    return Response.json({
      connections: bound.map((connectorId) => ({ connectorId, status })),
    });
  });
  const detach = await attachConnectors(
    () => "token",
    ["valuation-ontology", "gasang-securities"],
    api.request,
    async () => undefined,
  );
  assert.equal(reads, 3, "일시 오류와 준비 전에는 다시 읽어야 한다");
  assert.deepEqual(
    api.calls,
    [
      "POST /connections/valuation-ontology",
      "POST /connections/gasang-securities",
    ],
    "연결만 하고 에이전트를 만들거나 옮겨 붙이지 않아야 한다",
  );
  await detach();
  assert.deepEqual([...api.agents], ["primary"]);
  assert.equal(api.bound.size, 0, "연결이 남지 않아야 한다");
});

test("회귀 실행기가 가짜 플러그인에 넣는 값은 선언의 칸과 같다", () => {
  const declared = Object.entries(fakePluginDeclarations()).map(
    ([id, { fields }]) => [
      id,
      (fields as { key: string }[]).map(({ key }) => key),
    ],
  );
  const given = Object.entries(FAKE_CONNECTION_VALUES).map(([id, values]) => [
    id,
    Object.keys(values),
  ]);
  assert.deepEqual(Object.fromEntries(given), Object.fromEntries(declared));
});

test("독립 기능처럼 자기 에이전트가 생기는 플러그인은 그 에이전트에서 준비를 기다리고, 끝나면 그 에이전트도 지운다", async () => {
  const api = fakeConnections(["gasang-ledger"]);
  const detach = await attachConnectors(
    () => "token",
    ["valuation-ontology", "gasang-ledger"],
    api.request,
    async () => assert.fail("둘 다 준비됐으면 기다리지 않아야 한다"),
  );
  assert.deepEqual([...api.agents], ["primary", "gasang-ledger-agent"]);
  await detach();
  assert.deepEqual([...api.agents], ["primary"]);
  assert.equal(api.bound.size, 0, "연결이 남지 않아야 한다");
});

test("가짜 플러그인이 어느 에이전트에도 붙지 않으면 까닭을 알리고, 만든 연결을 지운다", async () => {
  const calls: string[] = [];
  await assert.rejects(
    attachConnectors(
      () => "token",
      ["gasang-ledger"],
      async (_token, method, route) => {
        if (method === "GET") return Response.json([{ code: "primary" }]);
        calls.push(`${method} ${route}`);
        return Response.json({
          bindings: [],
          attachment: {
            status: "FAILED",
            reason: "CONNECTOR_PROFILE_NOT_READY",
          },
        });
      },
      async () => undefined,
    ),
    /gasang-ledger: 에이전트에 붙지 않았다\(CONNECTOR_PROFILE_NOT_READY\)/,
  );
  assert.deepEqual(calls, [
    "POST /connections/gasang-ledger",
    "DELETE /connections/gasang-ledger",
  ]);
});

test("연결을 떼다 한 번 실패하면 다시 보내고, 끝내 떼지 못한 것은 이름을 알리며 나머지는 지운다", async () => {
  const api = fakeConnections(["gasang-ledger"]);
  let refused = 0;
  const request = async (token: string, method: string, route: string) => {
    if (method === "DELETE" && route === "/connections/valuation-ontology")
      return new Response(null, { status: 502 });
    if (
      method === "DELETE" &&
      route === "/connections/gasang-ledger" &&
      refused++ === 0
    )
      throw new Error("시간 초과");
    return api.request(token, method, route);
  };
  const detach = await attachConnectors(
    () => "token",
    ["valuation-ontology", "gasang-ledger"],
    request,
    async () => undefined,
  );
  assert.deepEqual(await detach(), ["연결 valuation-ontology"]);
  assert.deepEqual([...api.bound.keys()], ["valuation-ontology"]);
  assert.deepEqual([...api.agents], ["primary"], "생긴 에이전트도 지운다");
});

test("붙이다 실패한 뒤 떼지도 못하면 원래 까닭과 남은 것을 함께 알린다", async () => {
  await assert.rejects(
    attachConnectors(
      () => "token",
      ["gasang-ledger"],
      async (_token, method) => {
        if (method === "GET") return Response.json([{ code: "primary" }]);
        if (method === "DELETE") return new Response(null, { status: 502 });
        return Response.json({ bindings: [], attachment: null });
      },
      async () => undefined,
    ),
    (error: Error) =>
      error instanceof LeftoverError &&
      /에이전트에 붙지 않았다.*떼지 못했다: 연결 gasang-ledger/.test(
        error.message,
      ),
  );
});

test("등록이 실패해 연결이 만들어지지 않았으면 떼지 못했다고 하지 않고 원래 까닭을 알린다", async () => {
  await assert.rejects(
    attachConnectors(
      () => "token",
      ["gasang-ledger"],
      async (_token, method) =>
        method === "GET"
          ? Response.json([{ code: "primary" }])
          : new Response(null, { status: method === "POST" ? 502 : 400 }),
      async () => assert.fail("없는 연결을 거듭 떼지 않아야 한다"),
    ),
    (error: Error) =>
      !(error instanceof LeftoverError) &&
      /POST \/connections\/gasang-ledger 실패: HTTP 502/.test(error.message),
  );
});

test("로컬 가짜가 없는 플러그인은 실제 계정에 붙지 않게 부르기 전에 거절한다", async () => {
  await assert.rejects(
    attachConnectors(
      () => "token",
      ["tossinvest"],
      async () => assert.fail("API 를 부르면 안 된다"),
    ),
    /로컬 가짜 플러그인만/,
  );
});

/** 브라우저 중계의 대역이다. 부른 순서를 적고, 정한 막기 결과를 준다. */
function fakeBlock(owner: number | null, broken: string[] = []) {
  const calls: string[] = [];
  const ask: ProxyCall = (method) => {
    calls.push(method);
    return { owner, blocked: [{ path: "/cart/add", count: 2 }], broken };
  };
  const stop = async () => void calls.push("끄기");
  return { calls, ask, stop };
}

const buying = { name: "buy", blockRequests: ["https://*/cart/add*"] };

test("시나리오가 막을 주소를 적지 않으면 막지 않고, 막히지 않을 패턴을 적으면 돌기 전에 거절한다", () => {
  const parse = (blockRequests?: unknown) =>
    parseScenario("buy", JSON.stringify({ useBundle: "x", blockRequests }));
  assert.deepEqual(parse().blockRequests, []);
  assert.deepEqual(parse(buying.blockRequests).blockRequests, [
    "https://*/cart/add*",
  ]);
  for (const wrong of [[], "https://*/cart*", ["/cart/add"], [1], [""]])
    assert.throws(() => parse(wrong), /blockRequests 는/);
});

test("막을 주소 패턴은 호스트 뒤에 경로가 있고 * 로 끝나야 받는다", () => {
  const parse = (pattern: string) =>
    parseScenario(
      "buy",
      JSON.stringify({ useBundle: "x", blockRequests: [pattern] }),
    ).blockRequests;
  for (const wrong of [
    "https://order.example.test",
    "https://shop.example.test/cart/add",
    "https://order.example.test*",
    "https://order.example.test?next=/*",
    "https://order.example.test/",
    "https://Shop.example.test/cart/add*",
    "*Shop.example.test/cart/add*",
    "https://shop.example.test/장바구니*",
    "https://가게.example.test/cart/add*",
    "*://order.example.test*",
    "*//order.example.test*",
    "*",
  ])
    assert.throws(() => parse(wrong), /blockRequests 는/, wrong);
  for (const right of [
    "https://order.example.test/*",
    "https://*.shop.example.test/cart/add*",
    "http://localhost:8080/cart/add*",
    "*://order.example.test/*",
    "*/cart/add*",
    "https://shop.example.test/Cart/%EC%9E%A5*",
  ])
    assert.deepEqual(parse(right), [right]);
});

test("막을 주소를 적은 회차는 막기를 켠 뒤에 돌고, 막은 횟수와 경로가 결과와 보고서에 남는다", async () => {
  const { calls, ask, stop } = fakeBlock(1);
  const record: RunRecord = {
    startedAt: "2026-12-25T00:00:00.000Z",
    commit: "0".repeat(40),
    cells: [],
    skipped: [],
  };
  const work = async () => calls.push("평가");
  await withRequestBlock(buying, 2, record, work, ask, stop);
  assert.deepEqual(calls, ["PUT", "평가", "끄기", "DELETE"]);
  assert.deepEqual(record.blocks, [
    {
      scenario: "buy",
      round: 2,
      blocked: [{ path: "/cart/add", count: 2 }],
      broken: [],
    },
  ]);
  assert.match(
    render(record, []),
    /## 막은 요청\n\n- buy 2번째 회차: 2번\n  - \/cart\/add: 2번/,
  );
  await withRequestBlock(
    { name: "read", blockRequests: [] },
    1,
    record,
    work,
    ask,
  );
  assert.equal(calls.length, 5);
  assert.equal(record.blocks?.length, 1);
});

test("막기를 켜지 못하면 회차를 시작하지 않고 끄기를 시도하며, 끄지도 못하면 남은 시나리오를 멈춘다", async () => {
  const other = process.pid + 1;
  for (const { owner, offFails, calls: expected, stops } of [
    // 시간을 넘긴 켜기가 중계에서 이어져 막기가 남았다
    {
      owner: process.pid,
      calls: ["PUT", "GET", "끄기", "DELETE"],
      stops: false,
    },
    { owner: null, calls: ["PUT", "GET", "끄기", "DELETE"], stops: false },
    {
      owner: process.pid,
      offFails: true,
      calls: ["PUT", "GET", "끄기", "DELETE"],
      stops: true,
    },
    // 그 사이 다른 실행이 켠 막기는 끄지 않는다
    { owner: other, calls: ["PUT", "GET"], stops: true },
  ]) {
    const { calls, ask, stop } = fakeBlock(owner);
    let ran = false;
    await assert.rejects(
      withRequestBlock(
        buying,
        1,
        {},
        async () => {
          ran = true;
        },
        (method) => {
          const report = ask(method);
          if (method === "PUT") throw new Error("시간을 넘겼다");
          if (method === "DELETE" && offFails) throw new Error("답이 없다");
          return report;
        },
        stop,
      ),
      (error: Error) =>
        /요청 막기를 켜지 못해 회차를 시작하지 않았다. 시간을 넘겼다/.test(
          error.message,
        ) && error instanceof BlockLeftError === stops,
    );
    assert.equal(ran, false);
    assert.deepEqual(calls, expected);
  }
});

test("막기가 중간에 끊긴 회차는 평가가 끝났어도 실패로 센다", async () => {
  const record: Pick<RunRecord, "blocks"> = {};
  await assert.rejects(
    withRequestBlock(
      buying,
      1,
      record,
      async () => {},
      fakeBlock(1, ["끊겼다"]).ask,
      async () => {},
    ),
    /중간에 끊겨 회차를 실패로 센다: 끊겼다/,
  );
  assert.deepEqual(record.blocks?.[0].broken, ["끊겼다"]);
});

test("평가를 끝까지 보지 못하면 막기를 끄지 않고 남은 시나리오를 멈추게 하며, 그때까지 막은 것을 남긴다", async () => {
  const { calls, ask } = fakeBlock(1);
  const record: Pick<RunRecord, "blocks"> = {};
  await assert.rejects(
    withRequestBlock(
      buying,
      1,
      record,
      () => Promise.reject(new Error("응답이 없다")),
      ask,
    ),
    (error: Error) =>
      error instanceof BlockLeftError && /^응답이 없다/.test(error.message),
  );
  assert.deepEqual(calls, ["PUT", "GET"]);
  assert.equal(record.blocks?.[0].blocked[0].count, 2);
});

test("앞 실행이 남긴 막기는 그 실행과 평가가 모두 끝났을 때만 끈다", async () => {
  const dead = 2 ** 30;
  const none = fakeBlock(null);
  await clearLeftBlock(async () => true, none.ask);
  assert.deepEqual(none.calls, ["GET"]);

  const running = fakeBlock(dead);
  await assert.rejects(
    clearLeftBlock(async () => true, running.ask),
    /아직 돌고 있다/,
  );
  const owned = fakeBlock(process.pid);
  await assert.rejects(
    clearLeftBlock(async () => false, owned.ask),
    /다른 회귀 실행/,
  );
  assert.deepEqual([...running.calls, ...owned.calls], ["GET", "GET"]);

  const left = fakeBlock(dead);
  await clearLeftBlock(async () => false, left.ask, left.stop);
  assert.deepEqual(left.calls, ["GET", "끄기", "DELETE"]);
});

test("막기를 읽지 못하면 돌기를 멈추고 슬롯을 다시 띄우라고 안내한다", async () => {
  await assert.rejects(
    clearLeftBlock(
      async () => false,
      () => {
        throw new Error("거절");
      },
    ),
    /요청 막기가 남았는지 읽지 못했다.*up 으로 다시 띄운/,
  );
});

test("Control Plane 으로 브라우저를 끄지 못하면 막기를 켠 채 두고 남은 시나리오를 멈춘다", async () => {
  const { calls, ask } = fakeBlock(1);
  await assert.rejects(
    withRequestBlock(
      buying,
      1,
      {},
      async () => {},
      ask,
      () => Promise.reject(new Error("끄지 못했다")),
    ),
    BlockLeftError,
  );
  assert.deepEqual(calls, ["PUT", "GET"]);
});

test("켜진 브라우저를 관리자 끄기로 끄고, 켜지는 중이거나 거절된 것은 꺼질 때까지 다시 본다", async () => {
  const rows = [
    { id: 1, status: "STOPPED" },
    { id: 2, status: "RUNNING" },
    { id: 3, status: "STARTING" },
  ];
  const stops: string[] = [];
  await stopRunningBrowsers(
    async (_token, method, path) => {
      if (method === "GET") return Response.json(rows);
      stops.push(path);
      // 켜지던 3번은 그 사이 켜지고, 2번의 첫 끄기는 다른 전이와 겹쳐 거절된다
      rows[2].status = "RUNNING";
      if (stops.length === 1) return new Response(null, { status: 409 });
      rows.find(({ id }) => path === `/admin/browsers/${id}/stop`)!.status =
        "STOPPED";
      return Response.json({});
    },
    "토큰",
    1,
  );
  assert.deepEqual(stops, [
    "/admin/browsers/2/stop",
    "/admin/browsers/2/stop",
    "/admin/browsers/3/stop",
  ]);
  await assert.rejects(
    stopRunningBrowsers(
      async () => new Response(null, { status: 500 }),
      "토큰",
      1,
    ),
    /HTTP 500/,
  );
});

describe(
  "여러 프로세스가 나눠 쓰는 평가 잠금",
  { concurrency: Math.min(4, availableParallelism()) },
  () => {
    for (const [name, run] of lockCases) test(name, run);
  },
);
