import assert from "node:assert/strict";
import { registerHooks } from "node:module";
import test from "node:test";

// Next 밖의 Node 는 확장자 없는 next/server 를 찾지 못한다
registerHooks({
  resolve: (name, context, next) =>
    next(name === "next/server" ? "next/server.js" : name, context),
});
const { simpleAuthFailure } =
  await import("../../src/lib/handoff-simple-auth-route.ts");

test("간편인증 라우트는 본인 정보를 저장하지 못한 까닭을 그대로 알리고, 정하지 않은 오류 코드는 감춘다", async () => {
  /** 저장 실패가 INTERNAL_ERROR 로 바뀌면 카드가 저장을 켜라고 알리지 못한다. */
  const blocked = simpleAuthFailure("MEMORY_ENCRYPTION_UNAVAILABLE", 409);
  assert.equal(blocked.status, 409);
  const body = (await blocked.json()) as { code: string; message: string };
  assert.equal(body.code, "MEMORY_ENCRYPTION_UNAVAILABLE");
  assert.match(body.message, /저장이 켜져/);
  const hidden = simpleAuthFailure("SOMETHING", 409);
  assert.equal(hidden.status, 502);
  assert.equal(
    ((await hidden.json()) as { code: string }).code,
    "INTERNAL_ERROR",
  );
});
