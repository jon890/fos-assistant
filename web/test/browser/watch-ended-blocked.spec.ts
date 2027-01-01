import { expect, test } from "./fixtures.ts";

const ENDED_ID = "0190f5b4-0000-7000-8000-00000000d011";
const OPEN_ID = "0190f5b4-0000-7000-8000-00000000d012";
const CONTINUE = "다시 켜면 다음 시각에 그 사이트에 다시 가요.";
const CHANGE_END = "종료일을 뒤로 미루거나 비워 저장한 뒤 다시 켜 주세요.";

function blockedWatch(ended: boolean) {
  return {
    id: ended ? ENDED_ID : OPEN_ID,
    title: ended ? "기한이 지난 지켜보기" : "기한이 남은 지켜보기",
    agentCode: "browser",
    agentName: "비서",
    instruction: "가상 상점의 값을 본다",
    schedule: {
      type: "CRON",
      cron: "0 * * * *",
      fireAt: null,
      endDate: ended ? "2026-12-30" : "2027-01-05",
    },
    missedPolicy: "SKIP",
    notify: "ALWAYS",
    modelTier: null,
    state: "PAUSED",
    ended,
    nextFireAt: null,
    lastFiredAt: null,
    contentHash: "hash",
    instructionUnconfirmed: false,
    instructionFromRequest: false,
    writeTarget: null,
    createdAt: "2026-12-29T00:00:00Z",
    kind: "WATCH",
    dailyRuns: 24,
    lastCheck: {
      checkedAt: "2026-12-30T00:00:00Z",
      state: "가상 접근 제한",
      blocked: true,
    },
  };
}

test("사이트가 막아 멈춘 지켜보기의 종료일이 지나면 다시 켜기만으로 다음 확인을 약속하지 않는다 @both", async ({
  page,
}) => {
  const rows = [blockedWatch(true), blockedWatch(false)];
  const methods: string[] = [];
  await page.route(
    (url) => /^\/api\/tasks(\/[0-9a-f-]{36}(\/\w+)?)?$/.test(url.pathname),
    (route) => {
      methods.push(route.request().method());
      const [, , , id, action] = new URL(route.request().url()).pathname.split(
        "/",
      );
      if (action === "runs") return route.fulfill({ json: [] });
      return route.fulfill({
        json: id
          ? rows.find((row) => row.id === id)
          : { tasks: rows, dailyUsed: 0, dailyLimit: 48 },
      });
    },
  );
  await page.goto("/tasks");
  const watches = page.getByTestId("watch-item");
  await expect(watches).toHaveCount(2);
  const ended = watches.nth(0);
  const open = watches.nth(1);
  await expect(ended).toContainText("종료일이 되어 끝났어요");
  await expect(ended).toContainText("사이트가 접근을 막아 멈췄어요");
  await expect(ended).toContainText(CHANGE_END);
  await expect(ended).not.toContainText(CONTINUE);
  await expect(ended.getByRole("button", { name: /다시 켜기/ })).toBeVisible();
  await expect(open).toContainText(CONTINUE);
  await expect(open).not.toContainText(CHANGE_END);

  await ended.getByRole("link", { name: "기한이 지난 지켜보기" }).click();
  await expect(page.getByTestId("task-ended")).toBeVisible();
  await expect(page.getByText(CHANGE_END, { exact: false })).toBeVisible();
  await expect(page.getByText(CONTINUE, { exact: false })).toHaveCount(0);
  await expect(page.getByLabel("종료일(선택)")).toHaveValue("2026-12-30");
  await expect(page.getByRole("button", { name: "다시 켜기" })).toBeVisible();

  await page.goto(`/tasks/${OPEN_ID}`);
  await expect(page.getByText(CONTINUE, { exact: false })).toBeVisible();
  await expect(page.getByTestId("task-ended")).toHaveCount(0);
  await expect(page.getByText(CHANGE_END, { exact: false })).toHaveCount(0);
  expect(new Set(methods)).toEqual(new Set(["GET"]));
});
