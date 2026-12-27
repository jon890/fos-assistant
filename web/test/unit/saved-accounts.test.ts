import assert from "node:assert/strict";
import { test } from "node:test";
import {
  accountGroups,
  accountInput,
  accountsState,
  isAccountId,
  type SavedAccount,
} from "../../src/lib/saved-accounts.ts";

const SAVED: SavedAccount = {
  id: "0a1b2c3d",
  owner: "SELF",
  holder: "김합성",
  bank: "가짜은행",
  nickname: "생활비",
  last4: "4821",
};

function form(values: Record<string, string>) {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
}

test("모두 지우기는 암호화 key 가 있는데 읽지 못할 때만 보이고, key 가 잠겼으면 보이지 않는다", () => {
  assert.equal(
    accountsState({ available: true, readable: true }, false),
    "READY",
  );
  assert.equal(
    accountsState({ available: true, readable: false }, false),
    "BROKEN",
  );
  assert.equal(
    accountsState({ available: false, readable: false }, false),
    "LOCKED",
  );
  assert.equal(
    accountsState({ available: false, readable: true }, false),
    "LOCKED",
  );
  // 목록은 읽히는데 번호만 풀리지 않았다
  assert.equal(
    accountsState({ available: true, readable: true }, true),
    "BROKEN",
  );
  assert.equal(
    accountsState({ available: false, readable: false }, true),
    "LOCKED",
  );
});

test("새 계좌는 모든 칸을 보내고 앞뒤 빈칸을 뺀다", () => {
  assert.deepEqual(
    accountInput(
      form({
        owner: "FAMILY",
        holder: "",
        bank: " 가짜은행 ",
        nickname: "지수",
        number: " 110-000-004821 ",
      }),
      null,
    ),
    {
      owner: "FAMILY",
      holder: "",
      bank: "가짜은행",
      nickname: "지수",
      number: "110-000-004821",
    },
  );
});

test("고칠 때는 바뀐 칸만 보내고, 비워 둔 번호는 빼며, 예금주는 비워서 지울 수 있다", () => {
  const same = {
    owner: "SELF",
    holder: "김합성",
    bank: "가짜은행",
    nickname: "생활비",
    number: "",
  };
  assert.deepEqual(accountInput(form(same), SAVED), {});
  assert.deepEqual(
    accountInput(form({ ...same, holder: "", nickname: "월급" }), SAVED),
    { holder: "", nickname: "월급" },
  );
  assert.deepEqual(accountInput(form({ ...same, number: "1234567" }), SAVED), {
    number: "1234567",
  });
});

test("주인 구분의 순서로 묶고 계좌가 없는 묶음은 뺀다", () => {
  const other: SavedAccount = { ...SAVED, id: "1", owner: "OTHER" };
  assert.deepEqual(
    accountGroups([other, SAVED]).map((group) => [
      group.label,
      group.accounts.map((account) => account.id),
    ]),
    [
      ["내 계좌", ["0a1b2c3d"]],
      ["자주 보내는 곳", ["1"]],
    ],
  );
});

test("다른 경로를 가리킬 수 있는 값은 계좌 id 로 받지 않는다", () => {
  assert.equal(isAccountId("0a1b2c3d"), true);
  for (const value of ["", ".", "..", "a/b", "%2e%2e", "a?b"])
    assert.equal(isAccountId(value), false, value);
});
