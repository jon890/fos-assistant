import assert from "node:assert/strict";
import { readFile, mkdtemp, rm, writeFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as commitParser from "../../packages/shared/src/lib/source-commit.ts";
import { contractCalls } from "./contract-call.ts";

const A = "a".repeat(40);
const B = "b".repeat(40);
const EMAIL = "admin@example.test";
const ADMIN = { id: 1, email: EMAIL, role: "ADMIN" };
const REVISION = "/api/v1/admin/build-revision";
const ME = "/api/v1/me";

const ok = (data: unknown) => ({ ok: true, status: 200, data });
const rejected = (status: number) => ({
  ok: false,
  status,
  code: "private-code",
  message: "private diagnostic",
});

async function load(
  file: string,
  dependencies: Record<string, unknown>,
  globals: Record<string, unknown> = {},
) {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const source = await readFile(new URL(file, import.meta.url), "utf8");
  const compiled = ts.transpileModule(source, {
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
    },
  }).outputText;
  const module = { exports: {} };
  vm.runInNewContext(compiled, {
    module,
    exports: module.exports,
    require: (name: string) => dependencies[name] ?? webRequire(name),
    ...globals,
  });
  return module.exports;
}

/** 제품 라우트를 실행하고 Control Plane 의 답과 웹 빌드 파일만 바꾼다. 파일을 읽기 전에 현재 권한 확인이 끝났는지 본다. */
async function request(
  revision: unknown,
  me: unknown,
  {
    web = B,
    email = EMAIL,
    crossOrigin = false,
  }: {
    web?: string | null;
    email?: string;
    crossOrigin?: boolean;
  } = {},
) {
  const calls: string[] = [];
  const errors = await load("../../src/lib/api-response.ts", {
    "next/server": { NextResponse: Response },
  });
  const route = (await load("../../src/app/api/admin/build-revision/route.ts", {
    "@/auth": { auth: async () => (email ? { user: { email } } : null) },
    "@/lib/control-plane": contractCalls(async (path) => {
      calls.push(path);
      const value = path === REVISION ? revision : me;
      if (value instanceof Error) throw value;
      return value;
    }),
    "@/lib/build-revision": {
      webSourceCommit: async () => {
        calls.push("read web file");
        return web;
      },
    },
    "@/lib/same-origin": { isSameOrigin: () => !crossOrigin },
    "@fos/shared/lib/source-commit.ts": commitParser,
    "@/lib/api-response": errors,
    "next/server": { NextResponse: Response },
  })) as { GET: (request: Request) => Promise<Response> };
  const response = await route.GET(
    new Request("https://example.test/api/admin/build-revision"),
  );
  assert.equal(response.headers.get("cache-control"), "no-store");
  return { status: response.status, body: await response.json(), calls };
}

test("관리자 조회 성공은 이번 응답의 두 커밋만 보이며 캐시에 저장하지 않는다", async () => {
  const first = await request(ok({ sourceCommit: A }), null, { web: A });
  const second = await request(ok({ sourceCommit: A }), null, { web: B });
  assert.equal(first.status, 200);
  assert.deepEqual(first.body, {
    webSourceCommit: A,
    backendSourceCommit: A,
    backendLookup: "SAMPLED",
  });
  assert.deepEqual(second.body, {
    webSourceCommit: B,
    backendSourceCommit: A,
    backendLookup: "SAMPLED",
  });
  assert.deepEqual(second.calls, [REVISION, "read web file"]);
  const unset = await request(ok({ sourceCommit: null }), null, { web: null });
  assert.deepEqual(unset.body, {
    webSourceCommit: null,
    backendSourceCommit: null,
    backendLookup: "SAMPLED",
  });
});

test("백엔드 조회 실패 중에도 현재 세션의 관리자가 확인될 때만 이번 웹 커밋을 보인다", async () => {
  for (const failure of [
    rejected(503),
    rejected(404),
    new Error("connection failed"),
    ok({ sourceCommit: "invalid" }),
    ok({ sourceCommit: A + "\n" }),
    ok({}),
    ok(null),
  ]) {
    const current = await request(failure, ok(ADMIN));
    assert.equal(current.status, 200);
    assert.deepEqual(current.body, {
      webSourceCommit: B,
      backendSourceCommit: null,
      backendLookup: "FAILED",
    });
    assert.deepEqual(current.calls, [REVISION, ME, "read web file"]);
  }
});

test("관리자 경로가 인증이나 권한을 거절하면 역할을 다시 묻거나 웹 파일을 읽지 않는다", async () => {
  for (const status of [401, 403]) {
    const current = await request(rejected(status), ok(ADMIN));
    assert.equal(current.status, status);
    assert.deepEqual(current.calls, [REVISION]);
    assert.doesNotMatch(JSON.stringify(current.body), /sourceCommit|private/);
  }
});

test("앞 조회에서 관리자가 확인됐어도 새 요청의 역할이나 신원을 확인하지 못하면 빌드 값을 모두 숨긴다", async () => {
  const previous = await request(ok({ sourceCommit: A }), null);
  assert.equal(previous.status, 200);
  for (const [me, status] of [
    [rejected(503), 503],
    [rejected(401), 401],
    [rejected(403), 403],
    [new Error("network"), 503],
    [ok(null), 503],
    [ok({ role: "ADMIN" }), 503],
    [ok({ ...ADMIN, email: "other@example.test" }), 503],
    [ok({ ...ADMIN, role: "MEMBER" }), 403],
  ] as const) {
    const current = await request(rejected(503), me);
    assert.equal(current.status, status);
    assert.deepEqual(current.calls, [REVISION, ME]);
    assert.doesNotMatch(JSON.stringify(current.body), /sourceCommit|private/);
  }
  const noSession = await request(rejected(503), ok(ADMIN), { email: "" });
  assert.equal(noSession.status, 401);
  assert.deepEqual(noSession.calls, [REVISION]);
  const crossOrigin = await request(ok({ sourceCommit: A }), ok(ADMIN), {
    crossOrigin: true,
  });
  assert.equal(crossOrigin.status, 403);
  assert.deepEqual(crossOrigin.calls, []);
});

test("응답 중인 웹은 고정한 산출물 파일만 읽고 환경의 커밋을 대신 쓰지 않는다", async () => {
  const dir = await mkdtemp(join(tmpdir(), "build-revision-"));
  try {
    const reader = (await load(
      "../../src/lib/build-revision.ts",
      { "@fos/shared/lib/source-commit.ts": commitParser },
      { process: { cwd: () => dir, env: { SOURCE_COMMIT: A } } },
    )) as { webSourceCommit: () => Promise<string | null> };
    assert.equal(await reader.webSourceCommit(), null);
    const path = join(dir, "fos-source-commit.txt");
    for (const [value, expected] of [
      ["", null],
      ["\n", null],
      [A + "\n", A],
      [B, B],
      [A + "\n\n", null],
      [A + "\r\n", null],
      [" " + A, null],
      [A + " ", null],
      [A + "\n ", null],
      [A.slice(1), null],
      [A + "a".repeat(100), null],
      [A.toUpperCase(), null],
      ["not a commit", null],
    ]) {
      await writeFile(path, value!);
      assert.equal(await reader.webSourceCommit(), expected);
    }
  } finally {
    await rm(dir, { force: true, recursive: true });
  }
});
