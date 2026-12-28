import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import { compileRoute } from "./compile-route.ts";
import { toolText } from "../../src/lib/connector-tool-text.ts";
import * as connection from "../../packages/shared/src/lib/connection.ts";
import * as connectionBlock from "../../packages/shared/src/lib/agent-connections-block.ts";
import * as connectionRelease from "../../packages/shared/src/lib/connection-release.ts";
import * as connectionOAuth from "../../packages/shared/src/lib/connection-oauth.ts";
import * as connectionStart from "../../src/lib/connection-start.ts";
import { AGENT_CODE_PATTERN } from "../../packages/shared/src/lib/agent.ts";
import { contractCalls } from "./contract-call.ts";

const SVG =
  "data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciLz4=";
const PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGP4z8DwHwAFAAH/q842iQAAAABJRU5ErkJggg==";
const LINK = "https://example.com/service";

function summary(change: Record<string, unknown> = {}) {
  return {
    id: "demo-notes",
    title: "검사용 서비스",
    description: "서비스 설명",
    fields: [],
    tools: [],
    myStatus: "DISCONNECTED",
    available: true,
    bindings: [],
    readmeUrl: null,
    linkKind: "service",
    tier: "experimental",
    standardPlugin: false,
    ownerBrowser: false,
    oauth: null,
    startUseCase: null,
    needsShell: false,
    companions: [],
    version: null,
    changes: null,
    changelogUrl: null,
    ...change,
  };
}

/** 실제 GET 라우트와 응답 정제를 실행한다. 세션이 필요한 Control Plane 호출만 바꾼다. */
async function getCatalog(items: unknown[]): Promise<Response> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      ...contractCalls(async (path: string) => {
        assert.equal(path, "/api/v1/connectors");
        return { ok: true, status: 200, data: items };
      }),
    },
    "@/lib/agent-connections-block": connectionBlock,
    "@/lib/connection": connection,
    "@/lib/connection-release": connectionRelease,
    "@/lib/connection-oauth": connectionOAuth,
    "@/lib/connection-start": connectionStart,
    "@/lib/connector-tool-text": { toolText },
    "@/lib/agent": { AGENT_CODE_PATTERN },
    "@/lib/json-body": {},
  };
  async function load(relative: string) {
    const compiled = await compileRoute(new URL(relative, import.meta.url));
    const module = { exports: {} };
    vm.runInNewContext(compiled, {
      module,
      TextEncoder,
      exports: module.exports,
      require: (name: string) => dependencies[name] ?? webRequire(name),
    });
    return module.exports;
  }
  dependencies["@/lib/connection-route"] = await load(
    "../../src/lib/connection-route.ts",
  );
  const route = (await load("../../src/app/api/connectors/route.ts")) as {
    GET: () => Promise<Response>;
  };
  return route.GET();
}

test("웹 카탈로그 라우트는 SVG와 PNG 아이콘, 링크를 유지하고 비밀 칸은 버린다", async () => {
  const response = await getCatalog([
    summary({ icon: SVG, link: LINK, secret: "옮기면 안 되는 값" }),
    summary({ icon: PNG, link: LINK }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    summary({ icon: SVG, link: LINK }),
    summary({ icon: PNG, link: LINK }),
  ]);
});

test("웹 카탈로그 라우트는 로그인 안내 주소와 선언하지 않은 칸을 브라우저로 보내지 않는다", async () => {
  // 로그인 안내는 연결 화면에서 지웠다. 계약에 없는 그 칸이 와도 옮기지 않는다.
  const response = await getCatalog([
    summary({
      ownerBrowserLoginUrl: "https://example.com/login?return_to=%2Fblog",
      secret: "옮기면 안 되는 값",
      undeclared: "선언하지 않은 값",
    }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    summary({ icon: null, link: null }),
  ]);
});

test("함께 연결할 플러그인의 계약 필드만 전달하고 잘못된 권유는 제외한다", async () => {
  const companion = {
    id: "demo-repo",
    title: "검사용 저장소",
    reason: "저장소의 메모를 모아 볼 수 있어요.",
    connected: false,
  };
  const response = await getCatalog([
    summary({
      companions: [
        { ...companion, extra: "전달하지 않는 칸" },
        { ...companion, id: "demo-archive", connected: true },
        { ...companion, id: "../settings" },
        { ...companion, connected: "false" },
      ],
    }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    summary({
      icon: null,
      link: null,
      companions: [
        companion,
        { ...companion, id: "demo-archive", connected: true },
      ],
    }),
  ]);
});

test("아이콘과 링크, README 칸이 없는 옛 카탈로그도 빈 값으로 내려준다", async () => {
  const legacy = summary();
  Reflect.deleteProperty(legacy, "readmeUrl");
  Reflect.deleteProperty(legacy, "linkKind");
  const response = await getCatalog([legacy]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    summary({ icon: null, link: null }),
  ]);
});

test("등급은 stable 만 안정이고 칸이 없거나 모르는 값이면 실험으로 내려준다", async () => {
  const legacy = summary();
  Reflect.deleteProperty(legacy, "tier");
  const response = await getCatalog([
    summary({ tier: "stable" }),
    legacy,
    summary({ tier: "Stable" }),
    summary({ tier: 1 }),
    summary({ tier: null }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(
    ((await response.json()) as { tier: unknown }[]).map((item) => item.tier),
    ["stable", "experimental", "experimental", "experimental", "experimental"],
  );
});

test("장식 칸이 틀려도 플러그인은 유지하고 해당 칸만 비운다", async () => {
  const response = await getCatalog([
    summary({
      icon: "https://example.com/icon.png",
      link: "javascript:alert(1)",
    }),
    summary({ icon: { media_type: "image/png", data: "raw" }, link: 7 }),
    summary({ icon: PNG, link: "https://user:password@example.com/" }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    summary({ icon: null, link: null }),
    summary({ icon: null, link: null }),
    summary({ icon: PNG, link: null }),
  ]);
});

test("두 링크는 독립적으로 정제하고 정책을 유지한다", async () => {
  const readmeUrl = "https://github.com/example/project/blob/main/README.md";
  const tools = [
    {
      name: "write",
      summary: null,
      title: null,
      risk: "WRITE",
      approval: "REQUIRED",
      grant: true,
      guarded: false,
    },
  ];
  const change = { tools };
  const invalid = [
    "http://example.com/",
    "https://user:pw@example.com/",
    "https://example.com/%zz",
    "https://example.com/a\\b",
    "https://example.com/\n",
    "https://example.com/" + "a".repeat(501 - "https://example.com/".length),
    7,
    {},
  ];
  const items = invalid.flatMap((bad) => [
    summary({ ...change, link: bad, readmeUrl, linkKind: "project" }),
    summary({ ...change, link: LINK, readmeUrl: bad, linkKind: "unknown" }),
  ]);
  const response = await getCatalog(items);
  assert.deepEqual(
    await response.json(),
    invalid.flatMap(() => [
      summary({
        ...change,
        icon: null,
        link: null,
        readmeUrl,
        linkKind: "project",
      }),
      summary({
        ...change,
        icon: null,
        link: LINK,
        readmeUrl: null,
        linkKind: "service",
      }),
    ]),
  );
  const max =
    "https://example.com/" + "a".repeat(500 - "https://example.com/".length);
  const accepted = await getCatalog([
    summary({ link: max, readmeUrl: max, linkKind: "project" }),
  ]);
  assert.deepEqual(await accepted.json(), [
    summary({ icon: null, link: max, readmeUrl: max, linkKind: "project" }),
  ]);
  // 직접 만든 서비스(own)는 종류를 그대로 옮긴다.
  const own = await getCatalog([summary({ link: LINK, linkKind: "own" })]);
  assert.equal((await own.json())[0].linkKind, "own");
});

test("실제 GET은 도구 제목도 요약과 같은 규칙으로 정제한다", async () => {
  const response = await getCatalog([
    summary({
      tools: [
        {
          name: "a",
          title: "  쓰기  ",
          risk: "WRITE",
          approval: "REQUIRED",
          grant: true,
        },
        {
          name: "b",
          title: "글\u202e",
          risk: "WRITE",
          approval: "REQUIRED",
          grant: true,
        },
        { name: "c", title: " ", risk: "READ", approval: "NONE", grant: false },
      ],
    }),
  ]);
  const body = await response.json();
  assert.deepEqual(
    body[0].tools.map((tool: { title: string | null }) => tool.title),
    ["쓰기", null, null],
  );
});

test("실제 GET은 공통 경계마다 정책을 보존하고 요약만 정제하며 모델용 설명은 버린다", async () => {
  const vectors = JSON.parse(
    await readFile(
      new URL(
        "../../../test/fixtures/connector-tool-descriptions.json",
        import.meta.url,
      ),
      "utf8",
    ),
  );
  for (const vector of vectors) {
    const tool = {
      name: "write_note",
      title: "메모 쓰기",
      risk: "WRITE",
      approval: "REQUIRED",
      grant: true,
    };
    const response = await getCatalog([
      summary({
        tools: [
          {
            ...tool,
            summary: vector.value,
            description: "모델만 읽는 설명",
            secret: "제외",
          },
        ],
      }),
    ]);
    const body = await response.json();
    assert.deepEqual(
      body[0].tools,
      [{ ...tool, summary: vector.expected, guarded: false }],
      vector.name,
    );
  }
});

test("실제 GET은 금융 보호 표시를 참일 때만 옮기고 다른 값은 거짓으로 읽는다", async () => {
  const tool = {
    title: "주문서 채우기",
    risk: "PURCHASE",
    approval: "ALWAYS",
    grant: false,
  };
  const response = await getCatalog([
    summary({
      tools: [
        { ...tool, name: "a", guarded: true },
        { ...tool, name: "b", guarded: "true" },
        { ...tool, name: "c" },
      ],
    }),
  ]);
  const body = await response.json();
  assert.deepEqual(
    body[0].tools.map((item: { guarded: boolean }) => item.guarded),
    [true, false, false],
  );
});

test("웹 카탈로그 라우트는 표준 플러그인 표시를 참일 때만 옮기고 다른 값은 거짓으로 읽는다", async () => {
  const response = await getCatalog([
    summary({ standardPlugin: true }),
    summary({ standardPlugin: "true" }),
    summary({ standardPlugin: undefined }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(
    (await response.json()).map(
      (item: { standardPlugin: boolean }) => item.standardPlugin,
    ),
    [true, false, false],
  );
});

test("웹 카탈로그 라우트는 ownerBrowser 표시를 참일 때만 옮기고 다른 값은 거짓으로 읽는다", async () => {
  const response = await getCatalog([
    summary({ ownerBrowser: true }),
    summary({ ownerBrowser: "true" }),
    summary({ ownerBrowser: undefined }),
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(
    (await response.json()).map(
      (item: { ownerBrowser: boolean }) => item.ownerBrowser,
    ),
    [true, false, false],
  );
});

test("시작 사례는 제목과 글만 옮기고, 비었거나 없으면 null 이며 셸 필요 표시는 참일 때만 옮긴다", async () => {
  const response = await getCatalog([
    summary({
      startUseCase: {
        id: "start",
        title: " 시작하기 ",
        prompt: "시작해 줘",
        extra: "x",
      },
      needsShell: true,
    }),
    summary({
      startUseCase: { id: "start", title: "", prompt: "시작해 줘" },
      needsShell: "true",
    }),
    summary({ startUseCase: undefined, needsShell: undefined }),
  ]);
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.deepEqual(
    body.map((item: { startUseCase: unknown; needsShell: boolean }) => [
      item.startUseCase,
      item.needsShell,
    ]),
    [
      [{ title: "시작하기", prompt: "시작해 줘" }, true],
      [null, false],
      [null, false],
    ],
  );
});

test("붙은 에이전트 줄은 빠진 스킬의 계약 칸만 옮긴다", async () => {
  const binding = {
    agentCode: "a-made",
    agentName: "담당",
    status: "READY",
    restartRequired: false,
    applyFailed: false,
    skippedSkills: [],
  };
  const response = await getCatalog([
    summary({
      bindings: [
        {
          ...binding,
          skippedSkills: [
            { name: "memo", reasons: ["sandbox_env_missing"], extra: 1 },
          ],
        },
        binding,
      ],
    }),
  ]);
  assert.equal(response.status, 200);
  const [item] = await response.json();
  assert.deepEqual(
    item.bindings.map(
      (entry: { skippedSkills: unknown }) => entry.skippedSkills,
    ),
    [[{ name: "memo", reasons: ["sandbox_env_missing"] }], []],
  );
});

test("단추 연결 선언은 계약의 칸만 옮기고 https 가 아닌 설정 주소는 버린다", async () => {
  const oauth = {
    provider: "github",
    ready: true,
    fields: ["github_token", "BAD KEY"],
    settingsUrl: "https://github.com/settings/applications",
    installSettingsUrl: "javascript:alert(1)",
    clientSecret: "옮기면 안 되는 값",
  };
  const response = await getCatalog([summary({ oauth })]);
  assert.deepEqual(await response.json(), [
    summary({
      icon: null,
      link: null,
      oauth: {
        provider: "github",
        ready: true,
        fields: ["github_token"],
        settingsUrl: "https://github.com/settings/applications",
        installSettingsUrl: null,
      },
    }),
  ]);
});

test("단추 연결 선언의 모양이 틀리면 그 칸만 null 로 두고 플러그인은 입력 칸으로 남긴다", async () => {
  for (const oauth of [
    { provider: "GitHub!", ready: true, fields: ["token"] },
    { provider: "github", ready: true, fields: ["BAD KEY", 1] },
    { provider: "github", ready: true },
    "github",
  ]) {
    const response = await getCatalog([summary({ oauth })]);
    assert.equal(response.status, 200);
    const [item] = (await response.json()) as { oauth: unknown }[];
    assert.equal(item.oauth, null);
  }
});

test("단추가 대신할 칸이 없는 플러그인은 단추로만 연결하는 선언으로 읽는다", async () => {
  const oauth = {
    provider: "google",
    ready: true,
    fields: [],
    settingsUrl: "https://myaccount.google.com/connections",
    installSettingsUrl: null,
  };
  const response = await getCatalog([summary({ fields: [], oauth })]);
  const [item] = (await response.json()) as { oauth: unknown }[];
  assert.deepEqual(item.oauth, oauth);
});

test("버전과 바뀐 점, 기록 주소를 옮기고 모양이 틀린 칸만 null 로 둔다", async () => {
  const changes = [
    { version: "0.2.0", date: "2026-12-02", items: ["둘", "**굵게**"] },
    { version: "0.1.0", date: "2026-12-01", items: ["하나"] },
  ];
  const changelogUrl = "https://example.com/demo/CHANGELOG.md";
  const response = await getCatalog([
    summary({ version: "0.2.0", changes, changelogUrl, extra: "버림" }),
    summary({
      version: "0.2.0",
      changes: [...changes, changes[0], changes[1]],
    }),
    summary({
      version: "0.2.0",
      changes: [{ ...changes[0], items: Array(11).fill("줄") }],
    }),
    summary({ version: "0.2.0", changes: [{ ...changes[0], items: [1] }] }),
    summary({
      version: "0.2.0",
      changes: "글",
      changelogUrl: "http://example.com/x",
    }),
    summary({ version: 2, changes }),
  ]);
  assert.equal(response.status, 200);
  const body = (await response.json()) as Record<string, unknown>[];
  assert.deepEqual(
    body.map(({ version, changes: found, changelogUrl: url }) => ({
      version,
      changes: found,
      changelogUrl: url,
    })),
    [
      { version: "0.2.0", changes, changelogUrl },
      { version: "0.2.0", changes: null, changelogUrl: null },
      { version: "0.2.0", changes: null, changelogUrl: null },
      { version: "0.2.0", changes: null, changelogUrl: null },
      { version: "0.2.0", changes: null, changelogUrl: null },
      // 버전이 없으면 바뀐 점도 그리지 않는다.
      { version: null, changes: null, changelogUrl: null },
    ],
  );
  assert.equal(body.length, 6);
  assert.equal("extra" in body[0], false);
});
