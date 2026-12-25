import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 설정 「알림」 화면의 조용한 시간을 본다(docs/features/proactive/attention/spec.md 의 REQ11).
// `/api/push/*` 와 `/api/briefing` 은 route 로 대역한다. 저장과 보내기를 멈추는 일은 Control Plane 테스트가 본다.

type QuietHours = { enabled: boolean; start: string; end: string };

const DEFAULT: QuietHours = { enabled: true, start: "22:00", end: "07:00" };
const SAVE_FAILED =
  "조용한 시간을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

/** 서버의 조용한 시간을 대역한다. `beforePut` 이 응답을 직접 보냈으면 참을 돌려주고, 그때는 저장하지 않는다. */
async function fakeServer(
  page: Page,
  options: {
    initial?: QuietHours;
    beforePut?: (route: Route) => Promise<boolean>;
  } = {},
) {
  const puts: QuietHours[] = [];
  let current = options.initial ?? DEFAULT;
  await page.route("**/api/push/config", (route: Route) =>
    route.fulfill({ json: { enabled: false, publicKey: null } }),
  );
  await page.route("**/api/push/devices", (route: Route) =>
    route.fulfill({ json: [] }),
  );
  await page.route("**/api/briefing", (route: Route) =>
    route.fulfill({
      json: {
        enabled: true,
        time: "07:00",
        nextFireAt: null,
        instruction: null,
        connectors: [],
        webServices: [],
      },
    }),
  );
  await page.route("**/api/push/settings", async (route: Route) => {
    if (route.request().method() === "PUT") {
      const { quietHours } = route.request().postDataJSON() as {
        quietHours: QuietHours;
      };
      puts.push(quietHours);
      if (await options.beforePut?.(route)) return;
      current = quietHours;
    }
    await route.fulfill({ json: { quietHours: current } });
  });
  return puts;
}

function parts(page: Page) {
  const section = page.getByRole("region", { name: "조용한 시간" });
  return {
    section,
    toggle: section.getByRole("switch", { name: "조용한 시간 쓰기" }),
    start: section.getByLabel("시작(한국 시간)"),
    end: section.getByLabel("끝(한국 시간)"),
    save: section.getByRole("button", { name: "저장", exact: true }),
    alert: section.getByRole("alert"),
    status: section.getByRole("status"),
  };
}

test("조용한 시간의 처음 값과 바꾼 시각, 같은 시각의 거절, 끄고 켜기가 화면과 저장에 맞게 보인다 @both", async ({
  page,
}) => {
  await test.step("처음 값은 켜짐과 22:00~07:00 이고 화면 맨 아래에 가로로 넘치지 않게 보인다", async () => {
    await fakeServer(page);
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await expect(quiet.toggle).toBeChecked();
    await expect(quiet.start).toHaveValue("22:00");
    await expect(quiet.end).toHaveValue("07:00");
    await expect(quiet.section).toContainText(
      "오후 10시부터 다음 날 오전 7시까지 조용해요. 아침 브리핑처럼 아침에 볼 것은 끝나는 시각 뒤에 보내요.",
    );
    const devices = page.getByRole("region", { name: "알림을 받는 기기" });
    await expect(devices).toBeVisible();
    const above = (await devices.boundingBox())!;
    const start = (await quiet.start.boundingBox())!;
    const end = (await quiet.end.boundingBox())!;
    expect(start.y).toBeGreaterThan(above.y + above.height);
    // 시작과 끝은 휴대폰 폭에서도 한 줄에 나란히 놓인다.
    expect(end.y).toBe(start.y);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("시각을 바꿔 저장하면 자정을 넘는 시간이 저장되고 다시 열어도 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const puts = await fakeServer(page);
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.start.fill("23:00");
    await quiet.end.fill("09:00");
    // 브리핑 알림이 늦어지는 것을 저장하기 전에 알린다.
    await expect(quiet.section).toContainText(
      "오후 11시부터 다음 날 오전 9시까지 조용해요. 아침 브리핑은 오전 7시에 대화에 남고, 알림은 오전 9시에 와요.",
    );
    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");
    expect(puts).toEqual([{ enabled: true, start: "23:00", end: "09:00" }]);

    // 저장한 뒤 다시 바꾸면 저장했다는 말이 사라진다.
    await quiet.end.fill("08:00");
    await expect(quiet.status).toHaveCount(0);

    await page.reload();
    await expect(quiet.start).toHaveValue("23:00");
    await expect(quiet.end).toHaveValue("09:00");
  });

  await test.step("자정을 넘지 않는 낮 시간도 저장하고 다음 날이라고 쓰지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const puts = await fakeServer(page);
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.start.fill("13:00");
    await quiet.end.fill("15:00");
    await expect(quiet.section).toContainText(
      "오후 1시부터 오후 3시까지 조용해요.",
    );
    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");
    expect(puts).toEqual([{ enabled: true, start: "13:00", end: "15:00" }]);
  });

  await test.step("시작과 끝이 같으면 까닭을 보이고 저장을 막으며 고치면 풀린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const puts = await fakeServer(page);
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.end.fill("22:00");
    // 이 기기를 등록하지 않아 화면에 없는 "그만 받기" 단추를 가리키지 않는다.
    await expect(quiet.alert).toHaveText("시작과 끝을 다르게 정해 주세요.");
    await expect(quiet.start).toHaveAttribute("aria-invalid", "true");
    await expect(quiet.end).toHaveAttribute("aria-invalid", "true");
    await expect(quiet.save).toBeDisabled();
    // 단추가 잠겨도 Enter 로 보내지 못한다.
    await quiet.end.press("Enter");

    await quiet.end.fill("08:00");
    await expect(quiet.alert).toHaveCount(0);
    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");
    expect(puts).toEqual([{ enabled: true, start: "22:00", end: "08:00" }]);
  });

  await test.step("끄면 시각 칸이 잠기고 정한 시각은 남으며 다시 켜면 그 시각을 쓴다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const initial = { enabled: true, start: "23:30", end: "06:30" };
    const puts = await fakeServer(page, { initial });
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.toggle.click();
    await expect(quiet.start).toBeDisabled();
    await expect(quiet.end).toBeDisabled();
    await expect(quiet.start).toHaveValue("23:30");
    await expect(quiet.section).toContainText("밤에도 알림이 바로 와요.");
    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");

    await page.reload();
    await expect(quiet.toggle).not.toBeChecked();
    await quiet.toggle.click();
    await expect(quiet.start).toBeEnabled();
    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");
    expect(puts).toEqual([{ ...initial, enabled: false }, initial]);
  });
});

test("조용한 시간을 저장하거나 읽는 일이 늦거나 실패해도 고른 시각을 지키고 알린다", async ({
  page,
}) => {
  await test.step("저장하는 동안 단추가 저장하는 중으로 바뀌고 다시 눌리지 않는다", async () => {
    const gate = Promise.withResolvers<void>();
    const puts = await fakeServer(page, {
      beforePut: async () => {
        await gate.promise;
        return false;
      },
    });
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.end.fill("08:00");
    await quiet.save.click();
    await expect(
      quiet.section.getByRole("button", { name: "저장하는 중" }),
    ).toBeDisabled();
    // 단추가 잠긴 동안 Enter 로도 두 번 보내지 못한다.
    await quiet.end.press("Enter");
    gate.resolve();
    await expect(quiet.status).toHaveText("저장했어요");
    expect(puts).toHaveLength(1);
  });

  await test.step("저장에 실패하면 고른 시각을 칸에 두고 알리며 다시 저장하면 안내가 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let attempts = 0;
    const puts = await fakeServer(page, {
      beforePut: async (route) => {
        attempts += 1;
        if (attempts > 1) return false;
        await route.fulfill({
          status: 500,
          json: { code: "INTERNAL_ERROR", message: "internal" },
        });
        return true;
      },
    });
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.start.fill("23:00");
    await quiet.save.click();
    await expect(quiet.alert).toHaveText(SAVE_FAILED);
    await expect(quiet.start).toHaveValue("23:00");
    await expect(quiet.status).toHaveCount(0);

    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");
    await expect(quiet.alert).toHaveCount(0);
    expect(puts).toHaveLength(2);
  });

  await test.step("서버가 값을 거절해도 저장하지 못했다고 알리고 고른 시각을 남긴다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeServer(page, {
      beforePut: async (route) => {
        await route.fulfill({
          status: 400,
          json: {
            code: "VALIDATION_FAILED",
            message: "start and end must differ",
          },
        });
        return true;
      },
    });
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.end.fill("08:00");
    await quiet.save.click();
    await expect(quiet.alert).toHaveText(SAVE_FAILED);
    await expect(quiet.end).toHaveValue("08:00");
  });

  await test.step("시각 칸을 비운 채 끄면 저장된 시각으로 되돌려 끈다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const puts = await fakeServer(page);
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await quiet.start.fill("");
    await quiet.toggle.click();
    await expect(quiet.start).toHaveValue("22:00");
    await quiet.save.click();
    await expect(quiet.status).toHaveText("저장했어요");
    expect(puts).toEqual([{ ...DEFAULT, enabled: false }]);
  });

  await test.step("조용한 시간을 읽지 못하면 값을 꾸며 보이지 않고 다시 읽기를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeServer(page);
    let reads = 0;
    await page.route("**/api/push/settings", async (route: Route) => {
      reads += 1;
      if (reads > 1) return route.fallback();
      await route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "internal" },
      });
    });
    await page.goto("/settings/notifications");
    const quiet = parts(page);
    await expect(quiet.alert).toContainText("조용한 시간을 읽지 못했어요.");
    await expect(quiet.toggle).toHaveCount(0);
    await quiet.section.getByRole("button", { name: "다시 읽기" }).click();
    await expect(quiet.start).toHaveValue("22:00");
  });
});
