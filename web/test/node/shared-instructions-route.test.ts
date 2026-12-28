import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import { INSTRUCTION_KEY } from "../../packages/admin/src/lib/instructions-api.ts";
import { PREVIEW_SCOPES } from "../../packages/admin/src/lib/shared-instructions-api.ts";

const webRequire = createRequire(
  new URL("../../package.json", import.meta.url),
);

type Answer = { status: number; json: unknown };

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

/** 실제 웹 라우트를 열어 Control Plane 호출만 대역으로 바꾼다. */
async function routes(answer: Answer, calls: unknown[]) {
  const dependencies = {
    "@/lib/api-response": await load("lib/api-response.ts", {}),
    "@/lib/json-body": await load("lib/json-body.ts", {}),
    "@fos/admin/lib/instructions-api.ts": { INSTRUCTION_KEY },
    "@fos/admin/lib/shared-instructions-api.ts": { PREVIEW_SCOPES },
    "@/lib/control-plane": {
      callContract: async (
        method: string,
        target: string,
        options?: unknown,
      ) => {
        calls.push({ method, target, options });
        return answer.status >= 400
          ? { ok: false, status: answer.status, ...(answer.json as object) }
          : { ok: true, status: answer.status, data: answer.json };
      },
      requestContract: async (
        method: string,
        target: string,
        options: unknown,
      ) => {
        calls.push({ method, target, options });
        return {
          ok: true,
          response: Response.json(answer.json, { status: answer.status }),
        };
      },
    },
  };
  const base = "app/api/admin/instructions";
  const helper = await load(`${base}/route-helper.ts`, {
    ...dependencies,
    "@/lib/same-origin": await load("lib/same-origin.ts", dependencies),
  });
  const detailed = {
    ...dependencies,
    "@/app/api/admin/instructions/route-helper": helper,
  };
  type Handler = (
    request: Request,
    context?: ReturnType<typeof params>,
  ) => Promise<Response>;
  return {
    list: (await load(`${base}/route.ts`, dependencies)) as { GET: Handler },
    detail: (await load(`${base}/[key]/route.ts`, detailed)) as {
      GET: Handler;
      PUT: Handler;
    },
    restore: (await load(`${base}/[key]/restore/route.ts`, detailed)) as {
      POST: Handler;
    },
    preview: (await load(
      "app/api/admin/shared-instructions/preview/route.ts",
      dependencies,
    )) as { GET: Handler },
  };
}

const OK: Answer = { status: 200, json: { key: "connection-card" } };
const KEY = "connection-card";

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

/** 별도 실행 공간에서 돌려준 객체는 JSON으로 맞춰 비교한다. */
function plain(value: unknown): unknown {
  return JSON.parse(JSON.stringify(value));
}

test("목록과 한 지시문은 새 Control Plane 경로로 읽고 미리보기는 공통 지침 경로로 읽는다", async () => {
  const calls: unknown[] = [];
  const route = await routes(OK, calls);
  const list = await route.list.GET(new Request("http://localhost/"));
  const detail = await route.detail.GET(
    new Request("http://localhost/"),
    params(KEY),
  );
  const preview = await route.preview.GET(
    new Request("http://localhost/?scope=PROACTIVE"),
  );
  for (const response of [list, detail, preview]) {
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), OK.json);
  }
  assert.deepEqual(plain(calls), [
    { method: "get", target: "/api/v1/admin/instructions" },
    {
      method: "get",
      target: "/api/v1/admin/instructions/{key}",
      options: { params: { key: KEY } },
    },
    {
      method: "get",
      target: "/api/v1/admin/shared-instructions/preview",
      options: { query: { scope: "PROACTIVE" } },
    },
  ]);
});

test("틀린 지시문 이름과 실행 종류, 교차 출처 저장은 Control Plane을 부르지 않는다", async () => {
  const calls: unknown[] = [];
  const route = await routes(OK, calls);
  for (const key of ["../x", "SERVICE_CONCEPTS"]) {
    const response = await route.detail.GET(
      new Request("http://localhost/"),
      params(key),
    );
    assert.equal(response.status, 400, key);
  }
  for (const query of ["", "?scope=NOPE"]) {
    assert.equal(
      (await route.preview.GET(new Request(`http://localhost/${query}`)))
        .status,
      400,
    );
  }
  const crossOrigin = json("PUT", { body: "글", revision: 1 });
  crossOrigin.headers.set("sec-fetch-site", "cross-site");
  assert.equal((await route.detail.PUT(crossOrigin, params(KEY))).status, 403);
  assert.deepEqual(calls, []);
});

test("지시문 저장과 되돌리기 라우트는 확인할 보호 문장과 확인 답을 그대로 전달한다", async () => {
  const calls: unknown[] = [];
  const guard = { text: "보호 문장", keeps: "지키던 규칙" };
  const rejected = {
    code: "INSTRUCTION_CONFIRM_REQUIRED",
    message: "보호 문장 확인",
    instructionConfirm: { guards: [guard] },
  };
  const route = await routes({ status: 409, json: rejected }, calls);
  const save = { body: "고친 글", revision: 4 };
  const restore = {
    toRevision: 3,
    revision: 4,
    confirmed: { guards: [{ text: guard.text, newText: null }] },
  };
  const put = await route.detail.PUT(json("PUT", save), params(KEY));
  const post = await route.restore.POST(json("POST", restore), params(KEY));
  for (const response of [put, post]) {
    assert.equal(response.status, 409);
    assert.deepEqual(await response.json(), rejected);
  }
  assert.deepEqual(plain(calls), [
    {
      method: "put",
      target: "/api/v1/admin/instructions/{key}",
      options: { params: { key: KEY }, body: save },
    },
    {
      method: "post",
      target: "/api/v1/admin/instructions/{key}/restore",
      options: { params: { key: KEY }, body: restore },
    },
  ]);
});
