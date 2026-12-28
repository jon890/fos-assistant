import assert from "node:assert/strict";
import { test } from "node:test";
import {
  browserDenialLabel,
  toolDenialLabel,
} from "../../packages/admin/src/lib/quality-api.ts";

test("서버가 도구를 막은 이유를 코드 대신 쉬운 한국어로 보인다", () => {
  assert.equal(
    toolDenialLabel("NOT_READY"),
    "플러그인 연결이 준비되지 않았어요",
  );
});

test("화면이 모르는 이유가 와도 코드를 함께 적어 보인다", () => {
  assert.equal(
    toolDenialLabel("NEW_REASON"),
    "아직 설명이 없는 이유예요 (NEW_REASON)",
  );
  assert.equal(
    toolDenialLabel("toString"),
    "아직 설명이 없는 이유예요 (toString)",
  );
});

test("화면 도구를 막은 코드는 가장 긴 앞부분의 글로 보인다", () => {
  assert.equal(
    browserDenialLabel("payment_screen:payment_area:secret,keypad"),
    "결제 화면이라 누르거나 조작하지 않았어요",
  );
  assert.equal(
    browserDenialLabel("money_recheck:purchase_button:may_charge"),
    "누르면 바로 결제될 수 있다고 판단했어요",
  );
  assert.equal(
    browserDenialLabel("observation:document,tab"),
    "읽은 뒤 화면이 바뀌어 누르지 않았어요",
  );
});

test("읽지 않고 조작한 거절은 화면이 바뀐 것과 나눠 보인다", () => {
  assert.equal(
    browserDenialLabel("observation:observation"),
    "먼저 읽지 않은 화면이라 누르지 않았어요",
  );
  assert.equal(
    browserDenialLabel("click_observation:unread_ref"),
    "먼저 읽지 않은 요소라 누르지 않았어요",
  );
});

test("화면이 모르는 화면 도구 코드는 설명이 없다고 적는다", () => {
  assert.equal(
    browserDenialLabel("money_recheck:other"),
    "아직 설명이 없는 이유예요",
  );
  assert.equal(browserDenialLabel("toString:x"), "아직 설명이 없는 이유예요");
});
