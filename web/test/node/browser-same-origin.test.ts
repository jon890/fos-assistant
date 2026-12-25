import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import { ACTION_ID_PATTERN } from "../../src/lib/connector-action.ts";

const HOST = "assistant.example.test";
const CARD = "0190f5b4-0000-7000-8000-0000000000ab";
const INPUT_URL = `https://${HOST}/api/browser/screen/input`;

type Handler = (request: Request) => Promise<Response>;
type SiteHandler = (
  request: Request,
  context: { params: Promise<{ site: string }> },
) => Promise<Response>;
type AdminHandler = (
  request: Request,
  context: { params: Promise<{ id: string }> },
) => Promise<Response>;

/** 실제 라우트와 출처 판정을 실행한다. 세션과 Control Plane 호출만 바꾸고 불린 경로를 모은다. */
async function loadRoutes() {
  const calls: string[] = [];
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/auth": { auth: async () => ({ user: { email: "user@example.test" } }) },
    "@/lib/control-plane": {
      callContract: async (_method: string, path: string) => {
        calls.push(path);
        return { ok: true, status: 204, data: null };
      },
      callControlPlane: async (path: string) => {
        calls.push(path);
        return { ok: true, status: 204, data: null };
      },
      forwardControlPlane: async (path: string) => {
        calls.push(path);
        return { ok: true, response: new Response(null, { status: 204 }) };
      },
      requestControlPlane: async (path: string) => {
        calls.push(path);
        return {
          ok: true,
          response: new Response("data: {}\n\n", { status: 200 }),
        };
      },
    },
    "@/lib/connector-action-route": {
      isActionId: (value: string) => ACTION_ID_PATTERN.test(value),
    },
    "@/lib/control-plane-result": {
      readControlPlaneResult: (status: number) => ({ ok: true, status }),
    },
  };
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
      URL,
      URLSearchParams,
      Blob,
      Response,
      require: (name: string) => dependencies[name] ?? webRequire(name),
    });
    return module.exports as Record<string, Handler>;
  }
  dependencies["@/lib/api-response"] = await load(
    "../../src/lib/api-response.ts",
  );
  dependencies["@/lib/json-body"] = await load("../../src/lib/json-body.ts");
  dependencies["@/lib/same-origin"] = await load(
    "../../src/lib/same-origin.ts",
  );
  dependencies["@/lib/my-identity"] = { IDENTITY_BODY_LIMIT: 8 * 1024 };
  dependencies["./api-response.ts"] = dependencies["@/lib/api-response"];
  dependencies["./handoff-login.ts"] = {};
  dependencies["@/lib/handoff-login-route"] = await load(
    "../../src/lib/handoff-login-route.ts",
  );
  const base = "../../src/app/api/browser/";
  return {
    calls,
    sameOrigin: dependencies["@/lib/same-origin"] as unknown as {
      isSameOrigin: (request: Request) => boolean;
    },
    browser: await load(`${base}route.ts`),
    screen: await load(`${base}screen/route.ts`),
    input: await load(`${base}screen/input/route.ts`),
    giveBack: await load(`${base}give-back/route.ts`),
    savedLogin: await load(`${base}saved-logins/[site]/route.ts`),
    identity: await load("../../src/app/api/me/identity/route.ts"),
    identityEnabled: await load(
      "../../src/app/api/me/identity/enabled/route.ts",
    ),
    adminDelete: await load("../../src/app/api/admin/browsers/[id]/route.ts"),
    adminStop: await load(
      "../../src/app/api/admin/browsers/[id]/stop/route.ts",
    ),
  };
}

function inputRequest(headers: Record<string, string>): Request {
  return new Request(INPUT_URL, {
    method: "POST",
    headers: { host: HOST, "content-type": "application/json", ...headers },
    body: JSON.stringify({ type: "text", text: "비밀" }),
  });
}

test("같은 출처의 입력은 Control Plane 으로 넘긴다", async () => {
  const routes = await loadRoutes();
  const response = await routes.input.POST(
    inputRequest({ origin: `https://${HOST}` }),
  );
  assert.equal(response.status, 204);
  assert.deepEqual(routes.calls, ["/api/v1/browser/screen/input"]);
});

test("다른 출처의 입력은 Control Plane 을 부르지 않고 403 이다", async () => {
  const routes = await loadRoutes();
  for (const origin of ["https://evil.example.test", "null", "not a url"]) {
    const response = await routes.input.POST(inputRequest({ origin }));
    assert.equal(response.status, 403, origin);
    assert.equal((await response.json()).code, "FORBIDDEN");
  }
  assert.deepEqual(routes.calls, []);
});

test("Origin 이 없으면 넘기되 Sec-Fetch-Site 가 다른 사이트를 알리면 막는다", async () => {
  const routes = await loadRoutes();
  assert.equal((await routes.input.POST(inputRequest({}))).status, 204);
  assert.equal(
    (await routes.input.POST(inputRequest({ "sec-fetch-site": "same-origin" })))
      .status,
    204,
  );
  for (const site of ["cross-site", "same-site"]) {
    const response = await routes.input.POST(
      inputRequest({ "sec-fetch-site": site }),
    );
    assert.equal(response.status, 403, site);
  }
  assert.equal(routes.calls.length, 2);
});

test("Origin 은 x-forwarded-host 나 Host 중 하나와 맞으면 된다", async () => {
  const { sameOrigin } = await loadRoutes();
  const request = (headers: Record<string, string>) =>
    new Request("http://internal/api/browser", {
      method: "POST",
      headers,
    });
  assert.equal(
    sameOrigin.isSameOrigin(
      request({
        host: "internal",
        "x-forwarded-host": HOST,
        origin: `https://${HOST}`,
      }),
    ),
    true,
  );
  assert.equal(
    sameOrigin.isSameOrigin(
      request({ host: HOST, "x-forwarded-host": "other.example.test" }),
    ),
    true,
    "Origin 이 없으면 host 를 비교하지 않는다",
  );
  assert.equal(
    sameOrigin.isSameOrigin(
      request({
        host: HOST,
        "x-forwarded-host": "other.example.test",
        origin: `https://${HOST}`,
      }),
    ),
    true,
    "Next.js 의 Server Action 처럼 Host 가 맞아도 통과한다",
  );
  assert.equal(
    sameOrigin.isSameOrigin(
      request({
        host: "internal",
        "x-forwarded-host": "other.example.test",
        origin: `https://${HOST}`,
      }),
    ),
    false,
  );
});

test("상태를 바꾸는 브라우저 라우트는 모두 다른 출처를 막는다", async () => {
  const routes = await loadRoutes();
  const cross = (method: string, url: string) =>
    new Request(url, {
      method,
      headers: { host: HOST, origin: "https://evil.example.test" },
    });
  const params = { params: Promise.resolve({ id: "1" }) };
  const siteParams = { params: Promise.resolve({ site: "naver.com" }) };
  const adminUrl = `https://${HOST}/api/admin/browsers/1`;
  const handlers: [Handler, Request][] = [
    [
      (request) =>
        (routes.adminDelete.DELETE as unknown as AdminHandler)(request, params),
      cross("DELETE", adminUrl),
    ],
    [
      (request) =>
        (routes.adminStop.POST as unknown as AdminHandler)(request, params),
      cross("POST", `${adminUrl}/stop`),
    ],
    [
      routes.screen.GET,
      new Request(`https://${HOST}/api/browser/screen`, {
        headers: { host: HOST, origin: "https://evil.example.test" },
      }),
    ],
    [
      (request) =>
        (routes.savedLogin.PATCH as unknown as SiteHandler)(
          request,
          siteParams,
        ),
      cross("PATCH", `https://${HOST}/api/browser/saved-logins/naver.com`),
    ],
    [
      (request) =>
        (routes.savedLogin.DELETE as unknown as SiteHandler)(
          request,
          siteParams,
        ),
      cross("DELETE", `https://${HOST}/api/browser/saved-logins/naver.com`),
    ],
    [routes.identity.GET, cross("GET", `https://${HOST}/api/me/identity`)],
    [routes.identity.PATCH, cross("PATCH", `https://${HOST}/api/me/identity`)],
    [
      routes.identity.DELETE,
      cross("DELETE", `https://${HOST}/api/me/identity`),
    ],
    [
      routes.identityEnabled.PUT,
      cross("PUT", `https://${HOST}/api/me/identity/enabled`),
    ],
    [routes.browser.DELETE, cross("DELETE", `https://${HOST}/api/browser`)],
    [
      routes.screen.GET,
      new Request(`https://${HOST}/api/browser/screen`, {
        headers: { host: HOST, "sec-fetch-site": "cross-site" },
      }),
    ],
  ];
  for (const [handler, request] of handlers) {
    assert.equal((await handler(request)).status, 403, request.url);
  }
  assert.deepEqual(routes.calls, []);

  const same = await routes.browser.DELETE(
    new Request(`https://${HOST}/api/browser`, {
      method: "DELETE",
      headers: { host: HOST, origin: `https://${HOST}` },
    }),
  );
  assert.equal(same.status, 204);
  assert.deepEqual(routes.calls, ["/api/v1/browser"]);
});

test("같은 출처에서 연 화면 GET 은 Origin 없이도 Control Plane 으로 간다", async () => {
  const routes = await loadRoutes();
  const response = await routes.screen.GET(
    new Request(`https://${HOST}/api/browser/screen`, {
      headers: { host: HOST, "sec-fetch-site": "same-origin" },
    }),
  );
  assert.equal(response.status, 200);
  assert.deepEqual(routes.calls, ["/api/v1/browser/screen"]);
});

test("화면 열기와 입력은 카드 번호를 그대로 넘기고 모양이 틀린 번호는 400 이다", async () => {
  const routes = await loadRoutes();
  const open = (query: string) =>
    routes.screen.GET(
      new Request(`https://${HOST}/api/browser/screen${query}`, {
        headers: { host: HOST },
      }),
    );
  const type = (query: string) =>
    routes.input.POST(
      new Request(`${INPUT_URL}${query}`, {
        method: "POST",
        headers: { host: HOST },
        body: "{}",
      }),
    );

  for (const query of ["?handoffId=", "?handoffId=../admin"]) {
    assert.equal((await open(query)).status, 400, query);
    assert.equal((await type(query)).status, 400, query);
  }
  assert.deepEqual(routes.calls, []);

  assert.equal((await open(`?handoffId=${CARD}`)).status, 200);
  assert.equal((await type(`?handoffId=${CARD}`)).status, 204);
  assert.deepEqual(routes.calls, [
    `/api/v1/browser/screen?handoffId=${CARD}`,
    `/api/v1/browser/screen/input?handoffId=${CARD}`,
  ]);
});

test("돌려주기는 카드 번호가 든 본문만 넘기고, 빈 본문과 JSON 이 아닌 본문은 400 이다", async () => {
  const routes = await loadRoutes();
  const giveBack = (body?: string) =>
    routes.giveBack.POST(
      new Request(`https://${HOST}/api/browser/give-back`, {
        method: "POST",
        headers: { host: HOST, "content-type": "application/json" },
        body,
      }),
    );

  assert.equal((await giveBack()).status, 400);
  assert.equal(
    (
      await giveBack(
        JSON.stringify({ handoffId: "0190f5b4-0000-7000-8000-0000000000ab" }),
      )
    ).status,
    204,
  );
  assert.equal((await giveBack("돌려줘")).status, 400);
  assert.deepEqual(routes.calls, ["/api/v1/browser/give-back"]);
});
