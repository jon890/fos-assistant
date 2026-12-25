import assert from "node:assert/strict";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import test, { type TestContext } from "node:test";
import { setTimeout as sleep } from "node:timers/promises";

import "./test-slot.ts";
import { LocalApiError, call, requestEvaluationUser } from "./api.ts";

/** `delayMs` 뒤에 200 으로 답하는 임시 서버를 띄우고 주소를 돌려준다. */
async function slowServer(t: TestContext, delayMs: number): Promise<string> {
  const server: Server = createServer(async (_request, response) => {
    await sleep(delayMs, undefined, { ref: false });
    response.end("ok");
  });
  await new Promise<void>((done) => server.listen(0, "127.0.0.1", done));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  return `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
}

test("주어진 제한을 넘기면 메서드, 경로, 기다린 초만 알리고 토큰과 본문은 숨긴다", async (t) => {
  const baseUrl = await slowServer(t, 5_000);
  await assert.rejects(
    call(
      "secret-token",
      "POST",
      "/admin/slow",
      { value: "secret-body" },
      { timeoutMs: 100, baseUrl },
    ),
    (error: unknown) => {
      assert.ok(error instanceof LocalApiError);
      assert.equal(
        error.message,
        "POST /api/v1/admin/slow 요청이 0.1초 안에 끝나지 않았다",
      );
      assert.equal(error.cause, undefined);
      return true;
    },
  );
});

test("제한 안에 답하면 응답을 그대로 돌려준다", async (t) => {
  const baseUrl = await slowServer(t, 50);
  const response = await call("token", "GET", "/admin/ok", undefined, {
    timeoutMs: 5_000,
    baseUrl,
  });
  assert.equal(await response.text(), "ok");
});

test("제한을 주지 않으면 30초를 기다린다", async (t) => {
  const timeout = t.mock.method(AbortSignal, "timeout");
  const baseUrl = await slowServer(t, 0);
  await call("token", "GET", "/admin/ok", undefined, { baseUrl });
  assert.deepEqual(timeout.mock.calls[0].arguments, [30_000]);
});

test("시간 초과가 아닌 연결 오류는 바꾸지 않고 그대로 낸다", async (t) => {
  const failure = new TypeError("fetch failed");
  t.mock.method(globalThis, "fetch", async () => {
    throw failure;
  });
  await assert.rejects(call("token", "GET", "/admin/ok"), (error) => {
    assert.equal(error, failure);
    return true;
  });
});

test("평가 사용자 준비 요청은 응답을 180초까지 기다린다", async () => {
  const seen: unknown[] = [];
  await requestEvaluationUser("token", async (...args) => {
    seen.push(args[1], args[2], args[4]);
    return new Response(null, { status: 200 });
  });
  assert.deepEqual(seen, [
    "POST",
    "/admin/quality/evaluation-user",
    { timeoutMs: 180_000 },
  ]);
});
