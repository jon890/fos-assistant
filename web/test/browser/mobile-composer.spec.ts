import { expect, test } from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 휴대폰 키보드의 Enter 를 본다. 손가락으로 쓰는 기기는 Shift+Enter 를 칠 수 없어 Enter 가 줄을 바꾼다.
 */

const input = (page: Page) => page.getByRole("textbox", { name: "메시지" });
const send = (page: Page) =>
  page.getByTestId("composer-shell").getByRole("button", { name: "보내기" });

function countSends(page: Page) {
  const sent = { count: 0 };
  page.on("request", (request) => {
    if (request.url().endsWith("/api/chat/stream")) sent.count++;
  });
  return sent;
}

test.describe("터치 기기", () => {
  test.use({ hasTouch: true });

  test("Enter 는 줄을 바꾸고 보내기 단추로만 보낸다", async ({ page }, testInfo) => {
    test.skip(testInfo.project.name !== "mobile", "휴대폰 폭에서만 본다");
    await page.goto("/new");
    expect(await page.evaluate(() => matchMedia("(pointer: coarse)").matches)).toBe(true);
    const sent = countSends(page);

    await input(page).click();
    await input(page).pressSequentially("첫 줄");
    await input(page).press("Enter");
    await input(page).pressSequentially("둘째 줄");
    await expect(input(page)).toHaveValue("첫 줄\n둘째 줄");
    expect(sent.count).toBe(0);

    await send(page).click();
    await expect.poll(() => sent.count).toBe(1);
    await expect(input(page)).toHaveValue("");
  });
});

test("마우스로 쓰는 화면에서는 Enter 가 보내고 Shift+Enter 가 줄을 바꾼다", async ({ page }) => {
  await page.goto("/new");
  expect(await page.evaluate(() => matchMedia("(pointer: coarse)").matches)).toBe(false);
  const sent = countSends(page);

  await input(page).click();
  await input(page).pressSequentially("첫 줄");
  await input(page).press("Shift+Enter");
  await input(page).pressSequentially("둘째 줄");
  await expect(input(page)).toHaveValue("첫 줄\n둘째 줄");
  expect(sent.count).toBe(0);

  await input(page).press("Enter");
  await expect.poll(() => sent.count).toBe(1);
});
