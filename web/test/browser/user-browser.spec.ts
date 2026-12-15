import type { Route } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse, openAdminMenu } from "./helpers.ts";

// 사용자의 「내 브라우저」 화면은 없앴다(handoff-screen 스펙 REQ9). 사용자 쪽 브라우저 칸은 `connections-list.spec.ts` 가 본다.

function json(route: Route, body: unknown, status = 200) {
  return route.fulfill({
    status,
    contentType: "application/json",
    body: JSON.stringify(body),
  });
}

test("관리자는 브라우저 목록에서 켜진 브라우저를 끈다 @both", async ({
  page,
}, testInfo) => {
  const rows = [
    {
      id: 1,
      userId: 11,
      userName: "사용자A",
      status: "RUNNING",
      lastError: null,
      startedAt: "2026-10-07T02:00:00Z",
      lastActiveAt: "2026-10-07T02:30:00Z",
    },
    {
      id: 2,
      userId: 12,
      userName: "사용자B",
      status: "FAILED",
      lastError: "BROWSER_START_FAILED",
      startedAt: null,
      lastActiveAt: null,
    },
  ];
  await page.route("**/api/admin/browsers", (route) => json(route, rows));
  await page.route("**/api/admin/browsers/1/stop", (route) => {
    rows[0]!.status = "STOPPED";
    return json(route, rows[0]);
  });
  await page.goto("/admin/browsers");

  await expect(
    (await openAdminMenu(page, testInfo)).getByRole("link", {
      name: "브라우저",
    }),
  ).toHaveAttribute("aria-current", "page");
  if (testInfo.project.name === "mobile") await page.keyboard.press("Escape");
  const first = page
    .getByTestId("admin-browser")
    .filter({ hasText: "사용자A" });
  const second = page
    .getByTestId("admin-browser")
    .filter({ hasText: "사용자B" });
  await expect(first.getByText("켜져 있어요")).toBeVisible();
  await expect(
    second.getByText("오류 코드 BROWSER_START_FAILED"),
  ).toBeVisible();

  await clickAndWaitForResponse(
    page,
    first.getByRole("button", { name: "끄기" }),
    "POST",
    /^\/api\/admin\/browsers\/1\/stop$/,
  );
  await expect(first.getByText("꺼져 있어요")).toBeVisible();
  await expect(first.getByRole("button", { name: "끄기" })).toHaveCount(0);
});
