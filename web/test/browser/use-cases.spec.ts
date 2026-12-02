import { expect, test } from "./fixtures.ts";

/**
 * 사용 사례 탭의 범주 칩과 카드 아이콘을 본다(docs/features/chat/single-chat-ui/spec.md REQ5, DECISION55).
 * 묶음 판정은 Control Plane 테스트가 보므로 여기서는 응답을 정해 두고 화면만 본다.
 */

const card = (
  id: string,
  title: string,
  category: string | null,
  icon: string | null,
  connector: [string, string] | null = null,
) => ({
  connectorId: connector?.[0] ?? null,
  connectorTitle: connector?.[1] ?? null,
  id,
  title,
  prompt: `${title} 해 줘`,
  description: `${title} 설명`,
  category,
  icon,
});

const BOARD = {
  available: [
    card("week-weather", "이번 주 날씨 정리", "daily", "cloud-sun"),
    card("reply-needed", "답장할 메일 골라내기", "mail", "inbox", [
      "gmail",
      "Gmail",
    ]),
    card("polish-message", "보낼 글 다듬기", "writing", "wand-sparkles"),
    card("future", "새 범주 사례", "future-kind", "rocket"),
  ],
  connectable: [
    card("holdings-today", "오늘 내 보유 종목 보기", "money", "trending-up", [
      "tossinvest",
      "토스증권",
    ]),
    card("list-drafts", "임시저장 글 둘러보기", "writing", "file-text", [
      "naver-blog",
      "네이버 블로그",
    ]),
  ],
};

// 휴대폰(mobile)과 넓은 화면(desktop) 두 project 가 같은 검사를 돈다.
test("범주 칩으로 범주를 고르면 두 묶음이 함께 좁혀지고 카드마다 아이콘이 보인다", async ({
  page,
}, testInfo) => {
  const width = page.viewportSize()!.width;
    await page.route("**/api/use-cases", (route) =>
      route.fulfill({ json: BOARD }),
    );
    await page.goto("/use-cases");

    const chips = page
      .getByRole("group", { name: "범주" })
      .getByTestId("use-case-category");
    // 카드가 있는 범주만 정한 순서대로, 모르는 범주는 「그 밖」 이다.
    await expect(chips).toHaveText([
      "전체",
      "일상",
      "메일",
      "글쓰기",
      "돈·투자",
      "그 밖",
    ]);
    await expect(chips.first()).toHaveAttribute("aria-pressed", "true");
    const available = page.getByTestId("use-case-available");
    const connectable = page.getByTestId("use-case-connectable");
    await expect(available).toHaveCount(4);
    await expect(connectable).toHaveCount(2);
    await expect(
      page.getByRole("heading", { name: "지금 맡길 수 있어요 4" }),
    ).toBeVisible();
    await expect(connectable.first()).toContainText("토스증권 연결 필요");

    const icons = available.getByTestId("use-case-icon");
    await expect(icons.nth(0)).toHaveAttribute("data-icon", "cloud-sun");
    await expect(icons.nth(1)).toHaveAttribute("data-category", "mail");
    // 모르는 범주와 아이콘은 「그 밖」 과 기본 아이콘이다.
    await expect(icons.nth(3)).toHaveAttribute("data-category", "other");
    await expect(icons.nth(3)).toHaveAttribute("data-icon", "default");
    await expect(available.locator("svg").first()).toBeVisible();
    // 칩 줄이 넘쳐도 화면 전체가 옆으로 밀리지 않는다.
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);
    await page.screenshot({
      path: testInfo.outputPath(`use-cases-all-${width}.png`),
      fullPage: true,
      animations: "disabled",
    });

    await chips.filter({ hasText: "글쓰기" }).click();
    await expect(chips.filter({ hasText: "글쓰기" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    await expect(available).toHaveText([/보낼 글 다듬기/]);
    await expect(connectable).toHaveText([/임시저장 글 둘러보기/]);
    await expect(
      page.getByRole("heading", { name: "연결하면 맡길 수 있어요 1" }),
    ).toBeVisible();
    await page.screenshot({
      path: testInfo.outputPath(`use-cases-writing-${width}.png`),
      fullPage: true,
      animations: "disabled",
    });

    // 한 묶음에만 있는 범주는 다른 묶음의 머리를 그리지 않는다.
    await chips.filter({ hasText: "돈·투자" }).click();
    await expect(available).toHaveCount(0);
    await expect(
      page.getByRole("heading", { name: /지금 맡길 수 있어요/ }),
    ).toHaveCount(0);
    await expect(connectable).toHaveText([/오늘 내 보유 종목 보기/]);

    await chips.filter({ hasText: "전체" }).click();
    await expect(available).toHaveCount(4);
    await expect(connectable).toHaveCount(2);
});

test("범주가 하나뿐이면 칩 줄을 그리지 않는다", async ({ page }) => {
  await page.route("**/api/use-cases", (route) =>
    route.fulfill({
      json: {
        available: [
          card("week-weather", "이번 주 날씨 정리", "daily", "cloud-sun"),
        ],
        connectable: [],
      },
    }),
  );
  await page.goto("/use-cases");
  await expect(page.getByTestId("use-case-available")).toHaveCount(1);
  await expect(page.getByRole("group", { name: "범주" })).toHaveCount(0);
});
