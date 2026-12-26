import assert from "node:assert/strict";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import * as savedAccounts from "../../src/lib/saved-accounts.ts";
import { compileRoute } from "./compile-route.ts";

const HOST = "assistant.example.test";
const URL_BASE = `https://${HOST}/api/me/accounts`;
const ID = "0a1b2c3d";
const NUMBER = "110000004821";

type Handler = (
  request: Request,
  context: { params: Promise<{ id: string }> },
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
    "./handoff-login.ts": {},
    "@/lib/control-plane": {
      callContract: async (
        method: string,
        template: string,
        options?: { params?: { id: string } },
      ) => {
        const path = template.replace("{id}", options?.params?.id ?? "");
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
  const base = "../../src/app/api/me/accounts/";
  return {
    calls,
    printed,
    identity: await load("../../src/app/api/me/identity/route.ts"),
    list: await load(`${base}route.ts`),
    one: await load(`${base}[id]/route.ts`),
    number: await load(`${base}[id]/number/route.ts`),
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
