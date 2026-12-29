import { expect, setSession, test } from "./fixtures.ts";
import { clippedText } from "./clipped-text.ts";
import { clearPrimary, usePrimary } from "./helpers.ts";
import { LARGE_TEXT_WAYS } from "./large-text.ts";
import { horizontalOverflow } from "./screens.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 알림 단위 SSE 가 열려 있으면 networkidle 이 오지 않는다. 빈 응답으로 끝낸다.
test.beforeEach(async ({ page }) => {
  await page.route("**/api/notifications/events", (route: Route) =>
    route.fulfill({ status: 200, contentType: "text/event-stream", body: "" }),
  );
  // 검사 사용자의 작업을 모두 지워 목록이 비어 있게 한다.
  const listed = await page.request.get("/api/tasks");
  expect(listed.ok()).toBeTruthy();
  const { tasks } = (await listed.json()) as { tasks: { id: string }[] };
  for (const task of tasks) {
    const removed = await page.request.delete(`/api/tasks/${task.id}`);
    expect(removed.ok()).toBeTruthy();
  }
});

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

async function createTaskByApi(
  page: Page,
  title: string,
  instruction = "오늘 할 일을 정리해 줘",
): Promise<string> {
  const created = await page.request.post("/api/tasks", {
    data: {
      title,
      instruction,
      schedule: { type: "CRON", cron: "0 9 * * *", timeZone: "Asia/Seoul" },
    },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { id: string }).id;
}

test("할 일에 예약 묶음이 있고 예약 목록의 주소는 보드가 길어도 그 묶음이 보이는 자리에서 열린다 @both", async ({
  page,
}) => {
  await test.step("메뉴의 할 일에서 보드 아래에 예약 묶음이 보인다", async () => {
    await page.goto("/");
    await page
      .getByRole("navigation", { name: "주요 화면" })
      .getByRole("link", { name: /^할 일/ })
      .click();
    await expect(page).toHaveURL(/\/todo$/);
    const group = page.getByRole("region", { name: "예약 작업" });
    await expect(group.getByText("아직 예약 작업이 없어요.")).toBeVisible();
    await expect(group.getByRole("link", { name: "새 작업" })).toHaveAttribute(
      "href",
      "/tasks/new",
    );
  });

  await test.step("보드를 늦게 읽어 길어져도 예약 묶음의 제목이 보인다", async () => {
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    const days = ["04", "03", "02", "01"].map((day) => `2026-12-${day}`);
    await page.route(
      (url) => url.pathname === "/api/finished-work",
      async (route: Route) => {
        await held;
        await route.fulfill({
          json: {
            today: "2026-12-04",
            from: "2026-11-28",
            to: "2026-12-04",
            earlier: false,
            items: days.flatMap((day) =>
              Array.from({ length: 8 }, (_, index) => ({
                key: `follow-up:${day}-${index}`,
                kind: "FOLLOW_UP",
                state: "DONE",
                finishedAt: `${day}T03:00:00Z`,
                day,
                title: `끝낸 일 ${index}`,
                agent: null,
                detail: null,
                chat: null,
                files: [],
              })),
            ),
          },
        });
      },
    );
    await page.goto("/tasks");
    const heading = page.getByRole("heading", {
      name: "예약 작업",
      exact: true,
    });
    await expect(page.getByText("아직 예약 작업이 없어요.")).toBeVisible();
    release();
    await expect(page.getByTestId("finished-day")).toHaveCount(days.length);
    await expect(heading).toBeInViewport({ ratio: 1 });
    // 넓은 화면의 메뉴는 위에 떠 있다. 옮긴 자리의 제목이 그 뒤에 숨지 않는다.
    const menu = (await page
      .getByRole("navigation", { name: "주요 화면" })
      .boundingBox())!;
    const box = (await heading.boundingBox())!;
    expect(box.y >= menu.y + menu.height || box.y + box.height <= menu.y).toBe(
      true,
    );
  });
});

test("작업 만들기에 에이전트 칸이 없고 저장한 작업은 기본 비서로 돈다", async ({
  page,
}) => {
  await page.goto("/tasks/new");
  await expect(page.getByLabel("이름", { exact: true })).toBeVisible();
  await expect(page.getByLabel("에이전트", { exact: true })).toHaveCount(0);
  await expect(page.getByLabel("시간대", { exact: true })).toHaveCount(0);
  await expect(page.getByText("한국 시간 기준")).toBeVisible();
  await page.getByLabel("이름", { exact: true }).fill("비서 작업");
  await page.getByLabel("지시", { exact: true }).fill("오늘 할 일을 정리해 줘");
  await page.getByLabel("시각(시:분)").fill("09:00");
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page).toHaveURL(/\/tasks\/[0-9a-f-]{36}$/);

  const id = page.url().split("/").pop();
  const fetched = await page.request.get(`/api/tasks/${id}`);
  expect(fetched.ok()).toBeTruthy();
  // 검사 사용자의 기본 비서는 공통 fixture 가 둔 「browser」 다.
  expect(((await fetched.json()) as { agentCode: string }).agentCode).toBe(
    "browser",
  );
});

test("새 작업을 저장하면 상세로 가고 목록에 시각이 사람 말로 보인다", async ({
  page,
}) => {
  await page.goto("/tasks/new");
  await page.getByLabel("이름", { exact: true }).fill("월간 정리");
  await page
    .getByLabel("지시", { exact: true })
    .fill("이번 달 할 일을 정리해 줘");
  await page
    .getByLabel("시각", { exact: true })
    .selectOption({ label: "매달" });
  await page.getByLabel("날짜(일)").selectOption("1");
  await page.getByLabel("시각(시:분)").fill("09:00");
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page).toHaveURL(/\/tasks\/[0-9a-f-]{36}$/);

  await page.goto("/tasks");
  await expect(page.getByTestId("task-item")).toHaveCount(1);
  await expect(page.getByTestId("task-item")).toContainText("월간 정리");
  await expect(page.getByTestId("task-item")).toContainText("매달 1일 09:00");
});

/** 오늘에서 그만큼 뒤의 한국 날짜다 */
function dayAfter(days: number): string {
  return new Date(Date.now() + days * 86_400_000).toLocaleDateString("sv-SE", {
    timeZone: "Asia/Seoul",
  });
}

/** 화면이 적는 종료일의 월과 일이다 */
function untilText(date: string): string {
  const [, month, day] = date.split("-").map(Number);
  return `${month}월 ${day}일까지`;
}

test("종료일을 골라 만들면 목록과 상세에 보이고, 지난 날은 까닭을 보이며 거절하고, 비우면 계속한다 @both", async ({
  page,
}) => {
  const end = dayAfter(12);
  await page.goto("/tasks/new");
  await page.getByLabel("이름", { exact: true }).fill("약 먹기");
  await page.getByLabel("지시", { exact: true }).fill("약 먹을 때라고 알려 줘");

  await test.step("한 번 하는 작업에는 종료일 칸이 없다", async () => {
    const kind = page.getByLabel("시각", { exact: true });
    await kind.selectOption({ label: "한 번" });
    await expect(page.getByLabel("종료일(선택)")).toHaveCount(0);
    await kind.selectOption({ label: "매일" });
  });

  await test.step("지난 종료일은 저장하지 않고 까닭을 보인다", async () => {
    await page.getByLabel("종료일(선택)").fill(dayAfter(-3));
    await page.getByRole("button", { name: "저장" }).click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "종료일이 이미 지난 날이에요" }),
    ).toBeVisible();
  });

  await test.step("상세와 목록이 언제까지인지 보인다", async () => {
    await page.getByLabel("종료일(선택)").fill(end);
    await page.getByRole("button", { name: "저장" }).click();
    await expect(page).toHaveURL(/\/tasks\/[0-9a-f-]{36}$/);
    await expect(page.getByTestId("task-schedule")).toHaveText(
      `매일 09:00 · ${untilText(end)}`,
    );
    await expect(page.getByLabel("종료일(선택)")).toHaveValue(end);
    expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);
    const detail = page.url();
    await page.goto("/tasks");
    await expect(page.getByTestId("task-item")).toContainText(
      `매일 09:00 · ${untilText(end)}`,
    );
    await page.goto(detail);
  });

  await test.step("비우고 저장하면 종료일이 사라진다", async () => {
    await page.getByLabel("종료일(선택)").fill("");
    await page.getByRole("button", { name: "저장" }).click();
    await expect(page.getByTestId("task-schedule")).toHaveText("매일 09:00");
  });
});

test("끝난 작업은 목록에 끝남으로, 상세에 다시 하는 법과 마지막 실행으로 보인다 @both", async ({
  page,
}) => {
  const id = await createTaskByApi(page, "약 먹기");
  const end = dayAfter(-1);
  const lastFiredAt = `${end}T00:00:00Z`;
  const saved = await (await page.request.get(`/api/tasks/${id}`)).json();
  const ended = {
    ...saved,
    schedule: { ...saved.schedule, endDate: end },
    ended: true,
    nextFireAt: null,
    lastFiredAt,
  };
  await page.route(
    (url) => url.pathname === "/api/tasks",
    (route: Route) =>
      route.fulfill({
        json: { tasks: [ended], dailyUsed: 0, dailyLimit: 48 },
      }),
  );
  await page.route(
    (url) => url.pathname === `/api/tasks/${id}`,
    (route: Route) => route.fulfill({ json: ended }),
  );
  await page.route(
    (url) => url.pathname === `/api/tasks/${id}/runs`,
    (route: Route) =>
      route.fulfill({
        json: [lastFiredAt, `${dayAfter(-2)}T00:00:00Z`].map(
          (scheduledFor, index) => ({
            id: `aaaaaaaa-bbbb-4ccc-8ddd-00000000000${index}`,
            scheduledFor,
            status: "SUCCEEDED",
            reason: null,
            conversationId: null,
            startedAt: scheduledFor,
            finishedAt: scheduledFor,
          }),
        ),
      }),
  );

  await page.goto("/tasks");
  const item = page.getByTestId("task-item");
  await expect(item).toContainText(untilText(end));
  await expect(item.getByText("끝남", { exact: true })).toBeVisible();

  await page.goto(`/tasks/${id}`);
  await expect(page.getByTestId("task-ended")).toContainText(
    "종료일을 뒤로 미루거나 비워 저장해 주세요",
  );
  await expect(page.getByRole("button", { name: "멈추기" })).toHaveCount(0);
  const runs = page.getByTestId("task-run");
  await expect(runs.nth(0)).toContainText("마지막 실행이에요");
  await expect(runs.nth(1)).not.toContainText("마지막 실행이에요");
  expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);
});

test("모델 단계를 골라 저장하면 상세와 API 에 그 단계가 남는다", async ({
  page,
}) => {
  await page.goto("/tasks/new");
  await page.getByLabel("이름", { exact: true }).fill("깊은 정리");
  await page
    .getByLabel("지시", { exact: true })
    .fill("이번 주 할 일을 정리해 줘");
  await page.getByLabel("시각(시:분)").fill("09:00");
  const tier = page.getByLabel("모델 단계", { exact: true });
  // 관리자가 채운 단계는 모델과 강도를 함께 보이고, 비운 단계와 「기본값」 은 이름만 보인다.
  await expect(tier.locator("option")).toHaveText([
    "기본값",
    "Instant · example-fast · low",
    "Medium · example-balanced · medium",
    "High · example-deep · high",
    "Extra High",
    "Pro",
  ]);
  await tier.selectOption("MEDIUM");
  await page.getByRole("button", { name: "저장" }).click();
  await expect(page).toHaveURL(/\/tasks\/[0-9a-f-]{36}$/);

  await expect(page.getByLabel("모델 단계", { exact: true })).toHaveValue(
    "MEDIUM",
  );
  const id = page.url().split("/").pop();
  const fetched = await page.request.get(`/api/tasks/${id}`);
  expect(fetched.ok()).toBeTruthy();
  expect(
    ((await fetched.json()) as { modelTier: string | null }).modelTier,
  ).toBe("MEDIUM");
});

test("단계 목록을 읽지 못하면 모델 단계 선택지가 단계 이름만 보인다", async ({
  page,
}) => {
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers",
    (route) => route.fulfill({ status: 500, json: { code: "INTERNAL_ERROR" } }),
  );
  const tiersRead = page.waitForResponse((response) =>
    response.url().includes("/api/chat/model-tiers"),
  );
  await page.goto("/tasks/new");
  await tiersRead;

  await expect(
    page.getByLabel("모델 단계", { exact: true }).locator("option"),
  ).toHaveText(["기본값", "Instant", "Medium", "High", "Extra High", "Pro"]);
});

test("예약 작업의 지금 실행은 기록을 남기고, 진행 중과 막힌 까닭을 보이며, 멈추면 누를 수 없다 @both", async ({
  context,
  page,
  isolatedMember,
}) => {
  // 작업을 실제로 돌려 작업과 알림이 남는다. 함께 쓰는 사용자의 화면을 재는 검사에 섞이지 않게 따로 만든 사용자로 돈다.
  await setSession(context, isolatedMember);
  const agent = await page.request.post("/api/agents", {
    data: { name: "지금 실행 비서" },
  });
  expect(agent.status()).toBe(201);
  // 작업은 기본 비서로 돈다. 이 사용자는 허용 목록 없이 들어와 만든 에이전트를 기본 비서로 둔다.
  const { code: agentCode } = (await agent.json()) as { code: string };
  await usePrimary(isolatedMember.email, agentCode);
  const id = await createTaskByApi(page, "지금 돌릴 작업");
  const run = page.getByRole("button", { name: "지금 실행" });
  const status = page.getByRole("main").getByRole("status");

  await test.step("누르면 실제로 한 번 돌고 최근 실행에 한 줄이 남으며 다음 예정 시각은 그대로다", async () => {
    const before = await nextFireAt(page, id);
    await page.goto(`/tasks/${id}`);
    await run.click();

    await expect(status).toHaveText(
      /^(실행을 시작했어요|다른 대화가 끝나면 바로 시작해요)/,
    );
    await expect(page.getByTestId("task-run")).toHaveCount(1);
    expect(await nextFireAt(page, id)).toBe(before);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("이미 도는 중이면 진행 중이라고, 상한에 막히면 까닭을 보인다", async () => {
    const answers = [
      { outcome: "ALREADY_RUNNING", reason: null },
      { outcome: "SKIPPED", reason: "DAILY_LIMIT" },
    ];
    await page.route(`**/api/tasks/${id}/runs*`, async (route: Route) => {
      if (route.request().method() !== "POST") return route.fallback();
      await route.fulfill({ status: 202, json: answers.shift() });
    });

    await run.click();
    await expect(status).toHaveText(
      "이미 진행 중이에요. 끝난 뒤 다시 실행할 수 있어요.",
    );
    await run.click();
    await expect(status).toHaveText("하루 실행 횟수를 다 썼어요");
  });

  await test.step("멈추면 누를 수 없고 다시 켜면 실행할 수 있다고 알린다", async () => {
    await page.getByRole("button", { name: "멈추기" }).click();
    await expect(run).toBeDisabled();
    await expect(
      page.getByText("작업을 다시 켜면 지금 실행할 수 있어요."),
    ).toBeVisible();
    await page.getByRole("button", { name: "다시 켜기" }).click();
    await expect(run).toBeEnabled();
  });

  await clearPrimary(isolatedMember.email);
  const removed = await page.request.delete(`/api/agents/${agentCode}`);
  expect(removed.status()).toBe(204);
});

async function nextFireAt(page: Page, id: string): Promise<string | null> {
  const fetched = await page.request.get(`/api/tasks/${id}`);
  expect(fetched.ok()).toBeTruthy();
  return ((await fetched.json()) as { nextFireAt: string | null }).nextFireAt;
}

test("멈추면 멈춤 배지가 생기고 다시 켜면 사라진다", async ({ page }) => {
  const id = await createTaskByApi(page, "아침 요약");
  await page.goto(`/tasks/${id}`);
  await page.getByRole("button", { name: "멈추기" }).click();
  await expect(page.getByText("멈춤", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "다시 켜기" }).click();
  await expect(page.getByRole("button", { name: "멈추기" })).toBeVisible();
  await expect(page.getByText("멈춤", { exact: true })).toHaveCount(0);
});

test("화면을 연 뒤 다른 곳에서 시각이 바뀌면 이름만 고친 저장을 거절하고 쓰던 글을 남긴다", async ({
  page,
}) => {
  const id = await createTaskByApi(page, "아침 요약");
  await page.goto(`/tasks/${id}`);
  const title = page.getByLabel("이름", { exact: true });
  await expect(title).toHaveValue("아침 요약");
  const opened = (await (
    await page.request.get(`/api/tasks/${id}`)
  ).json()) as { contentHash: string };
  const moved = await page.request.put(`/api/tasks/${id}`, {
    data: {
      title: "아침 요약",
      instruction: "오늘 할 일을 정리해 줘",
      schedule: { type: "CRON", cron: "0 7 * * *" },
      baseHash: opened.contentHash,
    },
  });
  expect(moved.ok()).toBeTruthy();

  // 멈추기로 화면이 최신 작업을 다시 받아도 폼은 연 때의 값으로 저장을 판정해야 한다.
  await page.getByRole("button", { name: "멈추기" }).click();
  await expect(page.getByText("멈춤", { exact: true })).toBeVisible();
  await title.fill("고친 이름");
  await page.getByRole("button", { name: "저장" }).click();

  await expect(page.locator("form").getByRole("alert")).toHaveText(
    "그사이 작업이 바뀌었어요. 쓰던 내용을 복사하고 화면을 새로 고쳐 주세요.",
  );
  await expect(title).toHaveValue("고친 이름");
  const stored = (await (
    await page.request.get(`/api/tasks/${id}`)
  ).json()) as { title: string; schedule: { cron: string } };
  expect(stored.title).toBe("아침 요약");
  expect(stored.schedule.cron).toBe("0 7 * * *");
});

test("작업 상세는 저장한 지시를 마크다운으로 보이고 고치는 칸에는 원문을 둔다", async ({
  page,
}) => {
  const id = await createTaskByApi(
    page,
    "메일 정리",
    "## 할 일\n- 새 메일을 읽는다\n- **청구서**를 고른다\n\n## 뺄 것\n- 광고 메일",
  );
  await page.goto(`/tasks/${id}`);
  const view = page.getByTestId("task-instruction-view");
  const input = page.getByLabel("지시", { exact: true });

  await test.step("제목과 목록, 굵은 글로 보인다", async () => {
    await expect(
      view.getByRole("heading", { name: "할 일", exact: true }),
    ).toBeVisible();
    await expect(view.getByRole("listitem")).toHaveText([
      "새 메일을 읽는다",
      "청구서를 고른다",
      "광고 메일",
    ]);
    await expect(view.locator("strong")).toHaveText("청구서");
  });

  await test.step("고치는 칸은 원문이고, 저장해야 보이는 글이 바뀐다", async () => {
    await expect(input).toHaveValue(/^## 할 일\n- 새 메일을 읽는다/);
    await input.fill("## 할 일\n- 영수증만 고른다");
    await expect(view.getByRole("listitem")).toHaveCount(3);
    await page.getByRole("button", { name: "저장" }).click();
    await expect(view.getByRole("listitem")).toHaveText(["영수증만 고른다"]);
  });
});

test("이어서 두 번 고쳐 저장할 수 있다", async ({ page }) => {
  const id = await createTaskByApi(page, "아침 요약");
  await page.goto(`/tasks/${id}`);
  const title = page.getByLabel("이름", { exact: true });
  for (const next of ["첫 이름", "둘째 이름"]) {
    await title.fill(next);
    await page.getByRole("button", { name: "저장" }).click();
    await expect(
      page.getByRole("heading", { name: next, exact: true }),
    ).toBeVisible();
  }
});

test("지우기를 확인하면 목록에서 사라진다", async ({ page }) => {
  const id = await createTaskByApi(page, "지울 작업");
  await page.goto(`/tasks/${id}`);
  await page.getByRole("button", { name: "지우기", exact: true }).click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "지우기", exact: true })
    .click();
  await expect(page).toHaveURL(/\/tasks$/);
  await expect(page.getByText("아직 예약 작업이 없어요.")).toBeVisible();
  await expect(page.getByTestId("task-item")).toHaveCount(0);
});

test("에이전트 행이 사라진 예약 작업은 목록에 지운 에이전트로 보인다", async ({
  page,
}) => {
  await page.route("**/api/tasks", (route: Route) => {
    if (route.request().method() !== "GET") return route.fallback();
    return route.fulfill({
      json: {
        tasks: [
          {
            id: "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
            title: "행 없는 작업",
            agentCode: null,
            agentName: null,
            instruction: "오늘 할 일을 정리해 줘",
            state: "ACTIVE",
            schedule: { type: "CRON", cron: "0 9 * * *", fireAt: null },
            nextFireAt: null,
            lastFiredAt: null,
            conversationMode: "NEW_PER_RUN",
            missedPolicy: "RUN_ONCE",
            notify: "ALWAYS",
            modelTier: null,
            createdAt: "2026-10-01T00:00:00Z",
          },
        ],
        dailyUsed: 1,
        dailyLimit: 48,
      },
    });
  });
  await page.goto("/tasks");
  await expect(page.getByTestId("task-item")).toHaveCount(1);
  await expect(page.getByTestId("task-item")).toContainText("행 없는 작업");
  await expect(page.getByTestId("task-item")).toContainText("지운 에이전트");
});

test("글자를 200% 로 키운 320px 폭에서 긴 작업 제목이 목록과 상세, 지우기 창에서 모두 보이고 단추가 눌린다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 800 });
  const spaced = "매주 월요일 아침에 지난주 메일과 일정을 모아 정리하기";
  const unbroken = "WeeklyReportSummaryForEveryMondayMorning";
  const id = await createTaskByApi(page, unbroken);
  const task = (await (
    await page.request.get(`/api/tasks/${id}`)
  ).json()) as object;
  await page.route(
    (url) => url.pathname === "/api/tasks",
    (route: Route) =>
      route.fulfill({
        json: {
          tasks: [spaced, unbroken].flatMap((title, index) => [
            { ...task, id: `task-${index}`, title },
            {
              ...task,
              id: `watch-${index}`,
              title,
              kind: "WATCH",
              state: "PAUSED",
              dailyRuns: 4,
              lastCheck: null,
            },
          ]),
          dailyUsed: 1,
          dailyLimit: 48,
        },
      }),
  );
  const html = page.locator("html");

  await test.step("목록의 예약 작업과 지켜보는 일", async () => {
    await page.goto("/tasks");
    const list = page.getByTestId("todo-tasks");
    await expect(list.getByTestId("task-item")).toHaveCount(2);
    const toggles = list.getByRole("button", { name: /다시 켜기$/ });
    await expect(toggles).toHaveCount(2);
    // 보통 글자에서는 단추가 제목 옆에 남아 줄이 길어지지 않는다.
    for (const row of await list.getByTestId("watch-item").all()) {
      const link = (await row.getByRole("link").boundingBox())!;
      const button = (await row.getByRole("button").boundingBox())!;
      expect(button.x).toBeGreaterThanOrEqual(link.x + link.width);
    }

    await html.evaluate(LARGE_TEXT_WAYS["글자 200%"]);
    expect(await clippedText(page, '[data-testid="todo-tasks"]')).toEqual([]);
    expect(
      await list.evaluate((group) => group.scrollWidth - group.clientWidth),
    ).toBeLessThanOrEqual(0);
    for (const toggle of await toggles.all()) {
      expect((await toggle.boundingBox())!.height).toBeGreaterThanOrEqual(44);
      await toggle.click({ trial: true });
    }
  });

  await test.step("상세의 제목과 지우기 창", async () => {
    await page.goto(`/tasks/${id}`);
    await expect(page.getByRole("heading", { name: unbroken })).toBeVisible();
    await html.evaluate(LARGE_TEXT_WAYS["글자 200%"]);
    expect(await clippedText(page, '[data-slot="page-head"]')).toEqual([]);
    expect(await horizontalOverflow(page)).toBeLessThanOrEqual(0);

    await page.getByRole("button", { name: "지우기", exact: true }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(dialog).toContainText(unbroken);
    expect(
      await dialog.evaluate((box) => box.scrollWidth - box.clientWidth),
    ).toBeLessThanOrEqual(0);
    await dialog.getByRole("button", { name: "취소" }).click({ trial: true });
  });
});
