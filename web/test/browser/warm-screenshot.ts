import type { Locator, Page, TestInfo } from "@playwright/test";
import { expect } from "./fixtures.ts";

export async function setTheme(page: Page, theme: "light" | "dark") {
  await page.evaluate((dark) => {
    document.documentElement.classList.toggle("dark", dark);
    for (const element of document.querySelectorAll("*"))
      (element as HTMLElement).style.transition = "none";
  }, theme === "dark");
}

/** 두 폭과 두 밝기에서 화면을 찍어 `warm-` 사진으로 남긴다(warm-companion 설계 "스크린샷 기준"). */
export async function shoot(
  page: Page,
  testInfo: TestInfo,
  name: string,
  target?: Locator,
  widths = [360, 1280],
) {
  await page.mouse.move(0, 0);
  const original = page.viewportSize()!;
  for (const width of widths) {
    await page.setViewportSize({ width, height: 800 });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      const path = testInfo.outputPath(`warm-${name}-${width}-${theme}.png`);
      await expect(async () => {
        if (target) await target.screenshot({ path, animations: "disabled" });
        else await page.screenshot({ path, animations: "disabled" });
      }).toPass();
    }
  }
  await setTheme(page, "light");
  await page.setViewportSize(original);
}
