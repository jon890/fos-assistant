import type { Page } from "../../node_modules/@playwright/test/index.js";
import { loadThemePacks } from "../../scripts/generate-theme-packs.mts";
import { DEFAULT_THEME_PACK } from "../../src/themes/default-theme-pack.ts";
import { PACK_COLORS, PACK_WAVES } from "../../src/themes/theme-pack.ts";
import { parseRgb } from "./color.ts";
import { expect, test } from "./fixtures.ts";

test("서버가 보낸 첫 HTML 에 기본 테마 팩의 속성이 있다", async ({ page }) => {
  const html = await (await page.request.get("/")).text();
  expect(html.match(/<html[^>]*>/)?.[0]).toContain(
    `data-theme-pack="${DEFAULT_THEME_PACK}"`,
  );
});

/** 자리마다 팩의 색을 읽는다. 화면 전체, 다른 팩 화면 안의 미리보기 상자, 밝은 화면 안의 어두운 사진 보기다. */
async function readPlaces(page: Page, pack: string, colors: string[]) {
  return page.locator("html").evaluate(
    (html, { pack, colors }) => {
      const original = html.dataset.themePack;
      const box = document.createElement("div");
      document.body.append(box);
      const read = (element: Element) => {
        const styles = getComputedStyle(element);
        return Object.fromEntries(
          colors.map((name) => [
            name,
            styles.getPropertyValue(`--${name}`).trim(),
          ]),
        );
      };
      const inMode = (dark: boolean) => {
        html.classList.toggle("dark", dark);
        return read(box);
      };

      html.dataset.themePack = pack;
      const screen = { light: inMode(false), dark: inMode(true) };
      box.className = "dark";
      const photoViewer = inMode(false);
      box.className = "";
      html.dataset.themePack = "other-pack";
      box.dataset.themePack = pack;
      const preview = { light: inMode(false), dark: inMode(true) };

      box.remove();
      html.classList.remove("dark");
      html.dataset.themePack = original;
      return { screen, photoViewer, preview };
    },
    { pack, colors },
  );
}

test("화면과 미리보기, 어두운 사진 보기의 색이 팩 파일에 적은 값이다", async ({
  page,
}) => {
  await page.goto("/");
  for (const pack of await loadThemePacks()) {
    // 카드는 불투명도를 준 색이라 채널 값만 비교한다. 불투명도는 생성한 CSS 의 단위 테스트가 본다.
    const colors = [...PACK_COLORS, ...PACK_WAVES, "glass"];
    const places = await readPlaces(page, pack.name, colors);
    for (const [place, mode, values] of [
      ["화면", "light", places.screen.light],
      ["화면", "dark", places.screen.dark],
      ["사진 보기", "dark", places.photoViewer],
      ["미리보기", "light", places.preview.light],
      ["미리보기", "dark", places.preview.dark],
    ] as const) {
      const expected = pack[mode] as Record<string, string>;
      // 빌드가 `#ffffff` 를 `#fff` 로 줄이므로 채널 값으로 비교한다.
      const wrong = colors.filter(
        (name) =>
          values[name] === "" ||
          parseRgb(values[name]).join() !== parseRgb(expected[name]).join(),
      );
      expect(wrong, `${pack.name} ${place} ${mode} 에서 다른 값`).toEqual([]);
    }
  }
});
