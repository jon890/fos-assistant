import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as accessRevoked from "../../src/lib/access-revoked.ts";
import * as controlPlaneContract from "../../src/lib/control-plane-contract.ts";
import * as controlPlaneLog from "../../packages/shared/src/lib/control-plane-log.ts";
import * as controlPlaneResult from "../../packages/shared/src/lib/control-plane-result.ts";
import { decodeJwt } from "../../node_modules/jose/dist/webapi/index.js";
import { crossSecondOnEveryRead } from "./clock.ts";

type ControlPlane = {
  mintToken: (email: string, name: string) => Promise<string>;
  isSignInAllowed: (email: string) => Promise<boolean>;
  callControlPlane: (path: string, init?: object) => Promise<unknown>;
  requestControlPlane: (path: string) => Promise<unknown>;
  callContract: (
    method: string,
    template: string,
    options: {
      params?: Record<string, string | number>;
      query?: Record<string, string | undefined>;
      body?: unknown;
      headers?: Record<string, string>;
    },
  ) => Promise<unknown>;
  requestContract: typeof import("../../src/lib/control-plane.ts").requestContract;
  forwardControlPlane: (
    path: string,
    init: { method: string; body?: ReadableStream<Uint8Array> | null },
  ) => Promise<unknown>;
};

const ENV = {
  ASSISTANT_JWT_SECRET: "test-secret-test-secret-test-secret",
  CONTROL_PLANE_BASE_URL: "http://control-plane.test",
};

/**
 * 실제 `control-plane.ts` 를 읽어 실행한다. 세션과 이동만 바꾸고 로그 도우미와 결과 읽기는 실제 것을 쓴다.
 * fetch 는 로그 도우미가 부르는 이 영역의 전역 fetch 를 바꾼다.
 */
async function loadControlPlane(
  env: Record<string, string | undefined>,
): Promise<ControlPlane> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/auth": {
      auth: async () => ({
        user: { email: "user@example.com", name: "사용자" },
      }),
      signOut: async () => {},
    },
    "next/navigation": { redirect: () => {} },
    "@/lib/access-revoked": accessRevoked,
    "@/lib/control-plane-contract": controlPlaneContract,
    "@/lib/control-plane-log": controlPlaneLog,
    "@/lib/control-plane-result": controlPlaneResult,
  };
  const source = await readFile(
    new URL("../../src/lib/control-plane.ts", import.meta.url),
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
    require: (name: string) => dependencies[name] ?? webRequire(name),
    process: { env },
    TextEncoder,
    Headers,
    URLSearchParams,
    JSON,
    // 새 context 는 자기 `Date` 를 갖는다. 바꾼 시계가 `control-plane.ts` 에도 미치게 넘긴다.
    Date: globalThis.Date,
  });
  return module.exports as ControlPlane;
}

test("계약 경로의 변수를 인코딩하고 기존 Control Plane 호출로 성공 응답을 읽는다", async (t) => {
  const { calls } = stubFetch(t, async () => Response.json([]));
  const { callContract } = await loadControlPlane(ENV);

  const result = await callContract(
    "get",
    "/api/v1/chat/conversations/{conversationId}/memory-uses",
    {
      params: { conversationId: "a/b" },
      query: { executionIds: "1,2" },
    },
  );

  const url = new URL(calls[0].url);
  assert.equal(url.pathname, "/api/v1/chat/conversations/a%2Fb/memory-uses");
  assert.equal(url.searchParams.get("executionIds"), "1,2");
  assert.equal(calls[0].init?.method, "GET");
  assert.deepEqual(result, { ok: true, status: 200, data: [] });
});

test("계약 호출은 계약이 적은 머리글을 메서드, 본문과 함께 보내고 인증 머리글은 호출 함수 값이 이긴다", async (t) => {
  const { calls } = stubFetch(t, async () => Response.json({}));
  const { callContract } = await loadControlPlane(ENV);

  await callContract("post", "/api/v1/product-offers/{offerId}/choose", {
    params: { offerId: "offer-1" },
    body: { seller: 1 },
    headers: { "X-Fos-Purchase-Approval": "1", Authorization: "Bearer fake" },
  });

  const headers = new Headers(calls[0].init?.headers);
  assert.equal(
    new URL(calls[0].url).pathname,
    "/api/v1/product-offers/offer-1/choose",
  );
  assert.equal(calls[0].init?.method, "POST");
  assert.equal(calls[0].init?.body, JSON.stringify({ seller: 1 }));
  assert.equal(headers.get("X-Fos-Purchase-Approval"), "1");
  assert.notEqual(headers.get("Authorization"), "Bearer fake");
});

test("알림 첫 쪽 요청은 커서 없이 쪽 크기를 보내고 읽지 않은 수를 돌려준다", async (t) => {
  const page = { items: [], nextCursor: null, unreadCount: 3 };
  const { calls } = stubFetch(t, async () => Response.json(page));
  const { callContract } = await loadControlPlane(ENV);

  const result = await callContract("get", "/api/v1/notifications", {
    query: { cursor: undefined, limit: "1" },
  });

  assert.equal(
    calls[0].url,
    "http://control-plane.test/api/v1/notifications?limit=1",
  );
  assert.deepEqual(result, { ok: true, status: 200, data: page });
});

test("공용 작업 지식 저장이 충돌하면 계약 경로로 요청하고 현재 원문을 응답에 유지한다", async (t) => {
  const conflict = {
    code: "MEMORY_REVISION_CONFLICT",
    current: { content: "현재 원문" },
  };
  const { calls } = stubFetch(t, async () =>
    Response.json(conflict, { status: 409 }),
  );
  const { requestContract } = await loadControlPlane(ENV);
  const result = await requestContract(
    "patch",
    "/api/v1/admin/task-knowledge/playbooks/{site}",
    {
      params: { site: "example" },
      query: { path: "pages/one.md" },
      body: { expectedRevision: 1, content: "새 원문" },
    },
  );

  assert.equal(
    calls[0].url,
    "http://control-plane.test/api/v1/admin/task-knowledge/playbooks/example?path=pages%2Fone.md",
  );
  assert.equal(calls[0].init?.method, "PATCH");
  assert.equal(result.ok && result.response.status, 409);
  assert.deepEqual(result.ok && (await result.response.json()), conflict);
});

test("사용자 토큰과 로그인 판정 토큰은 발급 도중 초가 넘어가도 유효 시간이 120초다", async (t) => {
  const { calls } = stubFetch(t, async () => Response.json({ allowed: true }));
  crossSecondOnEveryRead(t);
  const controlPlane = await loadControlPlane(ENV);

  const userToken = await controlPlane.mintToken("user@example.com", "사용자");
  await controlPlane.isSignInAllowed("user@example.com");

  const signInToken = new Headers(calls[0].init?.headers)
    .get("Authorization")!
    .slice(7);
  for (const token of [userToken, signInToken]) {
    const { iat, exp } = decodeJwt(token);
    assert.equal(exp! - iat!, 120);
  }
});

function stubFetch(
  t: test.TestContext,
  answer: (url: string, init?: RequestInit) => Promise<Response>,
): { calls: { url: string; init?: RequestInit }[] } {
  const calls: { url: string; init?: RequestInit }[] = [];
  t.mock.method(
    globalThis,
    "fetch",
    async (url: string, init?: RequestInit) => {
      calls.push({ url, init });
      return answer(url, init);
    },
  );
  return { calls };
}

function failed(code: string): TypeError {
  const cause = Object.assign(new Error(`connect ${code}`), { code });
  return new TypeError("fetch failed", { cause });
}

function refused(): TypeError {
  return failed("ECONNREFUSED");
}

function warnings(warn: { mock: { calls: { arguments: unknown[] }[] } }) {
  return warn.mock.calls.map((call) => call.arguments[0]);
}

test("로그인 판정은 판정하지 못한 경우만 단계와 상태를 남기고 메일 주소는 넣지 않는다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const answers = [
    () => Promise.reject(refused()),
    () => Promise.resolve(new Response("", { status: 503 })),
    () => Promise.resolve(new Response("<html>", { status: 200 })),
    () => Promise.resolve(Response.json({ allowed: false })),
    () => Promise.resolve(Response.json({ allowed: true })),
  ];
  const { calls } = stubFetch(t, () => answers[calls.length - 1]());
  const controlPlane = await loadControlPlane(ENV);

  const allowed = [];
  for (let i = 0; i < answers.length; i += 1)
    allowed.push(await controlPlane.isSignInAllowed("user@example.com"));

  assert.deepEqual(allowed, [false, false, false, false, true]);
  assert.deepEqual(warnings(warn), [
    "[control-plane] stage=fetch method=POST path=/api/v1/signin/allowed error=TypeError cause=Error/ECONNREFUSED",
    "[control-plane] stage=status method=POST path=/api/v1/signin/allowed status=503",
    "[control-plane] stage=parse method=POST path=/api/v1/signin/allowed error=SyntaxError",
  ]);
  assert.ok(calls.every((call) => call.init?.signal instanceof AbortSignal));
});

test("로그인 판정은 비밀값이 없으면 부르지 않고 설정 단계로 남긴다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const { calls } = stubFetch(t, async () => Response.json({ allowed: true }));
  const controlPlane = await loadControlPlane({
    ...ENV,
    ASSISTANT_JWT_SECRET: undefined,
  });

  assert.equal(await controlPlane.isSignInAllowed("user@example.com"), false);
  assert.equal(calls.length, 0);
  assert.deepEqual(warnings(warn), [
    "[control-plane] stage=config method=POST path=/api/v1/signin/allowed error=Error",
  ]);
});

test("JSON 이 아닌 응답은 502 로 바꾸고 번호를 지운 경로와 상태를 남긴다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const { calls } = stubFetch(
    t,
    async () => new Response("<h1>502 Bad Gateway</h1>", { status: 200 }),
  );
  const controlPlane = await loadControlPlane(ENV);

  const result = await controlPlane.callControlPlane("/api/v1/tasks/12/runs");

  assert.deepEqual(JSON.parse(JSON.stringify(result)), {
    ok: false,
    status: 502,
    code: "INTERNAL_ERROR",
    message: "요청을 처리하지 못했어요.",
  });
  assert.deepEqual(warnings(warn), [
    "[control-plane] stage=parse method=GET path=/api/v1/tasks/:id/runs status=200",
  ]);
  // 응답을 다 읽는 호출은 시간 한도가 붙은 signal 로 부른다.
  assert.ok(calls[0].init?.signal instanceof AbortSignal);
});

test("연결이 끊긴 전달은 502 결과로 바꾸고 원인 코드를 남긴다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  stubFetch(t, () => Promise.reject(failed("ECONNRESET")));
  const controlPlane = await loadControlPlane(ENV);

  const result = await controlPlane.forwardControlPlane(
    "/api/v1/artifact-vault/3/archive",
    { method: "GET" },
  );

  assert.deepEqual(JSON.parse(JSON.stringify(result)), {
    ok: false,
    status: 502,
    code: "INTERNAL_ERROR",
    message: "요청을 처리하지 못했어요.",
  });
  assert.deepEqual(warnings(warn), [
    "[control-plane] stage=fetch method=GET path=/api/v1/artifact-vault/:id/archive error=TypeError cause=Error/ECONNRESET",
  ]);
});

test("쓰는 요청의 연결 거절은 서버에 닿지 않은 것이라 전달과 호출 모두 업데이트 중 409 결과로 돌려준다", async (t) => {
  t.mock.method(console, "warn", () => {});
  stubFetch(t, () => Promise.reject(refused()));
  const controlPlane = await loadControlPlane(ENV);
  const updating = {
    ok: false,
    status: 409,
    code: "SERVICE_UPDATING",
    message: "업데이트 중이에요. 잠시 뒤 다시 보내 주세요.",
  };

  const forwarded = await controlPlane.forwardControlPlane(
    "/api/v1/chat/attachments",
    { method: "POST" },
  );
  const called = await controlPlane.callControlPlane("/api/v1/chat/messages", {
    method: "POST",
    body: { text: "안녕" },
  });

  assert.deepEqual(JSON.parse(JSON.stringify(forwarded)), updating);
  assert.deepEqual(JSON.parse(JSON.stringify(called)), updating);
});

test("조회와 SSE 의 연결 거절은 예외 대신 업데이트 중 503 결과로 돌려줘 화면이 다시 붙고 스택이 찍히지 않는다", async (t) => {
  // 화면은 5xx 일 때만 SSE 와 조회를 다시 시도한다. 409 로 바꾸면 재시작 뒤 다시 붙지 않는다.
  // 예외로 던지면 Next.js 가 스택을 에러로 찍어 배포마다 운영 에러가 쌓인다.
  controlPlaneLog.resetRefusals();
  t.after(controlPlaneLog.resetRefusals);
  const warn = t.mock.method(console, "warn", () => {});
  const error = t.mock.method(console, "error", () => {});
  stubFetch(t, () => Promise.reject(refused()));
  const controlPlane = await loadControlPlane(ENV);
  const updating = {
    ok: false,
    status: 503,
    code: "SERVICE_UPDATING",
    message: "업데이트 중이에요. 잠시 뒤 다시 시도해 주세요.",
  };

  const events = await controlPlane.requestControlPlane(
    "/api/v1/chat/conversations/1/events",
  );
  const listed = await controlPlane.callControlPlane("/api/v1/notifications");
  const forwarded = await controlPlane.forwardControlPlane(
    "/api/v1/notifications/events",
    { method: "GET" },
  );

  assert.deepEqual(JSON.parse(JSON.stringify(events)), updating);
  assert.deepEqual(JSON.parse(JSON.stringify(listed)), updating);
  assert.deepEqual(JSON.parse(JSON.stringify(forwarded)), updating);
  assert.equal(warn.mock.calls.length, 3);
  assert.equal(error.mock.calls.length, 0);
});

test("업로드 전달은 시간 한도를 두지 않고, 내려받기 전달은 응답 머리 한도를 둔다", async (t) => {
  t.mock.method(console, "warn", () => {});
  const { calls } = stubFetch(
    t,
    async () => new Response(null, { status: 204 }),
  );
  const controlPlane = await loadControlPlane(ENV);

  await controlPlane.forwardControlPlane("/api/v1/workspace/files/a.txt", {
    method: "PUT",
    body: new Blob(["a"]).stream(),
  });
  await controlPlane.forwardControlPlane("/api/v1/workspace/files/a.txt", {
    method: "GET",
  });

  assert.equal(calls[0].init?.signal, undefined);
  assert.ok(calls[1].init?.signal instanceof AbortSignal);
});
