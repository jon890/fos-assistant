import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse, isolatedUser } from "./helpers.ts";
import { messagePages, sliceMessages } from "./message-pages.ts";
import type { Locator, Page, Route } from "../../node_modules/@playwright/test/index.js";

/**
 * 메인 내비게이션의 「할 일」 곳과 점, 「할 일」 화면의 챙기는 할 일과 완료한 일, 「대화에서 보기」 진입을 본다
 * (docs/features/chat/todo-screen/spec.md 의 REQ1-REQ5).
 *
 * <p>챙기는 할 일은 실제 Control Plane 에 저장한다. 완료한 일 응답은 대역으로 준다. 무엇이 줄이 되는지는 backend 통합 테스트
 * (`FinishedWorkServiceTest`)가 본다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile") await page.setViewportSize({ width: 360, height: 780 });
});

const PLACE_LABELS = ["대화", "할 일", "사용 사례", "연결", "설정"];
const SHOPPING = { code: "shopping", name: "쇼핑 담당", icon: null, color: null };

function places(page: Page): Locator {
  return page.getByRole("navigation", { name: "주요 화면" });
}

function todoPlace(page: Page): Locator {
  return places(page).getByRole("link", { name: /^할 일/ });
}

function openSection(page: Page): Locator {
  return page.getByTestId("todo-open");
}

function finishedSection(page: Page): Locator {
  return page.getByTestId("todo-finished");
}

async function addFollowUp(page: Page, title: string, dueAt: string | null = null): Promise<string> {
  const created = await page.request.post("/api/follow-ups", { data: { title, dueAt, waiting: false } });
  expect(created.ok(), await created.text()).toBeTruthy();
  return ((await created.json()) as { id: string }).id;
}

function detail(extra: Record<string, unknown> = {}) {
  return { result: null, errorCode: null, dueAt: null, target: null, acknowledgeNotice: null, lines: [], members: [], ...extra };
}

function finished(key: string, kind: string, day: string, extra: Record<string, unknown> = {}) {
  return {
    key,
    kind,
    state: "DONE",
    finishedAt: `${day}T03:00:00Z`,
    day,
    title: key,
    agent: null,
    detail: detail(),
    chat: null,
    ...extra,
  };
}

async function routeFinished(page: Page, items: unknown[]) {
  await page.route("**/api/finished-work", (route: Route) =>
    route.fulfill({ json: { today: "2026-12-04", from: "2026-11-28", to: "2026-12-04", earlier: false, items } }),
  );
}

test("두 폭 모두 다섯 곳의 둘째가 할 일이고, 열린 할 일이 생기면 점이 붙고 끝내면 오늘 묶음으로 옮겨지며 점이 사라진다", async ({ page, context }, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo"));
  await page.goto("/todo");
  await expect(places(page).getByRole("link")).toHaveText(PLACE_LABELS);
  await expect(todoPlace(page)).toHaveAttribute("aria-current", "page");
  await expect(page.getByRole("heading", { name: "할 일", level: 1 })).toBeVisible();
  await expect(openSection(page)).toContainText("챙기는 할 일이 없어요");
  await expect(finishedSection(page)).toContainText("최근 7일 동안 끝난 일이 없어요");
  await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(0);
  if (testInfo.project.name === "mobile") {
    for (const link of await page.locator("nav[data-tab-bar]").getByRole("link").all())
      expect((await link.boundingBox())!.height, "탭 높이").toBeGreaterThanOrEqual(44);
  }

  await openSection(page).getByRole("button", { name: "할 일 더하기" }).click();
  const dialog = page.getByRole("dialog", { name: "할 일 더하기" });
  await dialog.getByLabel("제목").fill("우유 사기");
  await clickAndWaitForResponse(page, dialog.getByRole("button", { name: "저장" }), "POST", /^\/api\/follow-ups$/);
  const card = openSection(page).getByTestId("follow-up-card");
  await expect(card).toHaveText(/우유 사기/);
  await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
  await expect(todoPlace(page)).toHaveAccessibleName("할 일, 볼 것이 있어요");

  await clickAndWaitForResponse(page, card.getByRole("button", { name: "끝냄" }), "POST", /\/done$/);
  await expect(openSection(page)).toContainText("챙기는 할 일이 없어요");
  await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(0);
  const today = finishedSection(page).getByTestId("finished-day").first();
  await expect(today.getByRole("heading")).toHaveText("오늘");
  await expect(today.getByTestId("finished-row")).toHaveCount(1);
  await expect(today.getByTestId("finished-row")).toContainText("우유 사기");
  await expect(today.getByTestId("finished-state")).toHaveText("끝남");

  // 다른 기기에서 더한 할 일은 화면을 다시 열 때 읽는다. 점은 다른 곳으로 옮겨도 남고, 「할 일」 을 누르면 이 화면이 열린다.
  await addFollowUp(page, "약 챙기기");
  await page.reload();
  await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
  await places(page).getByRole("link", { name: "설정" }).click();
  await expect(page).toHaveURL(/\/settings$/);
  await expect(todoPlace(page).getByTestId("place-dot")).toHaveCount(1);
  await todoPlace(page).click();
  await expect(page).toHaveURL(/\/todo$/);
  await expect(openSection(page).getByTestId("follow-up-card")).toHaveText(/약 챙기기/);
});

test("챙기는 할 일은 열린 할 일만 기한 이른 순으로 보이고, 줄마다 끝냄과 그만둠과 고치기가 있으며 그만두면 오늘 묶음에 그만둠으로 옮겨진다", async ({ page, context }, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo"));
  await addFollowUp(page, "기한 없는 일");
  await addFollowUp(page, "나중 기한", "2099-01-02T09:00:00+09:00");
  await addFollowUp(page, "이른 기한", "2099-01-01T09:00:00+09:00");
  // 받아들이기 전 제안은 같은 목록에 오지만 이 화면에 그리지 않는다.
  await page.route("**/api/follow-ups", async (route: Route) => {
    if (route.request().method() !== "GET") return route.continue();
    const response = await route.fetch();
    const rows = (await response.json()) as Record<string, unknown>[];
    return route.fulfill({
      response,
      json: [...rows, { ...rows[0], id: "0190f5b4-0000-7000-8000-0000000000f9", title: "받기 전 제안", status: "PROPOSED" }],
    });
  });
  await page.goto("/todo");

  const cards = openSection(page).getByTestId("follow-up-card");
  await expect(cards).toHaveCount(3);
  await expect(cards.locator("p.font-medium")).toHaveText(["이른 기한", "나중 기한", "기한 없는 일"]);
  await expect(openSection(page)).not.toContainText("받기 전 제안");
  for (const name of ["끝냄", "그만둠", "고치기"]) await expect(cards.first().getByRole("button", { name })).toBeVisible();

  await clickAndWaitForResponse(page, cards.first().getByRole("button", { name: "그만둠" }), "POST", /\/drop$/);
  await expect(cards).toHaveCount(2);
  const row = finishedSection(page).getByTestId("finished-row");
  await expect(row).toContainText("이른 기한");
  await expect(row.getByTestId("finished-state")).toHaveText("그만둠");
  await row.getByRole("button").click();
  await expect(row.getByTestId("finished-detail")).toContainText("그만뒀어요");
  // 화면에서 직접 더한 할 일은 대화에 자리가 없어 「대화에서 보기」 가 없다.
  await expect(row.getByRole("link", { name: "대화에서 보기" })).toHaveCount(0);
});

test("완료한 일은 날짜 머리로 묶이고 종류와 상태를 보이며, 비서가 한 일과 안의 줄은 다섯 줄을 넘으면 접고 줄을 누르면 펼친다", async ({ page, context }, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "todo"));
  const lines = Array.from({ length: 7 }, (_, i) => ({
    kind: i === 0 ? "APPROVAL" : "AGENT",
    title: i === 0 ? "메일 보내기" : `쓰기 ${i}`,
    target: "Gmail",
    state: "DONE",
    finishedAt: "2026-12-04T02:00:00Z",
  }));
  await routeFinished(page, [
    finished("task:1", "TASK", "2026-12-04", {
      title: null,
      agent: SHOPPING,
      detail: detail({ result: "운동화 세 켤레를 찾았어요.", lines }),
    }),
    finished("approvals:a", "APPROVAL", "2026-12-04", {
      title: "메일 보내기",
      detail: detail({
        target: "Gmail",
        members: [
          { actionId: "a", state: "DONE", label: "a@example.com" },
          { actionId: "b", state: "DONE", label: null },
        ],
      }),
    }),
    ...Array.from({ length: 7 }, (_, i) => finished(`log:${i}`, "AGENT", "2026-12-04", { title: `비서 쓰기 ${i}` })),
    finished("follow-up:f", "FOLLOW_UP", "2026-12-04", { state: "DROPPED", title: "약 챙기기" }),
    finished("approval:u", "APPROVAL", "2026-12-03", {
      state: "UNKNOWN",
      title: "원고 저장",
      detail: detail({ target: "네이버 블로그", acknowledgeNotice: "CONTENT_DRAFT" }),
    }),
    finished("task:2", "TASK", "2026-12-03", { state: "FAILED", title: null, agent: SHOPPING }),
    finished("log:x", "AGENT", "2026-12-02", { state: "UNKNOWN", title: "블로그 글 올리기를 했다" }),
    finished("task:3", "TASK", "2026-12-02", { state: "DROPPED", title: null, agent: SHOPPING }),
  ]);
  await page.goto("/todo");

  const days = finishedSection(page).getByTestId("finished-day");
  await expect(days.getByRole("heading", { level: 3 })).toHaveText(["오늘", "어제", "12월 2일(수)"]);
  const today = days.nth(0);
  // 비서가 한 일 일곱 줄 가운데 다섯 줄만 보이고 다른 종류는 접지 않는다.
  await expect(today.getByTestId("finished-row")).toHaveCount(8);
  await today.getByRole("button", { name: "비서가 한 일 2건 더 보기" }).click();
  await expect(today.getByTestId("finished-row")).toHaveCount(10);

  const rowOf = (key: string) => finishedSection(page).getByTestId("finished-row").filter({ hasText: key });
  const task = finishedSection(page).getByTestId("finished-row").first();
  await expect(task).toContainText("쇼핑 담당에게 맡긴 일");
  await expect(task).toContainText("맡긴 일 · 끝남");
  await task.getByRole("button", { name: /쇼핑 담당에게 맡긴 일/ }).click();
  const taskDetail = task.getByTestId("finished-detail");
  await expect(taskDetail).toContainText("운동화 세 켤레를 찾았어요.");
  await expect(taskDetail.getByTestId("finished-lines").getByRole("listitem")).toHaveCount(5);
  await expect(taskDetail.getByTestId("finished-lines")).toContainText("메일 보내기, Gmail · 했어요");
  await taskDetail.getByRole("button", { name: "2건 더 보기" }).click();
  await expect(taskDetail.getByTestId("finished-lines").getByRole("listitem")).toHaveCount(7);
  await task.getByRole("button", { name: /쇼핑 담당에게 맡긴 일/ }).click();
  await expect(taskDetail).toHaveCount(0);

  // 승인 묶음은 건마다 대상 이름을 보이고, 이름이 없으면 몇 번째인지 보인다.
  const group = finishedSection(page).locator('[data-testid="finished-row"][data-kind="APPROVAL"]').first();
  await group.getByRole("button").click();
  await expect(group.getByTestId("finished-lines")).toHaveText(/a@example\.com · 했어요[\s\S]*2번째 · 했어요/);

  await expect(rowOf("약 챙기기")).toContainText("할 일 · 그만둠");
  await expect(rowOf("원고 저장")).toContainText("승인한 일 · 결과 모름");
  await rowOf("원고 저장").getByRole("button").click();
  await expect(rowOf("원고 저장").getByTestId("finished-detail")).toContainText("원고 저장, 네이버 블로그");
  // 결과 모름은 주인이 확인한 뒤에만 완료한 일에 오므로 직접 확인하라는 안내가 없다(work-tree 설계 「완료 열 넓히기(PR1)」)
  await expect(rowOf("원고 저장").getByTestId("finished-detail")).toContainText("결과를 모르겠어요");
  await expect(rowOf("원고 저장").getByTestId("finished-detail")).not.toContainText("직접 확인");

  const failed = days.nth(1).locator('[data-kind="TASK"]');
  await expect(failed).toContainText("맡긴 일 · 실패");
  await failed.getByRole("button").click();
  await expect(failed.getByTestId("finished-detail")).toContainText("끝내지 못했어요");
  await expect(rowOf("블로그 글 올리기를 했다")).toContainText("비서가 한 일 · 결과 모름");
  await expect(days.nth(2).locator('[data-kind="TASK"]')).toContainText("맡긴 일 · 그만둠");
  // 갈 곳이 없는 줄은 「대화에서 보기」 가 없다.
  await expect(finishedSection(page).getByRole("link", { name: "대화에서 보기" })).toHaveCount(0);
});

const SIZE = 80;
type Row = Record<string, unknown> & { id: number; executionId: number | null; replacesMessageId: number | null };

/** 실제 질문과 답 줄을 본떠 80줄 기록을 만든다. 짝수 줄은 답이고 실행 번호는 9000 + 줄 번호다. */
async function longHistory(page: Page, conversationId: string): Promise<Row[]> {
  const response = await page.request.get(`/api/chat/conversations/${conversationId}/messages/page`);
  expect(response.ok()).toBeTruthy();
  const { messages } = (await response.json()) as { messages: Row[] };
  const user = messages.find((message) => message.role === "USER")!;
  const assistant = messages.find((message) => message.role === "ASSISTANT")!;
  return Array.from({ length: SIZE }, (_, index) => {
    const id = index + 1;
    const answer = id % 2 === 0;
    return {
      ...(answer ? assistant : user),
      id,
      executionId: answer ? 9000 + id : null,
      activity: null,
      replacesMessageId: null,
      reply: null,
      content: `${id}번째 메시지\n\n긴 대화의 한 줄이에요. 화면을 채우려고 문단을 둘 둬요.`,
    };
  });
}

/** 페이지 조회를 기록에서 잘라 준다. 실행 번호 주변(`aroundExecution`)은 그 답의 메시지 주변으로 바꿔 자른다. */
async function servePages(page: Page, conversationId: string, rows: Row[]) {
  const requests: string[] = [];
  await page.route(messagePages(conversationId), async (route: Route) => {
    const url = new URL(route.request().url());
    requests.push(url.search);
    const execution = url.searchParams.get("aroundExecution");
    if (execution !== null) {
      const found = rows.find((row) => row.executionId === Number(execution));
      url.searchParams.delete("aroundExecution");
      url.searchParams.set("around", String(found?.id ?? 0));
    }
    return route.fulfill({ json: sliceMessages(rows, url.toString()) });
  });
  return requests;
}

test("대화에서 보기는 받지 않은 앞 기록의 답을 받아 열고 그 아래 맡긴 일 카드로 가며, 질문 메시지 자리와 카드 없는 답 자리로도 간다", async ({ page }) => {
  const created = await page.request.post("/api/chat", { data: { text: `할 일 화면 진입 ${Date.now()}`, agentCode: "browser" } });
  expect(created.ok()).toBeTruthy();
  const conversationId = ((await created.json()) as { conversationId: string }).conversationId;
  const rows = await longHistory(page, conversationId);
  const requests = await servePages(page, conversationId, rows);
  await page.route(`**/api/chat/conversations/${conversationId}/tasks`, (route: Route) =>
    route.fulfill({
      json: {
        cards: [
          {
            taskId: 10004,
            answerExecutionId: 9004,
            state: "SUCCEEDED",
            agent: SHOPPING,
            startedAt: "2026-12-04T00:00:00Z",
            handoffIds: [],
            approvalIds: [],
            subtasks: [],
            workTitle: null,
            resultMessageId: null,
            resultExecutionId: null,
          },
        ],
        recheckAt: null,
      },
    }),
  );
  await routeFinished(page, [
    finished("task:10004", "TASK", "2026-12-04", {
      title: null,
      agent: SHOPPING,
      chat: { conversationId, executionId: 9004, messageId: null, card: "task:10004" },
    }),
    finished("follow-up:q", "FOLLOW_UP", "2026-12-04", {
      title: "질문 자리 할 일",
      chat: { conversationId, executionId: null, messageId: 7, card: null },
    }),
    finished("log:answer", "AGENT", "2026-12-04", {
      title: "답 자리 쓰기",
      chat: { conversationId, executionId: 9006, messageId: null, card: null },
    }),
  ]);

  await page.goto("/todo");
  const task = finishedSection(page).locator('[data-kind="TASK"]');
  await task.getByRole("button").click();
  await task.getByRole("link", { name: "대화에서 보기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(places(page).getByRole("link", { name: "대화" })).toHaveAttribute("aria-current", "page");
  const card = page.locator('[data-testid="task-card"][data-task-key="task:10004"]');
  await expect(card).toBeInViewport();
  await expect(page.locator('[data-message-id="80"]')).not.toBeInViewport();
  expect(requests.some((search) => search.includes("aroundExecution=9004"))).toBeTruthy();

  await todoPlace(page).click();
  const question = finishedSection(page).locator('[data-kind="FOLLOW_UP"]');
  await question.getByRole("button").click();
  await question.getByRole("link", { name: "대화에서 보기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.locator('[data-message-id="7"]')).toBeInViewport();

  // 카드가 없는 줄은 답 자리로 간다.
  await todoPlace(page).click();
  const write = finishedSection(page).locator('[data-kind="AGENT"]');
  await write.getByRole("button").click();
  await write.getByRole("link", { name: "대화에서 보기" }).click();
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.locator('[data-message-id="6"]')).toBeInViewport();
});

test("다른 사용자의 할 일은 보이지 않고 끝냄, 그만둠, 고치기가 거절되며 그 할 일은 그대로다", async ({ page, context }, testInfo) => {
  const owner = isolatedUser(testInfo, "todo-owner");
  await setSession(context, owner);
  const id = await addFollowUp(page, "주인만의 할 일");

  await setSession(context, isolatedUser(testInfo, "todo-other"));
  await page.goto("/todo");
  await expect(openSection(page)).toContainText("챙기는 할 일이 없어요");
  await expect(page.getByText("주인만의 할 일")).toHaveCount(0);
  for (const action of ["done", "drop"]) {
    const response = await page.request.post(`/api/follow-ups/${id}/${action}`);
    expect(response.status(), action).toBe(404);
  }
  const patched = await page.request.patch(`/api/follow-ups/${id}`, { data: { title: "바꿈", dueAt: null, waiting: false } });
  expect(patched.status()).toBe(404);

  await setSession(context, owner);
  const rows = (await (await page.request.get("/api/follow-ups")).json()) as { id: string; title: string; status: string }[];
  expect(rows.find((row) => row.id === id)).toMatchObject({ title: "주인만의 할 일", status: "OPEN" });
});
