import assert from "node:assert/strict";
import test from "node:test";
import {
  accountThemePackCookie,
  knownThemePack,
  readAppearance,
  readThemePackCookie,
  themePackToCarry,
} from "../../src/themes/appearance.ts";
import { DEFAULT_THEME_PACK } from "../../src/themes/default-theme-pack.ts";
import { THEME_PACKS } from "../../src/themes/generated/theme-packs.ts";

/** `account` 는 계정의 팩이다. 읽지 못했으면 `undefined`, 고른 적이 없으면 `null` 이다. */
function read(cookies: Record<string, string>, account?: string | null) {
  return readAppearance((name) => cookies[name], account);
}

test("계정과 이 기기의 값으로 첫 화면의 팩과 맞출지를 정한다", () => {
  const cases: [
    string,
    account: string | null | undefined,
    cookie: string | undefined,
    themePack: string,
    align: boolean,
  ][] = [
    ["계정을 못 읽음, 쿠키 없음", undefined, undefined, "water-glass", false],
    ["계정을 못 읽음, 1단계 쿠키", undefined, "apricot", "apricot", false],
    [
      "계정을 못 읽음, 계정에서 온 쿠키",
      undefined,
      "apricot.account",
      "apricot",
      false,
    ],
    ["계정에 있고 쿠키 없음", "large-text", undefined, "large-text", true],
    ["계정과 쿠키가 다름", "large-text", "apricot.account", "large-text", true],
    ["계정과 1단계 쿠키가 다름", "large-text", "apricot", "large-text", true],
    ["계정과 1단계 쿠키가 같음", "apricot", "apricot", "apricot", true],
    ["계정과 쿠키가 같음", "apricot", "apricot.account", "apricot", false],
    ["계정이 비고 쿠키 없음", null, undefined, "water-glass", false],
    ["계정이 비고 1단계 쿠키", null, "apricot", "apricot", true],
    [
      "계정이 비고 다른 가족의 쿠키",
      null,
      "apricot.account",
      "water-glass",
      true,
    ],
    [
      "계정이 비고 맞춘 쿠키",
      null,
      "water-glass.account",
      "water-glass",
      false,
    ],
    ["계정의 팩이 목록에 없음", "gone-pack", undefined, "water-glass", true],
    [
      "계정의 팩이 목록에 없고 맞춘 쿠키",
      "gone-pack",
      "water-glass.account",
      "water-glass",
      false,
    ],
    ["1단계 쿠키가 목록에 없음", null, "gone-pack", "water-glass", true],
  ];
  for (const [name, account, cookie, themePack, align] of cases)
    assert.deepEqual(
      read(cookie === undefined ? {} : { "theme-pack": cookie }, account),
      { themePack, align, reduced: false },
      name,
    );
});

test("투명도는 이 기기의 쿠키로만 정한다", () => {
  assert.equal(read({ transparency: "reduced" }, "apricot").reduced, true);
  assert.equal(read({ transparency: "normal" }, "apricot").reduced, false);
  assert.equal(read({}, "apricot").reduced, false);
});

test("계정에서 온 쿠키는 표시와 함께 쓰고 다시 읽으며, 계정으로 옮기지 않는다", () => {
  for (const { name } of THEME_PACKS) {
    const cookie = readThemePackCookie(accountThemePackCookie(name));
    assert.deepEqual(cookie, { name, fromAccount: true });
    assert.equal(themePackToCarry(cookie), null);
    assert.equal(themePackToCarry(readThemePackCookie(name)), name);
  }
  assert.equal(themePackToCarry(readThemePackCookie("gone-pack")), null);
  assert.equal(themePackToCarry(readThemePackCookie(undefined)), null);
  assert.equal(read({}).themePack, DEFAULT_THEME_PACK);
});

test("이름이 아닌 값은 팩으로 받지 않는다", () => {
  for (const value of [undefined, null, 1, {}, "", "gone-pack"])
    assert.equal(knownThemePack(value), null);
});
