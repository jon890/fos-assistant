import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 설정 「아침 브리핑」 이 켜짐과 시각을 보이고 바꾼 값을 저장한다(docs/features/chat/single-chat-ui/spec.md 의 REQ11).
// `/api/briefing` 은 route 로 대역한다. 일정 계산과 저장은 Control Plane 통합 테스트(BriefingSchedulesTest)가 본다.

type Setting = {
  enabled: boolean;
  time: string;
  timezone: string;
  nextFireAt: string | null;
};

async function fakeBriefing(page: Page, initial: Setting) {
  const saved: Array<{ enabled: boolean; time: string }> = [];
  let current = initial;
  await page.route("**/api/briefing", async (route: Route) => {
    if (route.request().method() === "PUT") {
      const body = route.request().postDataJSON() as {
        enabled: boolean;
        time: string;
      };
      saved.push(body);
      current = {
        ...current,
        ...body,
        nextFireAt: body.enabled ? "2026-12-01T23:30:00Z" : null,
      };
    }
    await route.fulfill({ json: current });
  });
  return saved;
}

const DEFAULT: Setting = {
  enabled: true,
  time: "07:00",
  timezone: "Asia/Seoul",
  nextFireAt: "2026-11-30T22:00:00Z",
};

test("아침 브리핑이 켜짐과 07:00 으로 보이고 08:30 으로 바꿔 저장한다", async ({
    page,
  }) => {
    const saved = await fakeBriefing(page, DEFAULT);

    await page.goto("/settings/briefing");

    await expect(page.getByRole("heading", { name: "아침 브리핑" })).toBeVisible();
    await expect(page.getByRole("switch", { name: "아침 브리핑 받기" })).toBeChecked();
    await expect(page.getByLabel("시각(한국 시간)")).toHaveValue("07:00");
    await page.getByLabel("시각(한국 시간)").fill("08:30");
    await page.getByRole("button", { name: "저장" }).click();

    await expect(page.getByRole("main").getByRole("status")).toHaveText("저장했어요");
    expect(saved).toEqual([{ enabled: true, time: "08:30" }]);
  });

test("끄고 저장하면 꺼짐으로 보내고 다음 브리핑 안내가 사라진다", async ({ page }) => {
  const saved = await fakeBriefing(page, DEFAULT);

  await page.goto("/settings/briefing");
  await expect(page.getByText(/다음 브리핑:/)).toBeVisible();
  await page.getByRole("switch", { name: "아침 브리핑 받기" }).click();
  await page.getByRole("button", { name: "저장" }).click();

  await expect(page.getByRole("main").getByRole("status")).toHaveText("저장했어요");
  expect(saved).toEqual([{ enabled: false, time: "07:00" }]);
  await expect(page.getByText(/다음 브리핑:/)).toHaveCount(0);
});

test("설정 목록에 「아침 브리핑」 줄이 있다", async ({ page }) => {
  await fakeBriefing(page, DEFAULT);

  await page.goto("/settings");

  await expect(page.getByRole("link", { name: "아침 브리핑" })).toBeVisible();
});
