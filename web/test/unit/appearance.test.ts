import assert from "node:assert/strict";
import test from "node:test";
import { knownThemePack, readAppearance } from "../../src/themes/appearance.ts";
import { DEFAULT_THEME_PACK } from "../../src/themes/default-theme-pack.ts";
import { THEME_PACKS } from "../../src/themes/generated/theme-packs.ts";

function read(cookies: Record<string, string>) {
  return readAppearance((name) => cookies[name]);
}

test("고른 적이 없으면 기본 팩이고 투명도를 줄이지 않는다", () => {
  assert.deepEqual(read({}), { themePack: DEFAULT_THEME_PACK, reduced: false });
});

test("쿠키에 저장한 팩과 투명도로 첫 화면을 정한다", () => {
  for (const { name } of THEME_PACKS)
    assert.deepEqual(read({ "theme-pack": name, transparency: "reduced" }), {
      themePack: name,
      reduced: true,
    });
  assert.equal(read({ transparency: "normal" }).reduced, false);
});

test("저장된 팩이 목록에서 사라졌으면 기본 팩으로 보인다", () => {
  assert.equal(
    read({ "theme-pack": "gone-pack" }).themePack,
    DEFAULT_THEME_PACK,
  );
});

test("이름이 아닌 값은 팩으로 받지 않는다", () => {
  for (const value of [undefined, null, 1, {}, "", "gone-pack"])
    assert.equal(knownThemePack(value), null);
});
