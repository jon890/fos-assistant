import { expect, test } from "./fixtures.ts";
import { expectNoHorizontalOverflow } from "./memory-page.ts";

test("기억을 옮기는 안내를 펼치고 프롬프트 원문을 복사한다", async ({
  context,
  page,
}) => {
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.goto("/memory");

  const summary = page.getByText("다른 서비스에서 옮겨 오기", { exact: true });
  const prompt = page.getByText(
    /^저에 대해 알고 있는 정보를 아래 항목별로 빠짐없이 정리해 주세요\./,
  );
  const copy = page.getByRole("button", { name: "복사", exact: true });
  await expect(summary).toBeVisible();
  await expect(prompt).toBeHidden();
  await expect(copy).toBeHidden();

  await summary.click();
  await expect(prompt).toBeVisible();
  await expect(copy).toBeVisible();
  await expectNoHorizontalOverflow(page);

  const promptText = await prompt.innerText();
  await page.evaluate(() => navigator.clipboard.writeText(""));
  await copy.click();
  await expect(page.getByRole("status").filter({ hasText: "복사했어요" })).toBeVisible();
  await expect
    .poll(() => page.evaluate(() => navigator.clipboard.readText()))
    .toBe(promptText);
  await expect(page.getByText("복사했어요", { exact: true })).toBeHidden();
});
