import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

// 「설정」 화면과 설정 틀을 본다(docs/features/chat/app-shell/spec.md 의 REQ4, REQ5, docs/features/chat/single-chat-ui/spec.md 의 REQ4).

const NARROW = { width: 360, height: 780 };

function settingsMenu(page: Page) {
  return page.getByRole("navigation", { name: "설정 메뉴" });
}

test.describe("넓은 화면", () => {
  test("/settings 는 설정 묶음과 계정 묶음을 보이고 에이전트가 골라진 채 열린다", async ({
    page,
  }, testInfo) => {
    test.skip(testInfo.project.name === "mobile", "넓은 화면 사례다");
    await page.goto("/settings");
    const menu = settingsMenu(page);
    for (const [group, links] of [
      ["비서", ["내 프로필", "에이전트"]],
      ["대화", ["작업 기록", "예약 작업", "기억"]],
      ["알림", ["알림", "아침 브리핑"]],
      ["화면", ["화면 모양"]],
      ["내 데이터", ["파일 공간"]],
      ["도움말", ["개발 문서", "데이터 보관 안내"]],
    ] as const)
      await expect(
        menu.getByRole("group", { name: group }).getByRole("link"),
      ).toHaveText([...links]);
    // 「외부 서비스 연결」 은 「연결」 곳이라 설정 묶음에 없고, 「내 브라우저」 화면은 없앴다(handoff-screen 스펙 REQ9).
    await expect(menu.getByRole("group", { name: "연결" })).toHaveCount(0);
    await expect(menu.getByRole("link", { name: "내 브라우저" })).toHaveCount(
      0,
    );
    await expect(
      menu.getByRole("link", { name: "외부 서비스 연결" }),
    ).toHaveCount(0);
    const account = menu.getByRole("group", { name: "계정" });
    await expect(account.getByRole("radio")).toHaveCount(0);
    await expect(
      account.getByRole("link", { name: "관리자 화면" }),
    ).toBeVisible();
    await expect(
      account.getByRole("button", { name: "로그아웃" }),
    ).toBeVisible();
    await expect(
      menu.getByRole("link", { name: "에이전트", exact: true }),
    ).toHaveAttribute("data-selected", "true");
    await expect(
      menu.getByRole("link", { name: "에이전트", exact: true }),
    ).toHaveAttribute("aria-current", "page");
    await expect(
      page
        .getByRole("main")
        .getByRole("heading", { name: "에이전트", level: 1 }),
    ).toBeVisible();
  });

  test("예약 작업과 기억은 설정 틀 안에서 그 줄이 골라진 채 열린다", async ({
    page,
  }, testInfo) => {
    test.skip(testInfo.project.name === "mobile", "넓은 화면 사례다");
    for (const [pathname, label] of [
      ["/tasks", "예약 작업"],
      ["/memory", "기억"],
    ] as const) {
      await page.goto(pathname);
      await expect(
        settingsMenu(page).getByRole("link", { name: label }),
      ).toHaveAttribute("aria-current", "page");
    }
  });

  test("외부 서비스 연결은 설정 틀 밖의 「연결」 곳이다", async ({
    page,
  }, testInfo) => {
    test.skip(testInfo.project.name === "mobile", "넓은 화면 사례다");
    await page.goto("/connections");
    await expect(settingsMenu(page)).toHaveCount(0);
    await expect(
      page.getByRole("heading", { name: "외부 서비스 연결", level: 1 }),
    ).toBeVisible();
    await expect(
      page
        .getByRole("navigation", { name: "주요 화면" })
        .getByRole("link", { name: "연결" }),
    ).toHaveAttribute("aria-current", "page");
  });

  test("로그인한 사용자의 데이터 보관 안내는 설정 틀 안에 보이고 로그인 안내가 없다", async ({
    page,
  }, testInfo) => {
    test.skip(testInfo.project.name === "mobile", "넓은 화면 사례다");
    await page.goto("/privacy");
    await expect(
      settingsMenu(page).getByRole("link", { name: "데이터 보관 안내" }),
    ).toHaveAttribute("aria-current", "page");
    await expect(
      page.getByRole("heading", { name: "데이터 보관 안내", level: 1 }),
    ).toBeVisible();
    await expect(
      page.getByRole("link", { name: "로그인 화면으로" }),
    ).toHaveCount(0);
    await expect(page.getByText(/로그인 전에/)).toHaveCount(0);
  });
});

test("「대화로」 는 늘 기본 대화로 간다 @both", async ({ page }) => {
  await page.goto("/settings");
  const back = page.getByRole("link", { name: "대화로" });
  await expect(back).toHaveAttribute("href", "/");
  await back.click();
  await expect(page).toHaveURL(CONVERSATION_URL);
});

test.describe("360px 폭", () => {
  test("/settings 는 묶음 목록만 보이고 줄을 누르면 화면이 열리며 뒤로 가기로 목록에 돌아온다 @both", async ({
    page,
  }) => {
    await page.setViewportSize(NARROW);
    await page.goto("/settings");
    const menu = settingsMenu(page);
    await expect(menu).toBeVisible();
    await expect(page.getByRole("main")).toBeHidden();
    // 휴대폰의 목록 화면에는 지금 화면이 없다.
    await expect(
      menu.getByRole("link", { name: "에이전트", exact: true }),
    ).not.toHaveAttribute("aria-current", "page");
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(NARROW.width);

    await menu.getByRole("link", { name: "예약 작업" }).click();
    await expect(page).toHaveURL(/\/tasks$/);
    await expect(
      page.getByRole("heading", { name: "예약 작업", level: 1 }),
    ).toBeVisible();
    await expect(settingsMenu(page)).toBeHidden();
    await page.getByRole("link", { name: "설정 목록으로" }).click();
    await expect(page).toHaveURL(/\/settings$/);
    await expect(settingsMenu(page)).toBeVisible();
  });
});
