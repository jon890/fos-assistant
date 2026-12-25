import assert from "node:assert/strict";
import { test } from "node:test";
import {
  dollarInputOf,
  formatDollars,
  parseDollars,
} from "../../packages/admin/src/lib/daily-quota.ts";

test("금액은 달러 기호와 소수 둘째 자리로 보인다", () => {
  assert.equal(formatDollars(19_000_000), "$19.00");
  assert.equal(formatDollars(1_234_567_890), "$1,234.57");
  assert.equal(formatDollars(0), "$0.00");
});

test("1센트가 안 되는 금액을 0달러로 보이지 않는다", () => {
  assert.equal(formatDollars(1), "$0.01 미만");
  assert.equal(formatDollars(10_000), "$0.01");
});

test("입력한 달러를 오차 없이 백만분의 1달러로 바꾼다", () => {
  assert.equal(parseDollars("50"), 50_000_000);
  assert.equal(parseDollars(" 0 "), 0);
  assert.equal(parseDollars("0.07"), 70_000);
  assert.equal(parseDollars("1.1"), 1_100_000);
  assert.equal(parseDollars("999999999.99"), 999_999_999_990_000);
});

test("금액이 아니거나 음수거나 너무 크거나 센트보다 잘면 받지 않는다", () => {
  for (const text of ["", " ", "-1", "abc", "1e3", "1,000", "1.", "0.001"]) {
    assert.equal(parseDollars(text), null, `「${text}」 를 받았다`);
  }
  assert.equal(parseDollars("1000000000"), null);
});

test("저장된 한도를 입력칸에 군더더기 없는 달러로 채운다", () => {
  assert.equal(dollarInputOf(50_000_000), "50");
  assert.equal(dollarInputOf(12_500_000), "12.5");
  assert.equal(dollarInputOf(0), "0");
});
