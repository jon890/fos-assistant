import assert from "node:assert/strict";
import test from "node:test";
import {
  isMalformedServerAction,
  proxy,
  REJECTED_HEADER,
} from "../../src/proxy.ts";

const VALID_ID = "40" + "0123456789abcdef0123456789abcdef01234567";

function post(actionId: string | null, method = "POST"): Request {
  const headers = new Headers();
  if (actionId !== null) headers.set("Next-Action", actionId);
  return new Request("http://localhost/signin", { method, headers });
}

test("서버 액션 헤더 값이 x 인 POST 는 400 과 Next 와 같은 본문으로 바로 거절한다", async () => {
  const response = proxy(post("x"));
  assert.ok(response);
  assert.equal(response.status, 400);
  assert.equal(await response.text(), "Invalid Server Action request.");
  assert.equal(response.headers.get(REJECTED_HEADER), "malformed-action-id");
});

test("모양이 틀린 서버 액션 ID(빈 값, 길이 다름, 16진수 아님, 대문자)는 모두 거절 대상이다", () => {
  const malformed = [
    "",
    "x",
    VALID_ID.slice(1),
    VALID_ID + "0",
    "g".repeat(42),
    VALID_ID.toUpperCase().replace("40", "4A"),
  ];
  for (const id of malformed) {
    assert.equal(isMalformedServerAction(post(id)), true, id);
  }
});

test("Next 가 만드는 42자 소문자 16진수 ID 는 통과시켜 로그인 화면의 서버 액션이 그대로 동작한다", () => {
  assert.equal(isMalformedServerAction(post(VALID_ID)), false);
  assert.equal(proxy(post(VALID_ID)), undefined);
});

test("POST 가 아니거나 서버 액션 헤더가 없으면 Next 가 액션으로 처리하지 않으므로 건드리지 않는다", () => {
  assert.equal(proxy(post("x", "GET")), undefined);
  assert.equal(proxy(post(null)), undefined);
});
