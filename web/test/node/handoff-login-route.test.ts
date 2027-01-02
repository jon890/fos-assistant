import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as handoffLogin from "../../src/lib/handoff-login.ts";
import * as conversationId from "../../src/lib/conversation-id.ts";
import { contractCalls } from "./contract-call.ts";

const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";
const HANDOFF = "0190f5b4-0000-7000-8000-0000000000aa";
const SECRET = "fos-test-secret-Rt5";
const STATE = {
  site: "naver.com",
  siteName: "네이버",
  step: "CODE",
  fields: ["code"],
  notice: null,
  unpressed: null,
  unpressedReason: null,
  hint: null,
  refusedReason: null,
  refusedSite: null,
  tab: "ABC123",
  approval: null,
  providers: [],
  provider: null,
  method: null,
  screen: "secondary",
  codeRequests: [],
  question: null,
  captcha: null,
  consent: null,
  accounts: [],
  working: null,
  siteMessage: null,
  saved: null,
  savesLogin: false,
  humanMethod: null,
  humanTitle: null,
  choices: [],
};

type Forwarded = { path: string; body: string };

/**
 * 실제 로그인 라우트를 실행한다. Control Plane 호출만 바꾸고 넘긴 경로와 본문을 `forwarded` 에 남긴다. `file` 은 로그인 경로 아래 라우트 파일이다.
 */
async function route(
  answer: Response,
  forwarded: Forwarded[],
  file = "route.ts",
  result: Record<string, unknown> = { ok: true, status: 200, data: STATE },
) {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {};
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
      exports: module.exports,
      require: (name: string) => dependencies[name] ?? webRequire(name),
      URL,
      ReadableStream,
      Response,
      Uint8Array,
    });
    return module.exports as Record<string, unknown>;
  }
  dependencies["@/lib/api-response"] = await load(
    "../../src/lib/api-response.ts",
  );
  dependencies["@/lib/same-origin"] = await load(
    "../../src/lib/same-origin.ts",
  );
  dependencies["./api-response.ts"] = dependencies["@/lib/api-response"];
  dependencies["./handoff-login.ts"] = handoffLogin;
  dependencies["@/lib/handoff-login-route"] = await load(
    "../../src/lib/handoff-login-route.ts",
  );
  Object.assign(dependencies, {
    "@/lib/control-plane": {
      forwardControlPlane: async (
        path: string,
        init: { body: ReadableStream<Uint8Array> },
      ) => {
        forwarded.push({ path, body: await new Response(init.body).text() });
        return { ok: true, response: answer };
      },
      ...contractCalls(
        async (path: string, init?: { method?: string; body?: unknown }) => {
          // 본문이 있으면 넘긴 JSON 을, 없으면 메서드를 남긴다
          forwarded.push({
            path,
            body:
              init?.body === undefined
                ? (init?.method ?? "GET")
                : JSON.stringify(init.body),
          });
          return result;
        },
      ),
    },
    "@/lib/connector-action-route": {
      isActionId: (value: string) => /^[0-9a-f-]{36}$/.test(value),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/handoff-login": handoffLogin,
  });
  return (await load(
    `../../src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/${file}`,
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
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login`,
      body,
    },
  ]);
  for (const log of logs)
    assert.ok(
      !JSON.stringify(log.mock.calls.map((call) => call.arguments)).includes(
        SECRET,
      ),
    );
});

test("로그인 라우트는 다른 출처와 상한을 넘는 본문을 Control Plane 에 넘기지 않는다", async () => {
  const forwarded: Forwarded[] = [];
  const { POST } = await route(Response.json(STATE), forwarded);

  const cross = await POST(
    post("{}", { origin: "https://evil.example" }),
    context,
  );
  const large = await POST(
    post(
      `{"password":"${SECRET}${"x".repeat(handoffLogin.LOGIN_BODY_LIMIT)}"}`,
    ),
    context,
  );

  assert.equal(cross.status, 403);
  assert.equal(large.status, 400);
  assert.ok(!(await large.text()).includes(SECRET));
  assert.deepEqual(forwarded, []);
});

test("로그인 라우트는 Control Plane 의 오류 코드를 정해 둔 문구로 바꾸고 틀린 모양의 답은 502 다", async () => {
  const busy = await (
    await route(
      Response.json(
        { code: "BROWSER_LOGIN_BUSY", message: "raw" },
        { status: 409 },
      ),
      [],
    )
  ).POST(post(`{"password":"${SECRET}"}`), context);
  assert.equal(busy.status, 409);
  assert.deepEqual(await busy.json(), {
    code: "BROWSER_LOGIN_BUSY",
    message: handoffLogin.loginErrorMessage("BROWSER_LOGIN_BUSY"),
  });

  const notDone = await (
    await route(
      Response.json(
        { code: "BROWSER_LOGIN_NOT_DONE", message: "raw" },
        { status: 409 },
      ),
      [],
    )
  ).POST(post(`{"password":"${SECRET}"}`), context);
  assert.equal(
    notDone.status,
    409,
    "끝나지 않았다는 거절을 502 로 바꾸지 않는다",
  );
  assert.deepEqual(await notDone.json(), {
    code: "BROWSER_LOGIN_NOT_DONE",
    message: handoffLogin.loginErrorMessage("BROWSER_LOGIN_NOT_DONE"),
  });

  const broken = await (
    await route(Response.json({ step: "PASSWORD" }), [])
  ).POST(post(`{"password":"${SECRET}"}`), context);
  assert.equal(broken.status, 502);
});

test("화면 열기와 마치기 라우트는 정해 둔 동작만 본문 없이 넘기고 다른 출처는 막는다", async () => {
  const forwarded: Forwarded[] = [];
  const { POST } = await route(
    Response.json(STATE),
    forwarded,
    "[step]/route.ts",
  );
  const at = (step: string) => ({
    params: Promise.resolve({
      conversationId: CONVERSATION,
      handoffId: HANDOFF,
      step,
    }),
  });

  const screen = await POST(post(""), at("screen"));
  const done = await POST(post(""), at("done"));
  const unknown = await POST(post(""), at("fill"));
  const cross = await POST(
    post("", { origin: "https://evil.example" }),
    at("screen"),
  );

  assert.equal(screen.status, 200);
  assert.deepEqual(await screen.json(), STATE);
  assert.equal(done.status, 200);
  assert.equal(unknown.status, 400);
  assert.equal(cross.status, 403);
  const base = `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login`;
  assert.deepEqual(forwarded, [
    { path: `${base}/screen`, body: "POST" },
    { path: `${base}/done`, body: "POST" },
  ]);
});

test("승인 카드 단추 라우트는 정한 모양의 번호 하나만 다시 만들어 넘기고, 다시 요청은 본문 없이 넘긴다", async () => {
  const forwarded: Forwarded[] = [];
  const { POST } = await route(
    Response.json(STATE),
    forwarded,
    "[step]/route.ts",
  );
  const at = (step: string) => ({
    params: Promise.resolve({
      conversationId: CONVERSATION,
      handoffId: HANDOFF,
      step,
    }),
  });
  const id = "0123456789abcdef0123456789abcdef";

  const action = await POST(
    post(JSON.stringify({ action: id, extra: SECRET })),
    at("action"),
  );
  const retry = await POST(post(""), at("retry"));
  const rejected = await Promise.all(
    [
      JSON.stringify({ action: "ABCDEF0123" }),
      JSON.stringify({ action: id.slice(0, 4) }),
      JSON.stringify({}),
      "not json",
      "",
      JSON.stringify({
        action: id,
        pad: "x".repeat(handoffLogin.LOGIN_ACTION_BODY_LIMIT),
      }),
    ].map((body) => POST(post(body), at("action"))),
  );
  const cross = await POST(
    post(JSON.stringify({ action: id }), { origin: "https://evil.example" }),
    at("action"),
  );

  assert.equal(action.status, 200);
  assert.equal(retry.status, 200);
  assert.deepEqual(
    rejected.map((response) => response.status),
    [400, 400, 400, 400, 400, 400],
  );
  assert.equal(cross.status, 403);
  const base = `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login`;
  assert.deepEqual(forwarded, [
    { path: `${base}/action`, body: JSON.stringify({ action: id }) },
    { path: `${base}/retry`, body: "POST" },
  ]);
});

test("간편 로그인 라우트는 고른 선택지의 번호만 다시 만들어 넘기고 모양이 틀리면 넘기지 않는다", async () => {
  const forwarded: Forwarded[] = [];
  const { POST } = await route(
    Response.json(STATE),
    forwarded,
    "[step]/route.ts",
  );
  const at = (step: string) => ({
    params: Promise.resolve({
      conversationId: CONVERSATION,
      handoffId: HANDOFF,
      step,
    }),
  });

  const chosen = await POST(
    post(
      JSON.stringify({
        id: "0123456789abcdef",
        name: "모모",
        label: "모모로 로그인",
        extra: SECRET,
      }),
    ),
    at("method"),
  );
  const rejected = await Promise.all(
    [
      JSON.stringify({ name: "모모", label: "모모로 로그인" }),
      JSON.stringify({ id: "MOMO" }),
      JSON.stringify({ id: 1234567890 }),
      JSON.stringify({ action: "0123456789abcdef" }),
      "not json",
      "",
    ].map((body) => POST(post(body), at("method"))),
  );

  assert.equal(chosen.status, 200);
  assert.deepEqual(
    rejected.map((response) => response.status),
    [400, 400, 400, 400, 400, 400],
  );
  const base = `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login`;
  assert.deepEqual(forwarded, [
    {
      path: `${base}/method`,
      body: JSON.stringify({ id: "0123456789abcdef" }),
    },
  ]);
});

test("간편 로그인 다시 요청 라우트는 확인된 실패 까닭을 보존하고, 없거나 모르는 까닭은 null 로 돌려준다", async () => {
  const { unpressedReason: _omitted, ...base } = {
    ...STATE,
    unpressed: "모모",
    screen: "primary",
  };
  const at = {
    params: Promise.resolve({
      conversationId: CONVERSATION,
      handoffId: HANDOFF,
      step: "retry",
    }),
  };
  for (const [data, reason] of [
    [{ ...base, unpressedReason: "PRESS_UNCONFIRMED" }, "PRESS_UNCONFIRMED"],
    [base, null],
    [{ ...base, unpressedReason: "UNKNOWN" }, null],
  ] as const) {
    const forwarded: Forwarded[] = [];
    const { POST } = await route(
      Response.json(data),
      forwarded,
      "[step]/route.ts",
      { ok: true, status: 200, data },
    );
    const response = await POST(post(""), at);

    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), {
      ...base,
      unpressedReason: reason,
    });
    assert.deepEqual(forwarded, [
      {
        path: `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login/retry`,
        body: "POST",
      },
    ]);
  }
});

test("다시 열기 라우트는 본문 없이 넘기고 204 로 답하며, 다른 출처와 틀린 번호는 넘기지 않는다", async () => {
  const forwarded: Forwarded[] = [];
  const { POST } = await route(
    Response.json({}),
    forwarded,
    "reopen/route.ts",
    { ok: true, status: 204, data: null },
  );

  const opened = await POST(post(`{"password":"${SECRET}"}`), context);
  const cross = await POST(
    post("", { origin: "https://evil.example" }),
    context,
  );
  const wrong = await POST(post(""), {
    params: Promise.resolve({
      conversationId: CONVERSATION,
      handoffId: "../x",
    }),
  });

  assert.equal(opened.status, 204);
  assert.equal(cross.status, 403);
  assert.equal(wrong.status, 400);
  assert.deepEqual(forwarded, [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${HANDOFF}/login/reopen`,
      body: "POST",
    },
  ]);
});

test("다시 열기 라우트는 다시 열 수 없다는 거절과 없는 카드의 코드를 그대로 돌려준다", async () => {
  for (const [code, status] of [
    ["BROWSER_LOGIN_NOT_REOPENABLE", 409],
    ["CONVERSATION_NOT_FOUND", 404],
  ] as const) {
    const { POST } = await route(Response.json({}), [], "reopen/route.ts", {
      ok: false,
      status,
      code,
      message: "raw",
    });
    const response = await POST(post(""), context);

    assert.equal(response.status, status);
    assert.equal((await response.json()).code, code);
  }
});
