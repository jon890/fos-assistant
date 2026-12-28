import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as api from "../../packages/admin/src/lib/shared-instructions-api.ts";

/**
 * 공통 지침 서버 라우트 다섯을 실제로 실행한다. Control Plane 호출과 같은 출처 확인만 바꾸고, 받은 경로와 요청을 `calls` 에 남긴다.
 * 브라우저 검사는 이 라우트를 가로채므로 경로와 본문 전달은 여기서 본다.
 */
const webRequire = createRequire(
  new URL("../../package.json", import.meta.url),
);

type Answer =
  | { ok: true; status: number; data: unknown }
  | { ok: false; status: number; code: string; message: string };

async function load(
  file: string,
  dependencies: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const source = await readFile(
    new URL(`../../src/${file}`, import.meta.url),
    "utf8",
  );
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
    URL,
    Response,
    require: (name: string) => dependencies[name] ?? webRequire(name),
  });
  return module.exports;
}

async function routes(answer: Answer, calls: unknown[]) {
  const apiResponse = await load("lib/api-response.ts", {});
  const helper = await load(
    "app/api/admin/shared-instructions/route-helper.ts",
    {
      "@/lib/api-response": apiResponse,
      "@/lib/json-body": await load("lib/json-body.ts", {}),
      "@/lib/same-origin": { rejectCrossOrigin: () => null },
      "@fos/admin/lib/shared-instructions-api.ts": api,
      "@/lib/control-plane": {
        callContract: async (
          method: string,
          path: string,
          options?: unknown,
        ) => {
          calls.push({ method, path, options });
          return answer;
        },
      },
    },
  );
  const dependencies = {
    "@/lib/api-response": apiResponse,
    "@fos/admin/lib/shared-instructions-api.ts": api,
    "@/app/api/admin/shared-instructions/route-helper": helper,
  };
  type Handler = (request: Request, context?: unknown) => Promise<Response>;
  const base = "app/api/admin/shared-instructions";
  return {
    list: (await load(`${base}/route.ts`, dependencies)) as { GET: Handler },
    preview: (await load(`${base}/preview/route.ts`, dependencies)) as {
      GET: Handler;
    },
    section: (await load(`${base}/[key]/route.ts`, dependencies)) as {
      GET: Handler;
      PUT: Handler;
    },
    restore: (await load(`${base}/[key]/restore/route.ts`, dependencies)) as {
      POST: Handler;
    },
    defaultChange: (await load(
      `${base}/[key]/default-change/route.ts`,
      dependencies,
    )) as { POST: Handler },
  };
}

const OK: Answer = { ok: true, status: 200, data: { key: "SERVICE_CONCEPTS" } };

function params(key: string) {
  return { params: Promise.resolve({ key }) };
}

function json(method: string, body: unknown): Request {
  return new Request("http://localhost/", {
    method,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** 라우트는 다른 실행 공간(vm)에서 돌아 객체의 원형이 달라 JSON 으로 맞춰 본다. */
function plain(value: unknown): unknown {
  return JSON.parse(JSON.stringify(value));
}

test("라우트 다섯은 설계의 Control Plane 경로와 메서드, 본문으로 보낸다", async () => {
  const calls: unknown[] = [];
  const route = await routes(OK, calls);

  await route.list.GET(new Request("http://localhost/"));
  await route.preview.GET(new Request("http://localhost/?scope=PROACTIVE"));
  await route.section.GET(
    new Request("http://localhost/"),
    params("SERVICE_CONCEPTS"),
  );
  await route.section.PUT(
    json("PUT", { body: "글", revision: 2 }),
    params("SERVICE_CONCEPTS"),
  );
  await route.restore.POST(
    json("POST", { toRevision: 1, revision: 2 }),
    params("SERVICE_CONCEPTS"),
  );
  const last = await route.defaultChange.POST(
    json("POST", { action: "KEEP", revision: 2 }),
    params("SERVICE_CONCEPTS"),
  );

  assert.equal(last.status, 200);
  assert.deepEqual(plain(calls), [
    { method: "get", path: "/api/v1/admin/shared-instructions" },
    {
      method: "get",
      path: "/api/v1/admin/shared-instructions/preview",
      options: { query: { scope: "PROACTIVE" } },
    },
    {
      method: "get",
      path: "/api/v1/admin/shared-instructions/{key}",
      options: { params: { key: "SERVICE_CONCEPTS" } },
    },
    {
      method: "put",
      path: "/api/v1/admin/shared-instructions/{key}",
      options: {
        params: { key: "SERVICE_CONCEPTS" },
        body: { body: "글", revision: 2 },
      },
    },
    {
      method: "post",
      path: "/api/v1/admin/shared-instructions/{key}/restore",
      options: {
        params: { key: "SERVICE_CONCEPTS" },
        body: { toRevision: 1, revision: 2 },
      },
    },
    {
      method: "post",
      path: "/api/v1/admin/shared-instructions/{key}/default-change",
      options: {
        params: { key: "SERVICE_CONCEPTS" },
        body: { action: "KEEP", revision: 2 },
      },
    },
  ]);
});

test("틀린 열쇠와 실행 종류는 Control Plane 을 부르지 않고 400 이다", async () => {
  const calls: unknown[] = [];
  const route = await routes(OK, calls);

  for (const key of ["../x", "service_concepts"]) {
    assert.equal(
      (await route.section.GET(new Request("http://localhost/"), params(key)))
        .status,
      400,
      key,
    );
    assert.equal(
      (
        await route.restore.POST(
          json("POST", { toRevision: null, revision: 0 }),
          params(key),
        )
      ).status,
      400,
      key,
    );
  }
  assert.equal(
    (await route.preview.GET(new Request("http://localhost/?scope=NOPE")))
      .status,
    400,
  );
  assert.equal(
    (await route.preview.GET(new Request("http://localhost/"))).status,
    400,
  );
  assert.deepEqual(calls, []);
});

test("충돌과 읽지 못한 줄은 상태와 코드를 그대로 넘긴다", async () => {
  for (const [status, code] of [
    [409, "SHARED_INSTRUCTION_CONFLICT"],
    [500, "SHARED_INSTRUCTION_UNREADABLE"],
  ] as const) {
    const route = await routes(
      { ok: false, status, code, message: "원문" },
      [],
    );
    const response =
      status === 409
        ? await route.section.PUT(
            json("PUT", { body: "글", revision: 0 }),
            params("SERVICE_CONCEPTS"),
          )
        : await route.list.GET(new Request("http://localhost/"));
    assert.equal(response.status, status);
    assert.equal(((await response.json()) as { code: string }).code, code);
  }
});

test("지시문 저장과 되돌리기 라우트는 확인할 보호 문장과 확인 답을 그대로 전달한다", async () => {
  const calls: unknown[] = [];
  const guard = { text: "보호 문장", keeps: "지키던 규칙" };
  const rejected = {
    code: "INSTRUCTION_CONFIRM_REQUIRED",
    message: "보호 문장 확인",
    instructionConfirm: { guards: [guard] },
  };
  const { instructionRoute } = (await load(
    "app/api/admin/instructions/route-helper.ts",
    {
      "@/lib/api-response": await load("lib/api-response.ts", {}),
      "@/lib/json-body": await load("lib/json-body.ts", {}),
      "@/lib/same-origin": { rejectCrossOrigin: () => null },
      "@fos/admin/lib/instructions-api.ts": { INSTRUCTION_KEY: /^[a-z0-9-]+$/ },
      "@/lib/control-plane": {
        requestContract: async (
          method: string,
          target: string,
          options: unknown,
        ) => {
          calls.push({ method, target, options });
          return {
            ok: true,
            response: Response.json(rejected, { status: 409 }),
          };
        },
      },
    },
  )) as {
    instructionRoute(
      request: Request,
      context: ReturnType<typeof params>,
      action: "save" | "restore",
    ): Promise<Response>;
  };

  const key = "connection-card";
  const save = { body: "고친 글", revision: 4 };
  const restore = {
    toRevision: 3,
    revision: 4,
    confirmed: { guards: [{ text: guard.text, newText: null }] },
  };
  const put = await instructionRoute(json("PUT", save), params(key), "save");
  const post = await instructionRoute(
    json("POST", restore),
    params(key),
    "restore",
  );
  for (const response of [put, post]) {
    assert.equal(response.status, 409);
    assert.deepEqual(await response.json(), rejected);
  }
  assert.deepEqual(plain(calls), [
    {
      method: "put",
      target: "/api/v1/admin/instructions/{key}",
      options: { params: { key }, body: save },
    },
    {
      method: "post",
      target: "/api/v1/admin/instructions/{key}/restore",
      options: { params: { key }, body: restore },
    },
  ]);
});
