// 사용자가 넣은 값의 지문 기억을 확인한다. 값은 모두 합성이다.

import assert from "node:assert/strict";
import test from "node:test";
import { TypedCodes } from "../service/typed-codes.ts";

test("넣은 번호는 띄어쓰기와 줄표가 달라도 알아보고 10분이 지나면 잊는다", () => {
  let now = 0;
  const codes = new TypedCodes(() => now);
  codes.note("482-913");
  assert.ok(codes.has("482913"));
  assert.ok(codes.has("482 913"));
  assert.ok(!codes.has("482914"));
  now = 10 * 60_000;
  assert.ok(codes.has("482913"));
  now += 1;
  assert.ok(!codes.has("482913"));
});

test("여러 칸에 나눠 친 번호는 알아보고, 한글이 끼거나 네 글자보다 짧으면 이어진 번호로 보지 않는다", () => {
  const codes = new TypedCodes();
  for (const digit of "5712") codes.type(digit);
  codes.type("04");
  assert.ok(codes.has("571204"));
  codes.type("33가44");
  assert.ok(!codes.has("3344"));
  codes.note("123");
  assert.ok(!codes.has("123"));
});

test("지문을 들여다봐도 넣은 번호가 보이지 않는다", () => {
  const codes = new TypedCodes();
  codes.note("482913");
  assert.ok(!JSON.stringify([...Object.values(codes)]).includes("482913"));
});
