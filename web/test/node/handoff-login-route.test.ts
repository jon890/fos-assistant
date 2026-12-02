import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as handoffLogin from "../../src/lib/handoff-login.ts";
import * as conversationId from "../../src/lib/conversation-id.ts";

const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";
const HANDOFF = "0190f5b4-0000-7000-8000-0000000000aa";
const SECRET = "fos-test-secret-Rt5";
const STATE = {
  site: "naver.com",
  siteName: "네이버",
  step: "CODE",
  fields: ["code"],
  notice: null,
  tab: "ABC123",
};

type Forwarded = { path: string; body: string };

/** 실제 로그인 라우트를 실행한다. Control Plane 호출만 바꾸고 넘긴 경로와 본문을 `forwarded` 에 남긴다. */
async function route(answer: Response, forwarded: Forwarded[]) {
  const webRequire = createRequire(new URL("../../package.json", import.meta.url));
  const dependencies: Record<string, unknown> = {};
  async function load(relative: string) {
    const source = await readFile(new URL(relative, import.meta.url), "utf8");
    const compiled = ts.transpileModule(source, {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
    }).outputText;
    const module = { exports: {} };
    vm.runInNewContext(compiled, {
      module,
      exports: module.exports,
      require: (name: string) => dependencies[name] ?? webRequire(name),
      URL,
      ReadableStream,
      Response,
      Uint8Array,
    });
    return module.exports as Record<string, unknown>;
  }
  dependencies["@/lib/api-response"] = await load("../../src/lib/api-response.ts");
  dependencies["@/lib/same-origin"] = await load("../../src/lib/same-origin.ts");
  Object.assign(dependencies, {
    "@/lib/control-plane": {
      forwardControlPlane: async (
        path: string,
        init: { body: ReadableStream<Uint8Array> },
      ) => {
        forwarded.push({ path, body: await new Response(init.body).text() });
        return { ok: true, response: answer };
      },
      callControlPlane: async () => ({ ok: true, status: 200, data: STATE }),
    },
    "@/lib/connector-action-route": {
      isActionId: (value: string) => /^[0-9a-f-]{36}$/.test(value),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/handoff-login": handoffLogin,
  });
  return (await load(
    "../../src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/route.ts",
  )) as {
    POST: (request: Request, context: unknown) => Promise<Response>;
  };
}

const context = {
  params: Promise.resolve({ conversationId: CONVERSATION, handoffId: HANDOFF }),
};

function post(body: string, headers: Record<string, string> = {}) {
  return new Request("http://localhost/api/login", {
    method: "POST",
    headers: { host: "localhost", origin: "http://localhost", ...headers },
    body,
  });
}

test("로그인 라우트는 본문을 해석하지 않고 바이트 그대로 넘기며 계약 안의 상태만 돌려준다", async (t) => {
  const logs = [
    t.mock.method(console, "log", () => {}),
    t.mock.method(console, "warn", () => {}),
    t.mock.method(console, "error", () => {}),
  ];
  const forwarded: Forwarded[] = [];
  const body = `{"username":"fos-test-user","password":"${SECRET}"}`;
  const { POST } = await route(Response.json(STATE), forwarded);

  const response = await POST(post(body), context);

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), STATE);
  assert.deepEqual(forwarded, [
    { path: `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login`, body },
  ]);
  for (const log of logs)
    assert.ok(!JSON.stringify(log.mock.calls.map((call) => call.arguments)).includes(SECRET));
});

test("로그인 라우트는 다른 출처와 상한을 넘는 본문을 Control Plane 에 넘기지 않는다", async () => {
  const forwarded: Forwarded[] = [];
  const { POST } = await route(Response.json(STATE), forwarded);

  const cross = await POST(post("{}", { origin: "https://evil.example" }), context);
  const large = await POST(
    post(`{"password":"${SECRET}${"x".repeat(handoffLogin.LOGIN_BODY_LIMIT)}"}`),
    context,
  );

  assert.equal(cross.status, 403);
  assert.equal(large.status, 400);
  assert.ok(!(await large.text()).includes(SECRET));
  assert.deepEqual(forwarded, []);
});

test("로그인 라우트는 Control Plane 의 오류 코드를 정해 둔 문구로 바꾸고 틀린 모양의 답은 502 다", async () => {
  const busy = await (
    await route(Response.json({ code: "BROWSER_LOGIN_BUSY", message: "raw" }, { status: 409 }), [])
  ).POST(post(`{"password":"${SECRET}"}`), context);
  assert.equal(busy.status, 409);
  assert.deepEqual(await busy.json(), {
    code: "BROWSER_LOGIN_BUSY",
    message: handoffLogin.loginErrorMessage("BROWSER_LOGIN_BUSY"),
  });

  const broken = await (await route(Response.json({ step: "PASSWORD" }), [])).POST(
    post(`{"password":"${SECRET}"}`),
    context,
  );
  assert.equal(broken.status, 502);
});
