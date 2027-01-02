import assert from "node:assert/strict";
import { test } from "node:test";
import {
  safeLoginCardState,
  type LoginCardState,
} from "../../src/lib/handoff-login.ts";
import {
  EMPTY_LOGIN_FORM,
  loginValuesReady,
  receiveCard,
  submittedLoginValues,
  type LoginForm,
} from "../../src/lib/login-form-state.ts";

function card(change: object = {}): LoginCardState {
  const parsed = safeLoginCardState({
    site: "naver.com",
    siteName: "네이버",
    step: "CREDENTIALS",
    fields: ["username", "password"],
    notice: null,
    tab: "ABC123",
    ...change,
  });
  assert.ok(parsed);
  return parsed;
}
const account = (site: string) =>
  card({ provider: { site, siteName: site, name: "모모" }, providers: [] });
const typed = (form: LoginForm): LoginForm => ({
  ...form,
  values: { ...form.values, username: "me", password: "합성값" },
});
const start = typed(receiveCard(EMPTY_LOGIN_FORM, card()));

test("사이트가 바뀌면 아이디만 남기고 비우며, 계정 화면이든 다른 사이트든 비운 종류를 남긴다", () => {
  for (const next of [account("momo-id.net"), card({ site: "example.net" })]) {
    const moved = receiveCard(start, next);
    assert.deepEqual(moved.values, { username: "me" });
    assert.equal(moved.cleared, "password");
  }
});

test("칸이 없거나 사이트를 모르는 카드는 바뀐 것으로 보지 않아 값을 남기고, 그 뒤 다른 사이트가 오면 비운다", () => {
  for (const between of [
    card({ step: "HUMAN", fields: [] }),
    card({ site: "" }),
  ]) {
    const kept = receiveCard(start, between);
    assert.equal(kept.values.password, "합성값");
    assert.equal(kept.cleared, null);
    assert.equal(receiveCard(kept, account("momo-id.net")).cleared, "password");
  }
});

test("비운 종류는 새 카드가 묻는 칸으로 정하고, 넣던 값이 없거나 묻지 않는 칸이면 남기지 않는다", () => {
  const values = { username: "me", password: "합성값", code: "482913" };
  const moved = (fields: string[], change: object = {}) =>
    receiveCard(
      { ...start, values },
      card({ site: "example.net", fields, ...change }),
    ).cleared;
  assert.equal(moved(["code"]), "code");
  assert.equal(moved(["username", "password", "code"]), "password");
  assert.equal(moved(["answer"]), null, "답은 넣지 않았다");
  assert.equal(
    moved(["username", "password"], { step: "DONE", notice: "reenter" }),
    null,
    "저장할지 묻는 카드는 로그인이 끝났다",
  );
});

test("사이트가 연달아 바뀌면 마지막에 비운 종류가 남고, 화면을 읽는 동안 남으며, 그 칸을 더 묻지 않으면 지운다", () => {
  const code = ["username", "password", "code"];
  const first = receiveCard(
    { ...start, values: { code: "482913" } },
    card({ site: "example.net", fields: code }),
  );
  assert.equal(first.cleared, "code");
  const second = receiveCard(typed(first), card({ site: "third.net" }));
  assert.equal(second.cleared, "password");
  const reading = receiveCard(second, card({ step: "JUDGING", fields: [] }));
  assert.equal(reading.cleared, "password");
  const asked = receiveCard(
    reading,
    card({ site: "third.net", step: "CODE", fields: ["code"] }),
  );
  assert.equal(asked.cleared, null);
});

test("아이디 화면에서 비밀번호를 넣지 않고 로그인하면 빈 비밀번호를 보내지 않는다", () => {
  const first = card({ step: "USERNAME" });
  assert.equal(loginValuesReady(first, { username: "me" }), true);
  assert.equal(loginValuesReady(first, { password: "합성값" }), false);
  assert.deepEqual(submittedLoginValues(first, { username: "me" }), {
    username: "me",
  });
  assert.deepEqual(
    submittedLoginValues(first, { username: "me", password: "합성값" }),
    { username: "me", password: "합성값" },
  );
  assert.equal(loginValuesReady(card(), { username: "me" }), false);
  const code = card({ step: "CODE", fields: ["code"] });
  assert.deepEqual(
    submittedLoginValues(code, {
      username: "me",
      password: "합성값",
      code: "123456",
    }),
    { code: "123456" },
  );
});
