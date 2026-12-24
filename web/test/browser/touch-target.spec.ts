import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { horizontalOverflow, openScreen, SCREENS } from "./screens.ts";
import { touchProblems } from "./touch-targets.ts";

// 누르는 자리가 44px 이상이고 넓힌 자리가 이웃 단추를 덮지 않는지 본다(docs/features/platform/ui-redesign/spec.md 의 REQ2).
// 실패하면 보이는 모양을 둘 단추에는 `touch-area` 를, 줄로 쌓인 메뉴에는 `min-h-11` 을 준다. `covered` 는 간격을 벌린다.
// 넓힐 수 없는 자리는 touch-targets.ts 의 TOUCH_EXCEPTIONS 에 이유와 함께 적는다.

async function measure(page: Page, url: string) {
  await openScreen(page, url);
  expect
    .soft(await horizontalOverflow(page), `${url} 가 가로로 넘친다`)
    .toBeLessThanOrEqual(0);
  expect.soft(await touchProblems(page), `${url} 의 누르는 자리`).toEqual([]);
}

for (const [name, urls] of Object.entries(SCREENS))
  test(`${name} 화면에서 누르는 자리가 44px 이상이고 이웃 단추를 덮지 않는다 @both`, async ({
    page,
  }, testInfo) => {
    test.setTimeout(120_000);
    if (testInfo.project.name === "mobile")
      await page.setViewportSize({ width: 360, height: 800 });
    for (const url of urls) await measure(page, url);
  });
