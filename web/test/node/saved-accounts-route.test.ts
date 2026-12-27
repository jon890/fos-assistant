import assert from "node:assert/strict";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import * as conversationId from "../../src/lib/conversation-id.ts";
import * as savedAccounts from "../../src/lib/saved-accounts.ts";
import { compileRoute } from "./compile-route.ts";

const HOST = "assistant.example.test";
const URL_BASE = `https://${HOST}/api/me/accounts`;
const ID = "0a1b2c3d";
const NUMBER = "110000004821";

type Handler = (
  request: Request,
  context: { params: Promise<Record<string, string>> },
) => Promise<Response>;
type Call = { method: string; path: string; body?: string };

/** 실제 라우트를 실행한다. Control Plane 호출만 바꾸고, 부른 것과 콘솔에 쓴 것을 모은다. */
async function loadRoutes(answer?: () => Response) {
  const calls: Call[] = [];
  const printed: unknown[] = [];
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const print = (...values: unknown[]) => void printed.push(values);
  const dependencies: Record<string, unknown> = {
    "@/lib/saved-accounts": savedAccounts,
    "@/lib/conversation-id": conversationId,
    "./handoff-login.ts": {},
    "@/lib/control-plane": {
      callContract: async (
        method: string,
        template: string,
        options?: { params?: Record<string, string> },
      ) => {
        const path = template.replace(
          /\{(\w+)\}/g,
          (_, name: string) => options?.params?.[name] ?? "",
        );
        calls.push({ method, path });
        return { ok: true, status: 200, data: { number: NUMBER } };
      },
      forwardControlPlane: async (
        path: string,
        init: { method: string; body: ReadableStream<Uint8Array> },
      ) => {
        const body = await new Response(init.body).text();
        calls.push({ method: init.method, path, body });
        if (!answer) throw new Error(`끊김 ${body}`);
        return { ok: true, response: answer() };
      },
    },
  };
  async function load(relative: string) {
    const module = { exports: {} };
    vm.runInNewContext(await compileRoute(new URL(relative, import.meta.url)), {
      module,
      exports: module.exports,
      URL,
      Response,
      ReadableStream,
      Uint8Array,
      console: { log: print, warn: print, error: print, info: print },
      require: (name: string) => dependencies[name] ?? webRequire(name),
    });
    return module.exports as Record<string, Handler>;
  }
  const lib = "../../src/lib/";
  dependencies["@/lib/api-response"] = await load(`${lib}api-response.ts`);
  dependencies["./api-response.ts"] = dependencies["@/lib/api-response"];
  dependencies["@/lib/same-origin"] = await load(`${lib}same-origin.ts`);
  dependencies["@/lib/handoff-login-route"] = await load(
    `${lib}handoff-login-route.ts`,
  );
  dependencies["@/lib/my-identity"] = { IDENTITY_BODY_LIMIT: 8 * 1024 };
  dependencies["@/lib/forward-secret-body"] = await load(
    `${lib}forward-secret-body.ts`,
  );
  dependencies["@/lib/saved-accounts-route"] = await load(
    `${lib}saved-accounts-route.ts`,
  );
  dependencies["@/lib/account-card-route"] = await load(
    `${lib}account-card-route.ts`,
  );
  const base = "../../src/app/api/me/accounts/";
  const cards =
    "../../src/app/api/chat/conversations/[conversationId]/account-cards/";
  return {
    calls,
    printed,
    identity: await load("../../src/app/api/me/identity/route.ts"),
    list: await load(`${base}route.ts`),
    one: await load(`${base}[id]/route.ts`),
    number: await load(`${base}[id]/number/route.ts`),
    cards: await load(`${cards}route.ts`),
    confirm: await load(`${cards}[cardId]/confirm/route.ts`),
    close: await load(`${cards}[cardId]/close/route.ts`),
    cardNumber: await load(`${cards}[cardId]/number/route.ts`),
  };
}

const context = (id = ID) => ({ params: Promise.resolve({ id }) });

function request(method: string, body?: string, origin = `https://${HOST}`) {
  return new Request(URL_BASE, {
    method,
    headers: { host: HOST, origin },
    body,
  });
}

test("저장한 계좌의 모든 라우트는 다른 사이트의 요청을 Control Plane 에 넘기지 않고 막는다", async () => {
  const routes = await loadRoutes();
  const handlers: [Handler, string][] = [
    [routes.list.GET, "GET"],
    [routes.list.POST, "POST"],
    [routes.list.DELETE, "DELETE"],
    [routes.one.PATCH, "PATCH"],
    [routes.one.DELETE, "DELETE"],
    [routes.number.POST, "POST"],
  ];
  for (const [handler, method] of handlers) {
    const response = await handler(
      request(method, undefined, "https://evil.example.test"),
      context(),
    );
    assert.equal(response.status, 403, method);
  }
  assert.deepEqual(routes.calls, []);
});

test("더하기와 고치기는 받은 본문을 그대로 넘기고 서버의 까닭을 옮긴다", async () => {
  const routes = await loadRoutes(() =>
    Response.json(
      { code: "SAVED_ACCOUNT_LIMIT", message: "하나를 지워 주세요." },
      { status: 409 },
    ),
  );
  const body = JSON.stringify({ number: NUMBER });
  const added = await routes.list.POST(request("POST", body), context());
  assert.equal(added.status, 409);
  assert.deepEqual(await added.json(), {
    code: "SAVED_ACCOUNT_LIMIT",
    message: "하나를 지워 주세요.",
  });
  await routes.one.PATCH(request("PATCH", body), context());
  assert.deepEqual(routes.calls, [
    { method: "POST", path: "/api/v1/me/accounts", body },
    { method: "PATCH", path: `/api/v1/me/accounts/${ID}`, body },
  ]);
});

test("넘기다 끊기거나 본문이 상한을 넘어도 번호를 응답과 콘솔에 남기지 않는다", async () => {
  const routes = await loadRoutes();
  const body = JSON.stringify({ number: NUMBER });
  const broken = await routes.list.POST(request("POST", body), context());
  assert.equal(broken.status, 502);
  assert.doesNotMatch(await broken.text(), new RegExp(NUMBER));
  const large = await routes.list.POST(
    request("POST", NUMBER.repeat(400)),
    context(),
  );
  assert.equal(large.status, 400);
  assert.doesNotMatch(await large.text(), new RegExp(NUMBER));
  assert.equal(routes.calls.length, 1);
  assert.deepEqual(routes.printed, []);
});

test("번호 응답은 저장하지 말라고 알리고, 모양이 틀린 id 는 없는 계좌와 같은 답이다", async () => {
  const routes = await loadRoutes();
  const shown = await routes.number.POST(request("POST"), context());
  assert.equal(shown.headers.get("cache-control"), "no-store");
  assert.deepEqual(await shown.json(), { number: NUMBER });
  for (const handler of [
    routes.number.POST,
    routes.one.PATCH,
    routes.one.DELETE,
  ]) {
    const response = await handler(request("POST"), context(".."));
    assert.equal(response.status, 404);
    assert.equal((await response.json()).code, "SAVED_ACCOUNT_NOT_FOUND");
  }
  assert.deepEqual(routes.calls, [
    { method: "post", path: `/api/v1/me/accounts/${ID}/number` },
  ]);
});

test("본인 정보 고치기는 함께 쓰는 도우미를 거쳐도 서버의 코드만 옮기고 글은 정한 것만 쓴다", async () => {
  const message = "본인 정보를 저장하지 못했습니다";
  const cases: [Response, number, string][] = [
    [
      Response.json(
        { code: "MEMORY_ENCRYPTION_UNAVAILABLE", message: "서버의 글" },
        { status: 409 },
      ),
      409,
      "MEMORY_ENCRYPTION_UNAVAILABLE",
    ],
    [
      Response.json({ code: "OTHER", message: "서버의 글" }, { status: 400 }),
      400,
      "VALIDATION_FAILED",
    ],
    [new Response("<html>", { status: 503 }), 503, "INTERNAL_ERROR"],
    [new Response("<html>"), 502, "INTERNAL_ERROR"],
  ];
  for (const [answer, status, code] of cases) {
    const routes = await loadRoutes(() => answer);
    const response = await routes.identity.PATCH(
      request("PATCH", '{"name":"김합성"}'),
      context(),
    );
    assert.equal(response.status, status);
    assert.deepEqual(await response.json(), { code, message });
  }
  const routes = await loadRoutes(() => Response.json({ name: "김합성" }));
  const large = await routes.identity.PATCH(
    request("PATCH", "a".repeat(8 * 1024 + 1)),
    context(),
  );
  assert.equal(large.status, 400);
  assert.deepEqual(routes.calls, []);
  const saved = await routes.identity.PATCH(
    request("PATCH", '{"name":"김합성"}'),
    context(),
  );
  assert.deepEqual(await saved.json(), { name: "김합성" });
});

const CONVERSATION = "11111111-1111-4111-8111-111111111111";
const CARD = "33333333-3333-4333-8333-333333333333";
const CARDS = `/api/v1/chat/conversations/${CONVERSATION}/account-cards`;
const cardContext = (cardId = CARD, conversationId = CONVERSATION) => ({
  params: Promise.resolve({ conversationId, cardId }),
});
/** 번호 넣기 카드의 답이다. 본문이 있다는 것은 `content-type` 이 알린다 */
const typed = (body: string) =>
  new Request(URL_BASE, {
    method: "POST",
    headers: {
      host: HOST,
      origin: `https://${HOST}`,
      "content-type": "application/json",
    },
    body,
  });

test("대화 카드의 모든 라우트는 다른 사이트의 요청과 모양이 틀린 번호를 Control Plane 에 넘기지 않는다", async () => {
  const routes = await loadRoutes();
  const answers = [
    routes.confirm.POST,
    routes.close.POST,
    routes.cardNumber.POST,
  ];
  for (const [handler, method] of [
    [routes.cards.GET, "GET"],
    ...answers.map((handler) => [handler, "POST"] as const),
  ] as [Handler, string][]) {
    const evil = request(method, undefined, "https://evil.example.test");
    assert.equal((await handler(evil, cardContext())).status, 403);
    const wrong = await handler(request(method), cardContext(CARD, ".."));
    assert.equal(wrong.status, 404);
  }
  for (const handler of answers) {
    const response = await handler(typed(NUMBER), cardContext(".."));
    assert.equal(response.status, 404);
    assert.equal((await response.json()).code, "CONNECTOR_ACTION_NOT_FOUND");
  }
  assert.deepEqual(routes.calls, []);
});

test("대화 카드의 답은 번호 넣기만 받은 본문을 그대로 넘기고, 응답은 저장하지 말라고 알린다", async () => {
  const routes = await loadRoutes(() =>
    Response.json(
      { code: "SAVED_ACCOUNT_LIMIT", message: "" },
      { status: 409 },
    ),
  );
  await routes.cards.GET(request("GET"), cardContext());
  await routes.confirm.POST(request("POST"), cardContext());
  await routes.close.POST(request("POST"), cardContext());
  const shown = await routes.cardNumber.POST(request("POST"), cardContext());
  assert.equal(shown.headers.get("cache-control"), "no-store");
  assert.deepEqual(await shown.json(), { number: NUMBER });
  const body = JSON.stringify({ number: NUMBER });
  const refused = await routes.confirm.POST(typed(body), cardContext());
  assert.equal(refused.status, 409);
  assert.equal((await refused.json()).code, "SAVED_ACCOUNT_LIMIT");
  assert.deepEqual(routes.calls, [
    { method: "get", path: CARDS },
    { method: "post", path: `${CARDS}/${CARD}/confirm` },
    { method: "post", path: `${CARDS}/${CARD}/close` },
    { method: "post", path: `${CARDS}/${CARD}/number` },
    { method: "POST", path: `${CARDS}/${CARD}/confirm`, body },
  ]);
});

test("카드의 번호를 넘기다 끊기거나 본문이 상한을 넘어도 응답과 콘솔에 번호가 없다", async () => {
  const routes = await loadRoutes();
  for (const [body, status] of [
    [JSON.stringify({ number: NUMBER }), 502],
    [NUMBER.repeat(400), 400],
  ] as const) {
    const response = await routes.confirm.POST(typed(body), cardContext());
    assert.equal(response.status, status);
    assert.doesNotMatch(await response.text(), new RegExp(NUMBER));
  }
  assert.deepEqual(routes.printed, []);
});
