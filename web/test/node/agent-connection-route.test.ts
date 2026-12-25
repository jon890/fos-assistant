import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import { toolText } from "../../src/lib/connector-tool-text.ts";
import * as connection from "../../packages/shared/src/lib/connection.ts";
import * as connectionRelease from "../../packages/shared/src/lib/connection-release.ts";
import * as connectionOAuth from "../../packages/shared/src/lib/connection-oauth.ts";
import * as connectionStart from "../../src/lib/connection-start.ts";
import { AGENT_CODE_PATTERN } from "../../packages/shared/src/lib/agent.ts";

import * as connectionBlock from "../../packages/shared/src/lib/agent-connections-block.ts";

const CODE = "a".repeat(12);

function view(change: Record<string, unknown> = {}) {
  return {
    connectorId: "demo-notes",
    title: "검사용 메모",
    connectionStatus: "READY",
    bound: true,
    status: "PENDING",
    restartRequired: false,
    applyFailed: false,
    toolCount: 2,
    skills: ["demo-runner"],
    skippedSkills: [],
    ...change,
  };
}

/** 실제 연결 라우트와 응답 정제를 실행한다. Control Plane 호출만 바꾼다. */
async function loadRoute(
  routeFile: string,
  callContract: (method: string, template: string, params: unknown) => unknown,
): Promise<
  Record<string, (request: Request, context: unknown) => Promise<Response>>
> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      callContract: async (
        method: string,
        template: string,
        { params }: { params: unknown },
      ) => callContract(method, template, JSON.parse(JSON.stringify(params))),
    },
    "@/lib/agent-connections-block": connectionBlock,
    "@/lib/connection": connection,
    "@/lib/connection-release": connectionRelease,
    "@/lib/connection-oauth": connectionOAuth,
    "@/lib/connection-start": connectionStart,
    "@/lib/connector-tool-text": { toolText },
    "@/lib/agent": { AGENT_CODE_PATTERN },
    "@/lib/json-body": {
      readJsonBody: async (request: Request) => ({
        ok: true,
        body: (await request.json()) as Record<string, unknown>,
      }),
    },
  };
  async function load(relative: string) {
    const source = await readFile(new URL(relative, import.meta.url), "utf8");
    const compiled = ts.transpileModule(source, {
      compilerOptions: {
        module: ts.ModuleKind.CommonJS,
        target: ts.ScriptTarget.ES2022,
      },
    }).outputText;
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
  return load(routeFile);
}

const listRoute = "../../src/app/api/agents/[code]/connections/route.ts";
const itemRoute =
  "../../src/app/api/agents/[code]/connections/[connectorId]/route.ts";
const listPath = "/api/v1/agents/{code}/connections";
const itemPath = listPath + "/{connectorId}";
const connectorId = "demo-notes";
const request = new Request("http://localhost/");
const listContext = { params: Promise.resolve({ code: CODE }) };
const itemContext = { params: Promise.resolve({ code: CODE, connectorId }) };

async function bind(answer: unknown): Promise<Response> {
  const route = await loadRoute(itemRoute, (method, path, params) => {
    assert.equal(method, "put");
    assert.equal(path, itemPath);
    assert.deepEqual(params, { code: CODE, connectorId });
    return { ok: true, status: 200, data: answer };
  });
  return route.PUT(request, itemContext);
}

test("붙이기 라우트는 빠진 스킬의 이름과 까닭을 그대로 옮긴다", async () => {
  const skippedSkills = [
    { name: "demo-runner", reasons: ["terminal_off", "sandbox_env_missing"] },
    { name: "demo-report", reasons: ["name_taken"] },
  ];
  const response = await bind(view({ skippedSkills }));
  assert.equal(response.status, 200);
  assert.deepEqual((await response.json()).skippedSkills, skippedSkills);
});

test("붙이기 라우트는 멈춘 설치 표시를 옮긴다", async () => {
  const response = await bind(view({ installStalled: true }));
  assert.equal((await response.json()).installStalled, true);
});

test("붙이기 라우트는 서버가 이어 가는 중인지를 옮긴다", async () => {
  const preparing = await bind(view({ preparing: true }));
  assert.equal((await preparing.json()).preparing, true);
  const stopped = await bind(view({ preparing: false }));
  assert.equal((await stopped.json()).preparing, false);
});

test("빠진 스킬 칸이 없는 응답은 계약과 달라 붙이기 실패로 응답한다", async () => {
  const response = await bind(view({ skippedSkills: undefined }));
  assert.equal(response.status, 502);
});

test("관리자 다시 확인은 빠진 스킬 칸이 없는 계약 응답을 받아 빈 목록으로 옮긴다", async () => {
  const confirmRoute =
    "../../src/app/api/admin/agents/[code]/connections/[connectorId]/confirm/route.ts";
  const route = await loadRoute(confirmRoute, (method, path, params) => {
    assert.equal(method, "post");
    assert.equal(
      path,
      "/api/v1/admin/agents/{code}/connections/{connectorId}/confirm",
    );
    assert.deepEqual(params, { code: CODE, connectorId });
    const { skippedSkills: _skipped, ...admin } = view();
    return { ok: true, status: 200, data: admin };
  });
  const response = await route.POST(
    new Request("http://localhost/", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ restartRequiredSince: null }),
    }),
    itemContext,
  );
  assert.equal(response.status, 200);
  const data = await response.json();
  assert.equal(data.connectorId, connectorId);
  assert.deepEqual(data.skippedSkills, []);
});

test("기본 비서에서 연결을 뗀 뒤 다시 읽으면 기본 비서 안내를 표시할 수 있다", async () => {
  let bound = true;
  const item = await loadRoute(itemRoute, (method, path, params) => {
    assert.equal(method, "delete");
    assert.equal(path, itemPath);
    assert.deepEqual(params, { code: CODE, connectorId });
    bound = false;
    return { ok: true, status: 204, data: null };
  });
  const list = await loadRoute(listRoute, (method, path, params) => {
    assert.equal(method, "get");
    assert.equal(path, listPath);
    assert.deepEqual(params, { code: CODE });
    return {
      ok: true,
      status: 200,
      data: {
        connections: [view({ bound, status: bound ? "PENDING" : null })],
        blockedReason: "PRIMARY_AGENT",
      },
    };
  });

  assert.equal((await item.DELETE(request, itemContext)).status, 204);
  const reloaded = await list.GET(request, listContext);
  assert.equal(reloaded.status, 200);
  const data = await reloaded.json();
  assert.equal(data.connections[0].bound, false);
  assert.equal(data.blockedReason, "PRIMARY_AGENT");
  assert.match(
    connectionBlock.AGENT_CONNECTION_BLOCK_MESSAGES[data.blockedReason],
    /^연결한 서비스는 비서가 직접 써요\./,
  );
});

test("계약에 없는 연결 제한 사유를 받으면 목록 조회 실패로 응답한다", async () => {
  const list = await loadRoute(listRoute, () => ({
    ok: true,
    status: 200,
    data: { connections: [], blockedReason: "toString" },
  }));
  const response = await list.GET(request, listContext);
  assert.equal(response.status, 502);
  assert.equal((await response.json()).code, "CONNECTOR_OPERATION_FAILED");
});
