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

import "./shared/test-slot.ts";
import { restoreSandboxDefaults, waitForFirstAdmin } from "./shared/api.ts";
import { ensureDashboardToken } from "./stack/secrets.ts";
import { parseUpArgs } from "./stack/up.ts";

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

test("첫 관리자가 아직 등록되지 않았으면 조회만 다시 하고 등록된 뒤에 끝나며 비밀값을 만들지 않는다", async () => {
  const routes: string[] = [];
  const waits: number[] = [];
  const request = async (_token: string, method: string, route: string) => {
    routes.push(`${method} ${route}`);
    return new Response(null, { status: [401, 403, 200][routes.length - 1] });
  };

  await waitForFirstAdmin("test-token", request, async (ms) => {
    waits.push(ms);
  });
  assert.deepEqual(routes, Array(3).fill("GET /admin/secrets"));
  assert.deepEqual(waits, [2_000, 2_000]);
});

test("첫 관리자 확인이 끝내 거절되거나 응답이 없으면 본문 대신 상태만 알리고 멈춘다", async () => {
  await assert.rejects(
    waitForFirstAdmin(
      "test-token",
      async () => new Response("본문은 출력하지 않는다", { status: 403 }),
      async () => {},
    ),
    { message: "첫 관리자로 관리 API 를 부르지 못했다 (HTTP 403)" },
  );
  await assert.rejects(
    waitForFirstAdmin("test-token", async () => {
      throw new Error("연결 실패");
    }),
    { message: "첫 관리자 확인 요청에 응답이 없다" },
  );
});

test("backend 만 다시 띄울 때 --no-deps 를 서비스 이름에서 분리하고 서비스 생략은 막는다", () => {
  assert.deepEqual(parseUpArgs(["backend", "--no-deps"]), {
    services: ["backend"],
    noDeps: true,
  });
  assert.deepEqual(parseUpArgs([]), { services: [], noDeps: false });
  assert.throws(() => parseUpArgs(["--no-deps"]), /서비스를 지정한다/);
});
