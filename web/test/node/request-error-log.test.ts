import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as controlPlaneLog from "../../packages/shared/src/lib/control-plane-log.ts";

/** 실제 파일을 읽어 실행한다. `@/` 경로는 넘긴 것으로 바꾼다. */
async function load<T>(
  file: string,
  dependencies: Record<string, unknown>,
): Promise<T> {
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
    console,
    Response,
    URL,
  });
  return module.exports as T;
}

test("처리하지 못한 요청 오류는 라우트 파일 경로와 종류, digest 만 남기고 메시지와 실제 주소는 넣지 않는다", async (t) => {
  const logged = t.mock.method(console, "error", () => {});
  const { onRequestError } = await load<{
    onRequestError: (
      error: unknown,
      request: { path: string; method: string; headers: object },
      context: object,
    ) => void;
  }>("../../src/instrumentation.ts", {
    "@/lib/control-plane-log": controlPlaneLog,
  });
  const error = Object.assign(
    new TypeError("fetch failed user@example.com", {
      cause: Object.assign(new Error("connect ECONNREFUSED"), {
        code: "ECONNREFUSED",
      }),
    }),
    { digest: "123456" },
  );

  onRequestError(
    error,
    { path: "/memory?memory=42", method: "GET", headers: {} },
    {
      routerKind: "App Router",
      routePath: "/memory",
      routeType: "render",
      renderSource: "react-server-components",
      revalidateReason: undefined,
    },
  );

  assert.deepEqual(
    // 다른 실행 영역에서 만든 인자 배열이라 첫 인자만 꺼내 비교한다.
    logged.mock.calls.map((call) => call.arguments[0]),
    [
      "[request-error] method=GET route=/memory type=render source=react-server-components error=TypeError cause=Error/ECONNREFUSED digest=123456",
    ],
  );
});

test("로그아웃이 실패하면 500 을 내고 오류 객체 대신 종류만 남긴다", async (t) => {
  const logged = t.mock.method(console, "error", () => {});
  const route = await load<{ POST: (request: Request) => Promise<Response> }>(
    "../../src/app/signout/route.ts",
    {
      "@/auth": {
        signOut: async () => {
          throw new Error("session token=abc");
        },
      },
      "@/lib/control-plane-log": controlPlaneLog,
    },
  );

  const response = await route.POST(
    new Request("http://localhost/signout", { method: "POST" }),
  );

  assert.equal(response.status, 500);
  assert.deepEqual(
    // 다른 실행 영역에서 만든 인자 배열이라 첫 인자만 꺼내 비교한다.
    logged.mock.calls.map((call) => call.arguments[0]),
    ["[signout] 로그아웃하지 못했다 error=Error"],
  );
});
