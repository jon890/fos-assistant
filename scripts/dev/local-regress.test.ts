import assert from "node:assert/strict";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import {
  addEval,
  latestCells,
  loadScenarios,
  mcpState,
  newFailures,
  parseScenario,
  plist,
  render,
  touches,
  type Cell,
} from "./local-regress.ts";
import {
  loosePermissions,
  GOOGLE_FIELDS,
  googleOffWarning,
  missingFields,
  missingMessage,
  parseEnvFile,
} from "./local-stack/config.ts";
import { allowed, allowedCreate } from "./local-stack/docker-proxy.ts";
import {
  envText,
  removeManagedProfiles,
  withPluginLoadTimeout,
  withRootModel,
} from "./local-stack.ts";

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
  assert.ok(
    fixed.startsWith(
      "model:\n  provider: openai-codex\n  default: gpt-6.2-sol\nplugins:",
    ),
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

test("저장소의 시나리오 파일을 모두 읽을 수 있다", () => {
  const scenarios = loadScenarios();
  assert.ok(scenarios.length > 0);
  for (const scenario of scenarios)
    assert.ok(
      scenario.bundleId !== null || scenario.disabled !== null,
      scenario.name,
    );
});

test("--changed 는 경로 앞머리나 시나리오 파일 자신이 바뀐 시나리오만 고른다", () => {
  const scenario = parseScenario(
    "chat",
    JSON.stringify({ bundle: { id: "local-chat" }, paths: ["backend/chat/"] }),
  );
  assert.ok(touches(scenario, ["backend/chat/A.java"]));
  assert.ok(touches(scenario, ["scripts/dev/scenarios/chat.json"]));
  assert.ok(!touches(scenario, ["web/src/a.ts"]));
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
      "| chat/q1 | 1/2 | MISSING_DATE | openai-codex/gpt-x | 4 | 2 | 200 | 40 | 4 |",
    ),
  );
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

test("Hermes 기록으로 평가 profile 의 MCP 연결이 끊겼는지와 다시 붙었는지를 읽는다", () => {
  const failed =
    "[profile=local-evaluation] x WARNING tools.mcp_tool: Failed to connect to MCP server 'fos-assistant': [Errno -2]";
  const parked =
    "[profile=local-evaluation] x WARNING tools.mcp_tool: MCP server 'fos-assistant' failed initial connection after 3 attempts, parking until a reconnect is requested";
  const revived =
    "[profile=local-evaluation] x WARNING tools.mcp_tool: MCP server 'fos-assistant': revived — session healthy again after parking";
  const reconciled =
    "[profile=local-evaluation] x INFO gateway.run_profile_reconcile: MCP servers reconciled with config (local-evaluation): removed=[] added=['career', 'fos-assistant']";
  const other =
    "[profile=local-admin] x WARNING tools.mcp_tool: Failed to connect to MCP server 'fos-assistant': [Errno -2]";
  assert.equal(mcpState(""), "unknown");
  assert.equal(mcpState(other), "unknown");
  assert.equal(mcpState([parked, failed].join("\n")), "down");
  assert.equal(mcpState([failed, revived].join("\n")), "connected");
  assert.equal(mcpState([failed, reconciled].join("\n")), "connected");
  assert.equal(mcpState([reconciled, failed].join("\n")), "down");
});
