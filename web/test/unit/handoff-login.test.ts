import assert from "node:assert/strict";
import { test } from "node:test";
import {
  loginCardText,
  loginErrorMessage,
  safeLoginCardState,
  type LoginCardState,
} from "../../src/lib/handoff-login.ts";

const STATE: LoginCardState = {
  site: "naver.com",
  siteName: "네이버",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: "ABC123",
};

test("로그인 카드 상태는 계약 안의 단계, 칸, 안내, 탭만 받는다", () => {
  assert.deepEqual(safeLoginCardState(STATE), STATE);
  assert.equal(safeLoginCardState({ ...STATE, step: "DONE", notice: "reenter" })?.notice, "reenter");
  assert.equal(
    safeLoginCardState({ ...STATE, step: "UNKNOWN", fields: [], notice: "relogging", tab: null })?.notice,
    "relogging",
  );
  assert.deepEqual(safeLoginCardState({ ...STATE, tab: null, notice: "saved" }), {
    ...STATE,
    tab: null,
    notice: "saved",
  });
  for (const broken of [
    { ...STATE, step: "PASSWORD" },
    { ...STATE, fields: ["username", "otp"] },
    { ...STATE, notice: "re-logging" },
    { ...STATE, tab: "../tab" },
    { ...STATE, site: 1 },
    null,
    [],
  ])
    assert.equal(safeLoginCardState(broken), null, JSON.stringify(broken));
});

test("카드 안내는 단계와 직전 결과로 정해 둔 문구다", () => {
  assert.equal(loginCardText(STATE), null);
  assert.equal(
    loginCardText({ ...STATE, step: "WRONG", notice: "wrong" }),
    "아이디나 비밀번호가 맞지 않아요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "CODE", fields: ["code"] }),
    "문자로 받은 인증번호를 넣어 주세요.",
  );
  assert.match(
    loginCardText({ ...STATE, step: "SETTLED", fields: [] }) ?? "",
    /휴대폰에서 승인해 주세요/,
  );
  assert.match(
    loginCardText({ ...STATE, step: "DONE", notice: "saved" }) ?? "",
    /로그인 정보를 저장했어요/,
  );
  assert.equal(
    loginCardText({ ...STATE, step: "DONE", notice: "save_unavailable" }),
    "지금은 로그인 정보를 저장할 수 없어요.",
  );
  assert.match(
    loginCardText({ ...STATE, step: "DONE", notice: "reenter" }) ?? "",
    /한 번 더 넣어 주세요/,
  );
  assert.match(
    loginCardText({ ...STATE, step: "UNKNOWN", fields: [], notice: "relogging" }) ?? "",
    /저장한 로그인 정보로 다시 로그인하고 있어요/,
  );
  assert.equal(loginErrorMessage("SOMETHING"), loginErrorMessage("INTERNAL_ERROR"));
});
