import type { Page } from "../../node_modules/@playwright/test/index.js";
import { clippedText } from "./clipped-text.ts";
import { horizontalOverflow } from "./screens.ts";

/** 글자를 키우는 두 가지 길이다. 화면마다 팩을 고르러 가지 않게 `<html>` 을 직접 바꾼다. */
export const LARGE_TEXT_WAYS = {
  // 브라우저의 글자 크기 설정과 같다. 팩의 크기와 간격은 모두 rem 이라 함께 커진다.
  "글자 200%": (html: HTMLElement) => {
    html.style.fontSize = "200%";
  },
  "큰 글자 팩": (html: HTMLElement) => {
    html.dataset.themePack = "large-text";
  },
};

export type LargeTextWay = keyof typeof LARGE_TEXT_WAYS;

/**
 * 지금 화면을 360px 폭에서 글자를 키워 보고, 가로로 넘치는 px 와 잘린 메뉴 이름, 단추 글자를 돌려준다. 재고 나면 화면을 되돌린다.
 */
export async function largeTextProblems(
  page: Page,
  way: LargeTextWay,
  scope = "body",
): Promise<string[]> {
  const viewport = page.viewportSize()!;
  // 폭을 바꾸면 화면을 다시 그리느라 느리다. 부르는 쪽이 이미 맞춘 폭이면 그대로 잰다.
  const resized = viewport.width !== 360 || viewport.height !== 800;
  if (resized) await page.setViewportSize({ width: 360, height: 800 });
  const html = page.locator("html");
  const pack = await html.getAttribute("data-theme-pack");
  await html.evaluate(LARGE_TEXT_WAYS[way]);
  const overflow = await horizontalOverflow(page);
  const clipped = await clippedText(page, scope);
  await html.evaluate((element, pack) => {
    element.style.fontSize = "";
    element.dataset.themePack = pack!;
  }, pack);
  if (resized) await page.setViewportSize(viewport);
  return [...(overflow > 0 ? [`가로로 ${overflow}px 넘친다`] : []), ...clipped];
}
