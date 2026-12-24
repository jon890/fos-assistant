import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  mkdtempSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import "./test-slot.ts";
import { ensureDashboardToken, parseUpArgs } from "./local-stack.ts";
import { ensureBrowserGateway, restoreSandboxDefaults } from "./api.ts";

test("문자 종류가 부족한 대시보드 토큰은 교체하고 다음 기동에 재사용한다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "local-dashboard-token-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, "dashboard-token");
  const weak = "0123456789abcde".repeat(4);
  writeFileSync(file, weak);

  const token = ensureDashboardToken(file);
  assert.notEqual(token, weak);
  assert.match(token, /^[A-Za-z0-9_-]{43}$/);
  assert.ok(new Set(token).size >= 16);
  assert.equal(readFileSync(file, "utf-8"), token);
  assert.equal(statSync(file).mode & 0o777, 0o600);
  assert.equal(ensureDashboardToken(file), token);
});

test("문자 종류가 충분해도 나머지 인증 기준에 못 미치면 교체하고 유효한 옛 토큰은 유지한다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "local-dashboard-strength-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, "dashboard-token");
  for (const weak of ["0123456789abcdef", "0".repeat(49) + "123456789abcdef"]) {
    writeFileSync(file, weak);
    assert.notEqual(ensureDashboardToken(file), weak);
  }
  const legacy = "0123456789abcdef".repeat(4);
  writeFileSync(file, legacy);
  assert.equal(ensureDashboardToken(file), legacy);
});

test("기존 슬롯이 관리하는 Hermes 에이전트에서 빠진 셸 기본 도구만 복구한다", async () => {
  const local = {
    code: "test",
    hermesProfile: "test",
    runtime: "HERMES",
    apiBaseUrl: "http://fos-local-hermes:8642/p/test",
  };
  const calls: unknown[] = [];
  let names = ["web", "terminal"];
  const request = async (
    _token: string,
    method: string,
    route: string,
    body?: unknown,
  ) => {
    calls.push([method, route, body]);
    if (route === "/admin/agents")
      return Response.json([
        local,
        { ...local, code: "other", apiBaseUrl: "https://example.com/p/test" },
        { ...local, code: "manual", hermesProfile: "manual" },
        { ...local, code: "disconnected", connectorRemoved: true },
      ]);
    if (method === "PUT") names = (body as { enabled: string[] }).enabled;
    return Response.json({
      toolsets: names.map((name) => ({ name, enabled: true })),
    });
  };

  assert.deepEqual(
    await restoreSandboxDefaults("test-token", new Set(["test"]), request),
    { restored: 1, blockedBySkills: 0 },
  );
  assert.deepEqual(
    await restoreSandboxDefaults("test-token", new Set(["test"]), request),
    { restored: 0, blockedBySkills: 0 },
  );
  assert.deepEqual(calls, [
    ["GET", "/admin/agents", undefined],
    ["GET", "/admin/agents/test/tools", undefined],
    [
      "PUT",
      "/admin/agents/test/tools",
      { enabled: ["web", "terminal", "file", "code_execution"] },
    ],
    ["GET", "/admin/agents", undefined],
    ["GET", "/admin/agents/test/tools", undefined],
  ]);
});

test("기존 진입점은 새 진입점과 같은 도움말과 종료 코드를 돌려준다", () => {
  const inputs = [
    new URL("./local-stack.ts", import.meta.url),
    new URL("../../scripts/dev/local-stack.ts", import.meta.url),
  ];
  for (const [arg, expected] of [
    ["help", 0],
    ["unknown-command", 2],
  ] as const) {
    const [current, previous] = inputs.map((input) =>
      spawnSync(process.execPath, [fileURLToPath(input), arg], {
        encoding: "utf8",
      }),
    );
    assert.ifError(current.error);
    assert.ifError(previous.error);
    assert.equal(current.status, expected);
    assert.equal(previous.status, current.status);
    assert.equal(previous.stdout, current.stdout);
    assert.equal(previous.stderr, current.stderr);
  }
});

test("빈 DB 에서 브라우저 중계 서명 비밀을 만들고 다음 up 에서는 있는 값을 유지한다", async () => {
  const routes: string[] = [];
  let set = false;
  const request = async (_token: string, method: string, route: string) => {
    routes.push(`${method} ${route}`);
    if (method === "POST") set = true;
    return Response.json({ storeAvailable: true, browserGateway: { set } });
  };

  assert.equal(await ensureBrowserGateway("test-token", request), true);
  assert.equal(await ensureBrowserGateway("test-token", request), false);
  assert.deepEqual(routes, [
    "GET /admin/secrets",
    "POST /admin/secrets/browser-gateway/regenerate",
    "GET /admin/secrets",
  ]);
});

test("저장소 사용 가능 또는 기존 값 유무를 확인하지 못하면 생성을 요청하지 않는다", async () => {
  for (const status of [
    { storeAvailable: false, browserGateway: { set: false } },
    { storeAvailable: true, browserGateway: {} },
  ]) {
    const request = async (_token: string, method: string) => {
      assert.equal(method, "GET");
      return Response.json(status);
    };
    await assert.rejects(
      ensureBrowserGateway("test-token", request),
      /만들 수 있는 상태가 아니다/,
    );
  }
});

test("첫 관리자가 아직 등록되지 않았으면 조회만 다시 하고 등록 뒤에 중계 서명 비밀을 만든다", async () => {
  const methods: string[] = [];
  const request = async (_token: string, method: string) => {
    methods.push(method);
    if (methods.length === 1) return new Response(null, { status: 403 });
    return Response.json({
      storeAvailable: true,
      browserGateway: { set: method === "POST" },
    });
  };

  assert.equal(
    await ensureBrowserGateway("test-token", request, async () => {}),
    true,
  );
  assert.deepEqual(methods, ["GET", "GET", "POST"]);
});

test("브라우저 중계 서명 비밀 생성이 거절되면 응답 본문 대신 상태 코드만 알린다", async () => {
  const request = async (_token: string, method: string) =>
    method === "GET"
      ? Response.json({ storeAvailable: true, browserGateway: { set: false } })
      : new Response("본문은 출력하지 않는다", { status: 503 });

  await assert.rejects(ensureBrowserGateway("test-token", request), {
    message: "브라우저 중계 서명 비밀을 만들지 못했다 (HTTP 503)",
  });
});

test("backend 만 다시 띄울 때 --no-deps 를 서비스 이름에서 분리하고 서비스 생략은 막는다", () => {
  assert.deepEqual(parseUpArgs(["backend", "--no-deps"]), {
    services: ["backend"],
    noDeps: true,
  });
  assert.deepEqual(parseUpArgs([]), { services: [], noDeps: false });
  assert.throws(() => parseUpArgs(["--no-deps"]), /서비스를 지정한다/);
});
