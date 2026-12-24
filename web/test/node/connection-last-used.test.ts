import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import ts from "../../node_modules/typescript/lib/typescript.js";
import { AGENT_CODE_PATTERN } from "../../packages/shared/src/lib/agent.ts";
import * as connectionBlock from "../../packages/shared/src/lib/agent-connections-block.ts";
import * as connection from "../../packages/shared/src/lib/connection.ts";
import * as connectionLoad from "../../packages/shared/src/lib/connection-load.ts";
import * as connectionOAuth from "../../packages/shared/src/lib/connection-oauth.ts";
import * as connectionRelease from "../../packages/shared/src/lib/connection-release.ts";
import * as connectionStart from "../../src/lib/connection-start.ts";
import { compileRoute } from "./compile-route.ts";
import { contractCalls } from "./contract-call.ts";

const USED_AT = "2026-12-24T03:05:00Z";
const webRequire = createRequire(
  new URL("../../package.json", import.meta.url),
);

const ready = {
  connectorId: "demo-notes",
  status: "READY",
  secretPrefixes: {},
  values: {},
  checkedAt: "2026-12-01T00:00:00Z",
  lastUsedAt: null as unknown,
  bindings: [],
  undeclaredTools: 0,
  listedTools: null,
  readOnlyTools: null,
};

function run(code: string, dependencies: Record<string, unknown>) {
  const module = { exports: {} };
  vm.runInNewContext(code, {
    module,
    exports: module.exports,
    TextEncoder,
    require: (name: string) => dependencies[name] ?? webRequire(name),
  });
  return module.exports;
}

/** 실제 GET 라우트와 응답 정제를 실행한다. Control Plane 호출만 바꾼다. */
async function getConnection(lastUsedAt: unknown): Promise<Response> {
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": contractCalls(async (path: string) => {
      assert.equal(path, "/api/v1/connections/demo-notes");
      return { ok: true, status: 200, data: { ...ready, lastUsedAt } };
    }),
    "@/lib/agent-connections-block": connectionBlock,
    "@/lib/connection": connection,
    "@/lib/connection-release": connectionRelease,
    "@/lib/connection-oauth": connectionOAuth,
    "@/lib/connection-start": connectionStart,
    "@/lib/connector-tool-text": {},
    "@/lib/agent": { AGENT_CODE_PATTERN },
    "@/lib/json-body": {},
  };
  const load = async (relative: string) =>
    run(await compileRoute(new URL(relative, import.meta.url)), dependencies);
  dependencies["@/lib/connection-route"] = await load(
    "../../src/lib/connection-route.ts",
  );
  const route = (await load("../../src/app/api/connections/[id]/route.ts")) as {
    GET: (
      request: Request,
      context: { params: Promise<{ id: string }> },
    ) => Promise<Response>;
  };
  return route.GET(new Request("https://web.example.test"), {
    params: Promise.resolve({ id: "demo-notes" }),
  });
}

/** 연결 상태 줄을 실제 컴포넌트로 그린다. 이 검사와 상관없는 부품만 비운다. */
async function renderSummary(lastUsedAt: string | null): Promise<string> {
  const source = await readFile(
    new URL(
      "../../src/components/connector/connection-summary.tsx",
      import.meta.url,
    ),
    "utf8",
  );
  const compiled = ts.transpileModule(source, {
    compilerOptions: {
      jsx: ts.JsxEmit.ReactJSX,
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
    },
  }).outputText;
  const empty = () => null;
  const loaded = run(compiled, {
    "@/lib/connection-load": connectionLoad,
    "@/lib/connection-oauth": connectionOAuth,
    "@/lib/page-head": {},
    "@/components/connector/manual-reconnect-notice": {
      ManualReconnectNotice: empty,
    },
    "@/components/connector/connection-badge": { ConnectionBadge: empty },
    "@/components/connector/connector-not-found": {},
    "@/components/ui/page-frame": {},
    "@/components/ui/page-state": {},
  }) as { ConnectionSummary: (props: object) => React.ReactNode };
  return renderToStaticMarkup(
    loaded.ConnectionSummary({
      fields: [],
      connection: { ...ready, lastUsedAt },
      replaceableKeys: new Set(),
      byButton: false,
      method: null,
    }),
  );
}

test("연결 라우트는 마지막 사용 시각을 그대로 옮기고 쓴 적이 없으면 null 로 준다", async () => {
  const used = await getConnection(USED_AT);
  assert.equal(used.status, 200);
  assert.equal((await used.json()).lastUsedAt, USED_AT);

  const never = await getConnection(null);
  assert.equal(never.status, 200);
  assert.equal((await never.json()).lastUsedAt, null);
});

test("연결 라우트는 시각이 아닌 마지막 사용 값을 화면으로 보내지 않는다", async () => {
  const response = await getConnection("옮기면 안 되는 값");
  assert.notEqual(response.status, 200);
  assert.ok(!(await response.text()).includes("옮기면 안 되는 값"));
});

test("연결 화면은 마지막 사용 시각을 한국 시간으로 보인다", async () => {
  const html = await renderSummary(USED_AT);
  assert.ok(
    html.includes(`마지막 사용: ${connectionLoad.formatChecked(USED_AT)}`),
  );
  assert.match(html, /12:05/);
});

test("쓴 적이 없는 연결은 마지막 사용 줄을 숨기고 마지막 확인은 그대로 보인다", async () => {
  const html = await renderSummary(null);
  assert.ok(!html.includes("마지막 사용"));
  assert.ok(html.includes("마지막 확인"));
});
