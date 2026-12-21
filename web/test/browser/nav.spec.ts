import { shoot } from "./warm-screenshot.ts";
import { parseRgb } from "./color.ts";
import { expect, setSession, test } from "./fixtures.ts";
import { openAccountMenu } from "./helpers.ts";

test("설정의 「계정」 묶음은 역할에 맞는 줄과 로그인한 사람의 이름을 보인다 @both", async ({
  context,
  page,
}) => {
  let group = await openAccountMenu(page);
  await expect(
    group.getByText("브라우저 테스트", { exact: true }),
  ).toBeVisible();
  await expect(group.getByRole("radio")).toHaveCount(3);
  await expect(group.getByText("밝게", { exact: true })).toBeVisible();
  await expect(page.getByTestId("admin-entry")).toHaveAttribute(
    "href",
    "/admin",
  );
  await expect(group.getByRole("button", { name: "로그아웃" })).toBeVisible();

  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  const me = await page.request.get("/api/me");
  expect(me.ok()).toBeTruthy();
  expect(await me.json()).toMatchObject({
    email: "member@example.com",
    displayName: "가족 사용자",
    role: "MEMBER",
  });
  group = await openAccountMenu(page);
  await expect(group.getByText("가족 사용자", { exact: true })).toBeVisible();
  await expect(page.getByTestId("admin-entry")).toHaveCount(0);
  await expect(group.getByRole("button", { name: "로그아웃" })).toBeVisible();
});

test("좁은 화면 위 막대는 한 줄이고 서랍 단추와 새 대화 단추가 없다 @both", async ({
  page,
}, testInfo) => {
  await page.goto("/");
  await expect(page).toHaveTitle("검사용 비서");
  await expect(page.getByRole("button", { name: "사이드바 열기" })).toHaveCount(
    0,
  );
  await expect(page.getByRole("link", { name: "새 대화" })).toHaveCount(0);
  if (testInfo.project.name !== "mobile") return;
  // 기본 대화는 위 막대 없이 비서가 떠 있으므로(assistant-presence 스펙 DECISION26) 제목 막대가 있는 화면에서 한 줄인지 본다.
  await page.goto("/connections");
  await expect(page.getByRole("button", { name: "사이드바 열기" })).toHaveCount(
    0,
  );
  await expect(page.getByRole("link", { name: "새 대화" })).toHaveCount(0);
  const header = page.locator("header").first();
  await expect(header).toBeVisible();
  await expect(header).toHaveCSS("flex-wrap", "nowrap");
  const headerBox = await header.boundingBox();
  expect(headerBox).not.toBeNull();
  expect(headerBox?.height ?? Number.POSITIVE_INFINITY).toBeLessThanOrEqual(64);
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
});

test("로그인 화면은 메뉴 없이 가운데 카드와 브랜드 단추만 보인다 @both", async ({
  context,
  page,
}, testInfo) => {
  await context.clearCookies();
  await page.goto("/signin");

  await expect(
    page.getByRole("heading", { name: "검사용 비서", level: 1 }),
  ).toBeVisible();
  await expect(page).toHaveTitle("검사용 비서");
  await expect(page.getByRole("navigation", { name: "주요 화면" })).toHaveCount(
    0,
  );
  await expect(page.getByRole("link", { name: "대화" })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "사용량" })).toHaveCount(0);

  const card = page.locator("main section > div");
  const box = await card.boundingBox();
  expect(box).not.toBeNull();
  const viewportWidth = page.viewportSize()?.width ?? 0;
  const leftMargin = box?.x ?? 0;
  const rightMargin = viewportWidth - ((box?.x ?? 0) + (box?.width ?? 0));
  expect(Math.abs(leftMargin - rightMargin)).toBeLessThanOrEqual(8);

  const button = page.getByRole("button", { name: "Google 계정으로 로그인" });
  await button.focus();
  await shoot(page, testInfo, "signin");
  const colors = await button.evaluate((element) => ({
    background: getComputedStyle(element).backgroundColor,
    primary: getComputedStyle(document.documentElement)
      .getPropertyValue("--primary")
      .trim(),
  }));
  expect(colors.background).not.toBe("rgba(0, 0, 0, 0)");
  expect(
    parseRgb(colors.background),
    `로그인 단추 바탕이 --primary(${colors.primary}) 이어야 한다`,
  ).toEqual(parseRgb(colors.primary));
});
