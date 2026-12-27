import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import {
  horizontalOverflow,
  openScreen,
  resizeScreen,
  SCREENS,
} from "./screens.ts";
import { touchProblems } from "./touch-targets.ts";

// 누르는 자리가 44px 이상이고 넓힌 자리가 이웃 단추를 덮지 않는지 본다(docs/features/platform/ui-redesign/spec.md 의 REQ2).
// 실패하면 보이는 모양을 둘 단추에는 `touch-area` 를, 줄로 쌓인 메뉴에는 `min-h-11` 을 준다. `covered` 는 간격을 벌린다.
// 넓힐 수 없는 자리는 touch-targets.ts 의 TOUCH_EXCEPTIONS 에 이유와 함께 적는다.

/** 재는 두 폭이다. 폭을 직접 정하므로 `@both` 를 붙이지 않고 데스크톱 프로젝트에서만 돈다. */
const PHONE = { width: 360, height: 800 };
const WIDE = { width: 1280, height: 900 };

/** 한 테스트가 여는 화면의 수다. 묶음이 길면 나눠 테스트 하나를 짧게 둔다. */
const PER_TEST = 4;

async function measure(page: Page, name: string) {
  expect
    .soft(await horizontalOverflow(page), `${name} 가 가로로 넘친다`)
    .toBeLessThanOrEqual(0);
  expect.soft(await touchProblems(page), `${name} 의 누르는 자리`).toEqual([]);
}

for (const [name, urls] of Object.entries(SCREENS))
  for (let start = 0; start < urls.length; start += PER_TEST) {
    const part = urls.slice(start, start + PER_TEST);
    test(`${name} 화면(${part.join(", ")})에서 누르는 자리가 두 폭 모두 44px 이상이고 이웃 단추를 덮지 않는다`, async ({
      page,
    }) => {
      for (const url of part) {
        // 화면은 휴대폰 폭으로 한 번만 열고 넓혀서 이어 잰다. 보이는 모양은 폭의 CSS 와 미디어 질의가 바로 바꾼다.
        await page.setViewportSize(PHONE);
        await openScreen(page, url);
        await measure(page, `휴대폰 폭의 ${url}`);
        await resizeScreen(page, WIDE);
        await measure(page, `넓은 폭의 ${url}`);
      }
    });
  }

test("답을 받지 못한 질문 아래의 다시 시도와 복사, 답장 단추는 누르는 자리가 44px 이상이고 서로 덮지 않는다", async ({
  page,
}) => {
  await page.setViewportSize(PHONE);
  await openStart(page);
  await page.getByRole("textbox", { name: "메시지" }).fill("빈 답 두 번 검사");
  await page.getByRole("button", { name: "보내기" }).click();
  const noAnswer = page.getByTestId("no-answer");
  await expect(noAnswer).toBeVisible({ timeout: 30_000 });
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
  for (const size of [PHONE, WIDE]) {
    await resizeScreen(page, size);
    // 넓은 화면의 복사, 답장 단추는 말풍선에 마우스를 올려야 보인다. 보이는 상태로 함께 잰다.
    await page.getByTestId("user-message").hover();
    expect(
      await touchProblems(page),
      `${size.width}px 의 답 없음 줄의 누르는 자리`,
    ).toEqual([]);
  }
});
