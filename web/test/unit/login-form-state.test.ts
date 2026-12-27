import assert from "node:assert/strict";
import { test } from "node:test";
import {
  safeLoginCardState,
  type LoginCardState,
} from "../../src/lib/handoff-login.ts";
import {
  EMPTY_LOGIN_FORM,
  failLogin,
  pressLogin,
  receiveCard,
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

test("고른 간편 로그인으로 바뀐 때만 비운 까닭이 없고, 값은 고른 것과 상관없이 비운다", () => {
  const chosen = receiveCard(
    pressLogin(start, "provider"),
    account("momo-id.net"),
  );
  assert.equal(chosen.cleared, null);
  assert.deepEqual(chosen.values, { username: "me" });

  const moved = receiveCard(start, account("momo-id.net"));
  assert.deepEqual(moved.cleared, { kind: "password", site: "momo-id.net" });
  assert.deepEqual(moved.values, { username: "me" });
});

test("고른 기록은 칸이 있는 첫 카드, 누르지 못한 카드, 실패, 제출, 화면 열기에서 끝나고 칸 없는 카드와 승인 단추에서는 남는다", () => {
  const choosing = pressLogin(start, "provider");
  const waiting = card({ step: "HUMAN", fields: [] });
  assert.equal(receiveCard(choosing, waiting).choosing, true);
  assert.equal(pressLogin(choosing, "step").choosing, true);
  assert.equal(
    receiveCard(choosing, card({ site: "" })).choosing,
    true,
    "사이트를 모르는 카드는 아직 도착한 것이 아니다",
  );
  for (const [name, form] of [
    ["같은 사이트", receiveCard(choosing, card())],
    ["다른 사이트", receiveCard(choosing, card({ site: "example.net" }))],
    ["계정 화면", receiveCard(choosing, account("momo-id.net"))],
    [
      "칸 없이 시작한 카드의 첫 계정 화면",
      receiveCard(
        pressLogin(
          receiveCard(EMPTY_LOGIN_FORM, card({ fields: [] })),
          "provider",
        ),
        account("momo-id.net"),
      ),
    ],
    [
      "누르지 못함",
      receiveCard(choosing, card({ fields: [], unpressed: "모모" })),
    ],
    ["실패", failLogin(choosing)],
    ["제출", pressLogin(choosing, "submit")],
    ["화면 열기", pressLogin(choosing, "screen")],
  ] as const)
    assert.equal(form.choosing, false, name);
  assert.equal(
    pressLogin(start, "step").choosing,
    false,
    "승인 단추는 새로 고른 것이 아니다",
  );
});

test("사이트가 연달아 바뀌면 앞 안내의 종류와 상관없이 마지막에 비운 까닭이 남는다", () => {
  const code = ["username", "password", "code"];
  const first = receiveCard(
    { ...start, values: { code: "482913" } },
    card({ site: "example.net", fields: code }),
  );
  assert.deepEqual(first.cleared, { kind: "input", site: "example.net" });
  const second = receiveCard(typed(first), card({ site: "third.net" }));
  assert.deepEqual(second.cleared, { kind: "password", site: "third.net" });
});
