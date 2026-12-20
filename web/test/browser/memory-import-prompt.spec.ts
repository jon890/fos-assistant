import { expect, test } from "./fixtures.ts";
import { expectNoHorizontalOverflow } from "./memory-page.ts";

const PROMPT_SECTIONS = [
  "기본 정보",
  "가족과 생활",
  "일과 기술",
  "진행 중인 프로젝트",
  "목표",
  "취향과 선호",
  "피해야 할 것",
  "말투",
  "추측은 빼",
  "날짜",
  "비밀번호",
  "카드 번호",
  "주민등록번호",
];

test("기억을 옮기는 안내를 펼치고 프롬프트 원문을 복사한다 @both", async ({
  context,
  page,
}) => {
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.goto("/memory");

  const summary = page.getByRole("button", {
    name: "다른 서비스에서 옮겨 오기",
  });
  const prompt = page.getByText(
    /^저에 대해 알고 있는 정보를 아래 항목별로 빠짐없이 정리해 주세요\./,
  );
  const copy = page.getByRole("button", { name: "복사", exact: true });
  await expect(summary).toBeVisible();
  await expect(prompt).toBeHidden();
  await expect(copy).toBeHidden();
  await expect(page.getByText("기억해 줘")).toBeHidden();

  await summary.click();
  await expect(prompt).toBeVisible();
  await expect(copy).toBeVisible();
  await expect(page.getByText("기억해 줘")).toBeVisible();
  await expect(page.getByText(/내 프로필에 넣어요/)).toBeVisible();
  for (const section of PROMPT_SECTIONS) {
    await expect(prompt).toContainText(section);
  }
  await expect(prompt).not.toContainText("ChatGPT");
  await expectNoHorizontalOverflow(page);

  await page.clock.install();
  const promptText = await prompt.innerText();
  await page.evaluate(() => navigator.clipboard.writeText(""));
  await copy.click();
  await expect(
    page.getByRole("status").filter({ hasText: "복사했어요" }),
  ).toBeVisible();
  await expect
    .poll(() => page.evaluate(() => navigator.clipboard.readText()))
    .toBe(promptText);
  await page.clock.runFor(2_000);
  await expect(page.getByText("복사했어요", { exact: true })).toBeHidden();
});

test("작업 지식 화면에는 기억을 옮기는 안내를 두지 않는다", async ({
  page,
}) => {
  await page.goto("/memory?knowledge");
  await expect(page.getByRole("link", { name: "작업 지식" })).toHaveAttribute(
    "aria-current",
    "page",
  );
  await expect(
    page.getByRole("button", { name: "다른 서비스에서 옮겨 오기" }),
  ).toHaveCount(0);
});
