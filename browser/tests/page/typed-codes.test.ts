// 사용자가 넣은 값의 지문 기억을 확인한다. 값은 모두 합성이다.

import assert from "node:assert/strict";
import test from "node:test";
import { inspect } from "node:util";
import { TypedCodes } from "../../service/page/typed-codes.ts";
import { desk, RULES } from "../act/dialog-desk.ts";

test("넣은 번호는 띄어쓰기와 줄표, 대소문자가 달라도 알아보고 한 시간이 지나면 잊는다", () => {
  let now = 0;
  const codes = new TypedCodes(() => now);
  codes.note("482-913");
  assert.ok(codes.has("482913"));
  assert.ok(codes.has("482 913"));
  assert.ok(!codes.has("482914"));
  codes.note("a7k2qx");
  assert.ok(codes.has("A7K2QX"));
  now = 60 * 60_000;
  assert.ok(codes.has("482913"));
  now += 1;
  assert.ok(!codes.has("482913"));
});

test("다시 뜬 서비스는 앞에서 넣은 값을 몰라 한 시간 동안 모든 코드를 넣은 값으로 본다", () => {
  let now = 5_000;
  const codes = new TypedCodes(() => now);
  assert.ok(!codes.has("482913"));
  codes.forgotten();
  assert.ok(codes.has("482913"));
  now += 60 * 60_000;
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

test("넣은 값은 지문으로만 남고, 이어 친 글자의 끝도 30초를 쉬면 지운다", (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const codes = new TypedCodes();
  codes.note("482913");
  codes.type("hunter2pw9");
  const held = () => inspect(codes, { depth: null }).toUpperCase();
  assert.ok(!held().includes("482913"));
  assert.ok(held().includes("HUNTER2PW9"));
  t.mock.timers.tick(30_000);
  assert.ok(!held().includes("HUNTER2PW9"));
  assert.ok(codes.has("hunter2pw9"));
});

test("붙여넣은 긴 문자 메시지에서는 번호 덩어리만 기억한다", () => {
  const codes = new TypedCodes();
  codes.type(
    "[Web발신] 본인확인 인증번호 [315901]를 화면에 입력해 주세요. 다시 받은 번호는 482 913 이고 코드는 a7k2qx 입니다. 타인에게 알려주지 마세요.",
  );
  for (const code of ["315901", "482913", "A7K2QX"]) assert.ok(codes.has(code));
  for (const part of ["15901", "3159", "482913A7"])
    assert.ok(!codes.has(part), part);
});

test("붙여넣은 글에서 번호 앞뒤에 다른 숫자가 붙어도 번호를 알아보고, 날짜의 짧은 조각은 기억하지 않는다", () => {
  const codes = new TypedCodes();
  codes.type(
    "[Web발신] 본인확인 인증번호는 482 913 10분 안에 화면에 입력해 주세요. 타인에게 알려주지 마세요.",
  );
  assert.ok(codes.has("482913"));
  codes.type(
    "2026-12-26 571 204 를 인증번호 칸에 입력해 주세요. 타인에게 절대로 알려주지 마세요. 감사합니다.",
  );
  assert.ok(codes.has("571204"));
  for (const part of ["1226", "91310", "26571"])
    assert.ok(!codes.has(part), part);
});

test(
  "실제 Chromium 에서 브라우저 서비스만 다시 뜨면 잠긴 칸의 코드를 주지도 찍지도 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const { live, go, read, timed } = await desk(t);
    live.pages.set(
      "/code",
      '<label>인증번호 <input readonly value="604817"></label>',
    );
    const seen = async () => {
      await go("code");
      const { answer } = await read();
      assert.ok(answer.ok, JSON.stringify(answer));
      const photo = await timed("screen.screenshot", RULES);
      return [
        JSON.stringify(answer).includes("604817"),
        photo.answer.code ?? "찍힘",
      ];
    };
    assert.deepEqual(await seen(), [true, "찍힘"]);
    await live.restart();
    assert.deepEqual(await seen(), [false, "secret_visible"]);
  },
);
