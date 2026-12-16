import assert from "node:assert/strict";
import { test } from "node:test";

import { parseUpArgs } from "../local-stack.ts";
import { ensureBrowserGateway } from "./api.ts";

test("빈 DB 에서 브라우저 중계 서명 비밀을 만들고 다음 up 에서는 있는 값을 유지한다", async () => {
  const routes: string[] = [];
  let set = false;
  const request = async (_token: string, method: string, route: string) => {
    routes.push(`${method} ${route}`);
    if (method === "POST") set = true;
    return Response.json({ storeAvailable: true, browserGateway: { set } });
  };

  assert.equal(await ensureBrowserGateway("test-token", request), true);
  assert.equal(await ensureBrowserGateway("test-token", request), false);
  assert.deepEqual(routes, [
    "GET /admin/secrets",
    "POST /admin/secrets/browser-gateway/regenerate",
    "GET /admin/secrets",
  ]);
});

test("저장소 사용 가능 또는 기존 값 유무를 확인하지 못하면 생성을 요청하지 않는다", async () => {
  for (const status of [
    { storeAvailable: false, browserGateway: { set: false } },
    { storeAvailable: true, browserGateway: {} },
  ]) {
    const request = async (_token: string, method: string) => {
      assert.equal(method, "GET");
      return Response.json(status);
    };
    await assert.rejects(
      ensureBrowserGateway("test-token", request),
      /만들 수 있는 상태가 아니다/,
    );
  }
});

test("첫 관리자가 아직 등록되지 않았으면 조회만 다시 하고 등록 뒤에 중계 서명 비밀을 만든다", async () => {
  const methods: string[] = [];
  const request = async (_token: string, method: string) => {
    methods.push(method);
    if (methods.length === 1) return new Response(null, { status: 403 });
    return Response.json({
      storeAvailable: true,
      browserGateway: { set: method === "POST" },
    });
  };

  assert.equal(
    await ensureBrowserGateway("test-token", request, async () => {}),
    true,
  );
  assert.deepEqual(methods, ["GET", "GET", "POST"]);
});

test("브라우저 중계 서명 비밀 생성이 거절되면 응답 본문 대신 상태 코드만 알린다", async () => {
  const request = async (_token: string, method: string) =>
    method === "GET"
      ? Response.json({ storeAvailable: true, browserGateway: { set: false } })
      : new Response("본문은 출력하지 않는다", { status: 503 });

  await assert.rejects(ensureBrowserGateway("test-token", request), {
    message: "브라우저 중계 서명 비밀을 만들지 못했다 (HTTP 503)",
  });
});

test("backend 만 다시 띄울 때 --no-deps 를 서비스 이름에서 분리하고 서비스 생략은 막는다", () => {
  assert.deepEqual(parseUpArgs(["backend", "--no-deps"]), {
    services: ["backend"],
    noDeps: true,
  });
  assert.deepEqual(parseUpArgs([]), { services: [], noDeps: false });
  assert.throws(() => parseUpArgs(["--no-deps"]), /서비스를 지정한다/);
});
