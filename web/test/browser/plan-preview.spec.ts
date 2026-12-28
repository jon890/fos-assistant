import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 맡기기 전 「이렇게 할게요」 계획 카드를 본다(docs/features/agent/plan-preview/spec.md 의 REQ1, REQ3 부터 REQ9, REQ14 부터 REQ16).
 * 카드 목록과 시작 API 는 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 360px 로 줄여 본다.
 */

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 대화 번호와 답의 실행 번호를 돌려준다. */
async function createConversation(page: Page, text: string) {
  const created = await page.request.post("/api/chat", {
    data: { text, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const conversationId = ((await created.json()) as { conversationId: string })
    .conversationId;
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as {
    messages: { id: number; role: string; executionId: number | null }[];
  };
  const answer = messages.find((message) => message.role === "ASSISTANT");
  expect(answer?.executionId).toBeTruthy();
  return {
    conversationId,
    executionId: answer?.executionId as number,
    answerId: answer?.id as number,
  };
}

const QUESTIONS = [
  {
    key: "budget",
    label: "예산(1박)",
    chips: ["20만 원까지", "30만 원까지", "상관없음"],
  },
  { key: "room", label: "방", chips: ["한 방 4인", "방 둘", "상관없음"] },
];

const STEPS = [
  {
    subtaskId: 88,
    name: "숙소 찾고 비교하기",
    summary: "후보 숙소를 모아 값과 위치를 비교한다",
  },
  {
    subtaskId: 89,
    name: "예약 직전까지 진행",
    summary: "고른 숙소의 결제 화면 앞까지 간다",
  },
];

const HOUR = 60 * 60 * 1000;

/** 서버 `TaskCardView` 모양의 계획 카드다. 기본은 방금 만든 「시작 전」 계획이다 */
function planCard(
  answerExecutionId: number,
  plan: Partial<NonNullable<TaskCard["plan"]>> = {},
) {
  const plannedAt = new Date(Date.now() - 60_000).toISOString();
  return taskCardFixture({
    workId: 88,
    answerExecutionId,
    state: "PLAN",
    agent: SHOPPING,
    startedAt: plannedAt,
    workTitle: "강릉 1박 숙소",
    asks: [],
    plan: {
      state: "PLANNED",
      plannedAt,
      expiresAt: new Date(Date.parse(plannedAt) + 24 * HOUR).toISOString(),
      questions: QUESTIONS,
      known: ["다음 주 토요일", "가족 넷"],
      steps: STEPS,
      ...plan,
    },
  });
}

/** 시작한 뒤의 큰 작업 카드다. 같은 일 번호라 같은 자리에서 바뀐다 */
function startedCard(answerExecutionId: number, conditions: string): TaskCard {
  type Line = TaskCard["subtasks"][number];
  const line = (
    subtaskId: number,
    name: string,
    state: Line["state"],
  ): Line => ({
    subtaskId,
    offerIds: [],
    lastStepAt: null,
    name,
    agent: SHOPPING,
    state,
    progress: null,
    handoffIds: [],
    approvalIds: [],
    asks: [],
    report: null,
    stepCount: 0,
  });
  return {
    ...planCard(answerExecutionId),
    state: "RUNNING",
    plan: null,
    conditions,
    subtasks: [
      line(88, STEPS[0].name, "RUNNING"),
      line(89, STEPS[1].name, "WAITING_PREVIOUS"),
    ],
  };
}

/** 카드 목록을 대역한다 */
async function routeTasks(
  page: Page,
  conversationId: string,
  cards: () => unknown[],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({ json: { cards: cards(), recheckAt: null } }),
  );
}

function planOf(page: Page): Locator {
  return page.getByTestId("plan-card");
}

test("계획 카드는 조건 정하기와 단계를 보이고, 조건을 다 골라야 보낼 수 있으며, 시작하면 같은 자리에서 조건 줄이 있는 큰 작업 카드가 된다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `숙소 계획 ${Date.now()}`,
  );
  let cards: unknown[] = [planCard(executionId)];
  await routeTasks(page, conversationId, () => cards);
  const starts: unknown[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/88/start`,
    (route: Route) => {
      starts.push(route.request().postDataJSON());
      cards = [
        startedCard(
          executionId,
          "다음 주 토요일, 가족 넷, 예산(1박) 25만 원, 방 한 방 4인",
        ),
      ];
      return route.fulfill({ json: cards[0] });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  const plan = planOf(page);
  await expect(plan.getByTestId("plan-card-head")).toHaveText("이렇게 할게요");
  await expect(plan.getByTestId("plan-card-state")).toHaveText("시작 전");
  await expect(plan.getByTestId("plan-card-known")).toHaveText(
    "조건: 다음 주 토요일, 가족 넷",
  );
  // 조건 단계가 1번이고 그 뒤 단계가 2, 3번이다(REQ3)
  await expect(plan.getByTestId("plan-step")).toHaveCount(3);
  await expect(plan.getByTestId("plan-step").nth(0)).toContainText(
    "조건 정하기",
  );
  await expect(plan.getByTestId("plan-step").nth(1)).toContainText(
    "숙소 찾고 비교하기",
  );
  await expect(plan.getByTestId("plan-step").nth(2)).toContainText(
    "예약 직전까지 진행",
  );
  await expect(plan.getByTestId("plan-question")).toHaveCount(2);
  // 시작 전 계획은 위 막대의 맡긴 일과 확인할 일로 세지 않는다(DECISION16)
  await expect(page.getByTestId("task-progress")).toHaveCount(0);
  const start = plan.getByRole("button", { name: "조건 보내기" });
  await expect(start).toBeDisabled();
  // 360px 폭에서도 칩과 단추가 화면 밖으로 넘치지 않는다
  expect(
    await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    ),
  ).toBeLessThanOrEqual(0);
  await page.screenshot({ path: testInfo.outputPath("plan-card-open.png") });

  // 칩은 고른 뒤 바꿀 수 있고 마지막 값만 고른 상태다(REQ6)
  const budget = plan.locator('[data-question-key="budget"]');
  await budget.getByRole("button", { name: "20만 원까지" }).click();
  await budget.getByRole("button", { name: "30만 원까지" }).click();
  await expect(
    budget.getByRole("button", { name: "30만 원까지" }),
  ).toHaveAttribute("aria-pressed", "true");
  await expect(
    budget.getByRole("button", { name: "20만 원까지" }),
  ).toHaveAttribute("aria-pressed", "false");
  // 직접 입력하면 칩 고르기가 풀린다(REQ4)
  await budget
    .getByRole("textbox", { name: "예산(1박) 직접 입력" })
    .fill("25만 원");
  await expect(
    budget.getByRole("button", { name: "30만 원까지" }),
  ).toHaveAttribute("aria-pressed", "false");
  // 방 질문을 고르지 않으면 누를 수 없다
  await expect(start).toBeDisabled();
  await plan
    .locator('[data-question-key="room"]')
    .getByRole("button", { name: "한 방 4인" })
    .click();
  await expect(start).toBeEnabled();

  await start.click();
  const work = page.locator(
    '[data-testid="task-card"][data-task-key="work:88"]',
  );
  await expect(work.getByTestId("work-conditions")).toHaveText(
    "조건: 다음 주 토요일, 가족 넷, 예산(1박) 25만 원, 방 한 방 4인",
  );
  await expect(work.getByTestId("work-subtask-name")).toHaveText([
    STEPS[0].name,
    STEPS[1].name,
  ]);
  await expect(planOf(page)).toHaveCount(0);
  expect(starts).toHaveLength(1);
  expect(starts[0]).toMatchObject({
    choices: { budget: "25만 원", room: "한 방 4인" },
  });
  expect(typeof (starts[0] as { plannedAt: unknown }).plannedAt).toBe("string");
  await page.screenshot({ path: testInfo.outputPath("plan-card-started.png") });
});

test("조건을 갖춘 새 계획은 시작 단추 없이 이미 시작한 단계와 고칠게요를 보인다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `조건 다 있는 계획 ${Date.now()}`,
  );
  const original = planCard(executionId, { state: "STARTED", questions: [] });
  await routeTasks(page, conversationId, () => [
    {
      ...startedCard(executionId, "다음 주 토요일, 가족 넷"),
      plan: original.plan,
    },
  ]);
  await page.goto(`/chat/${conversationId}`);

  const plan = planOf(page);
  await expect(plan.getByTestId("plan-card-state")).toHaveText("시작했어요");
  await expect(plan.getByTestId("plan-step")).toHaveCount(2);
  await expect(plan.getByTestId("plan-question")).toHaveCount(0);
  await expect(plan.getByRole("button", { name: "고칠게요" })).toBeEnabled();
  await expect(
    plan.getByRole("button", { name: /시작|진행하기|조건 보내기/ }),
  ).toHaveCount(0);
  await expect(
    page.getByRole("button", { name: "맡긴 일 메뉴" }),
  ).toBeVisible();
});

test("고르던 조건 값은 화면에만 있어 새로 고치면 고르지 않은 상태다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `고르던 값 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [planCard(executionId)]);
  await page.goto(`/chat/${conversationId}`);
  const chip = planOf(page)
    .locator('[data-question-key="room"]')
    .getByRole("button", { name: "방 둘" });
  await chip.click();
  await expect(chip).toHaveAttribute("aria-pressed", "true");
  await page.reload();
  await expect(
    planOf(page)
      .locator('[data-question-key="room"]')
      .getByRole("button", { name: "방 둘" }),
  ).toHaveAttribute("aria-pressed", "false");
});

test("시작 API 가 계획이 바뀌었다고 거절하면 카드 안에 까닭을 보이고 카드를 다시 읽는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `바뀐 계획 ${Date.now()}`,
  );
  let reads = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) => {
      reads += 1;
      return route.fulfill({
        json: {
          cards: [planCard(executionId, { questions: [] })],
          recheckAt: null,
        },
      });
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/88/start`,
    (route: Route) =>
      route.fulfill({
        status: 409,
        json: { code: "PLAN_CHANGED", message: "x" },
      }),
  );
  await page.goto(`/chat/${conversationId}`);
  await expect(planOf(page)).toBeVisible();
  const before = reads;
  await planOf(page).getByRole("button", { name: "진행하기" }).click();
  await expect(planOf(page).getByTestId("plan-card-notice")).toHaveText(
    "계획이 바뀌었어요. 바뀐 계획을 보고 다시 눌러 주세요.",
  );
  await expect.poll(() => reads).toBeGreaterThan(before);
});

/** 시작을 하루 한도로 거절하는 계획 카드를 열고 「진행하기」 를 누른다. `expiresAt` 은 그 계획이 접히는 시각이다 */
async function startOverQuota(page: Page, expiresAt: number) {
  const { conversationId, executionId } = await createConversation(
    page,
    `한도를 다 쓴 계획 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [
    planCard(executionId, {
      questions: [],
      expiresAt: new Date(expiresAt).toISOString(),
    }),
  ]);
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/88/start`,
    (route: Route) =>
      route.fulfill({
        status: 409,
        json: { code: "SHARED_QUOTA_EXHAUSTED", message: "x" },
      }),
  );
  await page.goto(`/chat/${conversationId}`);
  const start = planOf(page).getByRole("button", { name: "진행하기" });
  await start.click();
  return start;
}

test("시작 API 가 하루 한도를 다 썼다고 거절하면 카드 안에 다시 시작할 수 있는 때를 보이고 카드를 남긴다", async ({
  page,
}) => {
  // 25시간 뒤에 접히면 언제 돌려도 다음 0시 뒤까지 남는다
  const start = await startOverQuota(page, Date.now() + 25 * HOUR);
  await expect(planOf(page).getByTestId("plan-card-notice")).toHaveText(
    "오늘 공용 사용량을 다 썼어요. 내일 0시부터 다시 시작할 수 있어요.",
  );
  await expect(planOf(page).getByTestId("plan-card-state")).toHaveText(
    "시작 전",
  );
  await expect(start).toBeEnabled();
});

test("한도를 다 썼는데 계획이 0시 전에 접히면 0시 뒤에 다시 부탁해 달라고 알린다", async ({
  page,
}) => {
  // 다음 한국 시간 0시에 접힌다. 한국 시간은 UTC 보다 9시간 앞서고 서머 타임이 없다
  const day = 24 * HOUR;
  const nextMidnight =
    (Math.floor((Date.now() + 9 * HOUR) / day) + 1) * day - 9 * HOUR;
  await startOverQuota(page, nextMidnight);
  await expect(planOf(page).getByTestId("plan-card-notice")).toHaveText(
    "오늘 공용 사용량을 다 썼어요. 이 계획은 0시 전에 닫히니 내일 0시 뒤에 다시 부탁해 주세요.",
  );
});

test("고칠게요는 입력창에 고쳐 달라는 글을 넣고 그 답을 집으며, 보내면 보낼 때 고르던 조건이 함께 간다", async ({
  page,
}) => {
  const { conversationId, executionId, answerId } = await createConversation(
    page,
    `계획 고치기 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [planCard(executionId)]);
  const sent: Record<string, unknown>[] = [];
  await page.route("**/api/chat/stream", (route: Route) => {
    sent.push(route.request().postDataJSON() as Record<string, unknown>);
    // 실제 turn 은 열지 않는다. 보낸 본문만 본다.
    return route.fulfill({
      status: 400,
      json: { code: "VALIDATION_FAILED", message: "검사용 거절" },
    });
  });
  await page.goto(`/chat/${conversationId}`);

  const plan = planOf(page);
  await plan
    .locator('[data-question-key="budget"]')
    .getByRole("button", { name: "30만 원까지" })
    .click();
  await plan.getByRole("button", { name: "고칠게요" }).click();
  const box = page.getByRole("textbox", { name: "메시지" });
  await expect(box).toHaveValue("계획을 이렇게 고쳐 줘: ");
  await expect(box).toBeFocused();
  // 커서가 글 끝에 있다(REQ8)
  expect(
    await box.evaluate(
      (element: HTMLTextAreaElement) => element.selectionStart,
    ),
  ).toBe("계획을 이렇게 고쳐 줘: ".length);
  await expect(page.getByTestId("reply-chip")).toContainText("강릉 1박 숙소");

  // 누른 뒤 칩을 바꾸면 보낼 때의 값이 간다
  await plan
    .locator('[data-question-key="budget"]')
    .getByRole("button", { name: "20만 원까지" })
    .click();
  await box.click();
  await box.press("End");
  await box.pressSequentially("비교는 한 곳만 해 줘");
  await box.press("Enter");
  await expect.poll(() => sent.length).toBe(1);
  expect(sent[0]).toMatchObject({
    text: "계획을 이렇게 고쳐 줘: 비교는 한 곳만 해 줘",
    reply: { messageId: answerId },
    planWorkId: 88,
    planChoices: [{ label: "예산(1박)", value: "20만 원까지" }],
  });
});

test("한 답에 계획이 둘이면 고칠게요를 누른 계획의 번호가 간다", async ({
  page,
}) => {
  const { conversationId, executionId, answerId } = await createConversation(
    page,
    `계획 둘 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [
    planCard(executionId),
    { ...planCard(executionId), workId: 89, workTitle: "속초 1박 숙소" },
  ]);
  const sent: Record<string, unknown>[] = [];
  await page.route("**/api/chat/stream", (route: Route) => {
    sent.push(route.request().postDataJSON() as Record<string, unknown>);
    return route.fulfill({
      status: 400,
      json: { code: "VALIDATION_FAILED", message: "검사용 거절" },
    });
  });
  await page.goto(`/chat/${conversationId}`);

  await page.getByRole("button", { name: "고칠게요" }).nth(1).click();
  await expect(page.getByTestId("reply-chip")).toContainText("속초 1박 숙소");
  const box = page.getByRole("textbox", { name: "메시지" });
  await box.pressSequentially("비교는 한 곳만 해 줘");
  await box.press("Enter");
  await expect.poll(() => sent.length).toBe(1);
  expect(sent[0]).toMatchObject({
    reply: { messageId: answerId },
    planWorkId: 89,
    planChoices: [],
  });
});

test("24시간이 지난 계획과 접힌 계획은 시작하지 않았어요 한 줄이고 단추가 없다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `지난 계획 ${Date.now()}`,
  );
  const plannedAt = new Date(Date.now() - 25 * HOUR).toISOString();
  await routeTasks(page, conversationId, () => [
    planCard(executionId, {
      plannedAt,
      expiresAt: new Date(Date.now() - HOUR).toISOString(),
    }),
  ]);
  await page.goto(`/chat/${conversationId}`);
  const plan = planOf(page);
  await expect(plan).toHaveAttribute("data-plan-look", "folded");
  await expect(plan).toHaveText("시작하지 않았어요");
  await expect(plan.getByRole("button")).toHaveCount(0);
});

test("화면을 열어 둔 채 기한이 오면 새로 고치지 않아도 접힌다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `곧 접힐 계획 ${Date.now()}`,
  );
  // 실제 시간을 기다리지 않고 시계를 넘긴다(rule-59).
  const now = Date.now();
  await page.clock.install({ time: now });
  await routeTasks(page, conversationId, () => [
    planCard(executionId, {
      expiresAt: new Date(now + 10 * 60_000).toISOString(),
    }),
  ]);
  await page.goto(`/chat/${conversationId}`);
  await expect(planOf(page)).toHaveAttribute("data-plan-look", "open");
  await page.clock.runFor(11 * 60_000);
  await expect(planOf(page)).toHaveAttribute("data-plan-look", "folded");
});

test("계획이 붙은 답이 아직 흐르는 동안에는 진행하기와 고칠게요를 누를 수 없다", async ({
  page,
}) => {
  const { conversationId } = await createConversation(
    page,
    `흐르는 계획 ${Date.now()}`,
  );
  // 대화 사건으로 새 turn 이 열려 답이 흐르는 중이다. 계획 카드는 그 흐르는 답에 붙는다.
  const live = 990_001;
  let served = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      if (served) return new Promise(() => {});
      served = true;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: `data: ${JSON.stringify({ type: "started", conversationId, executionId: live })}\n\n`,
      });
    },
  );
  await routeTasks(page, conversationId, () => [
    planCard(live, { questions: [] }),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const plan = page.getByTestId("pending-assistant").getByTestId("plan-card");
  await expect(plan.getByTestId("plan-card-state")).toHaveText("시작 전");
  await expect(plan.getByRole("button", { name: "진행하기" })).toBeDisabled();
  await expect(plan.getByRole("button", { name: "고칠게요" })).toBeDisabled();
});

test("이어 쓸 수 없는 대화의 계획 카드는 기한이 지나도 단계만 읽기 전용으로 보인다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `읽기 전용 계획 ${Date.now()}`,
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}`,
    async (route: Route) => {
      const response = await route.fetch();
      const info = (await response.json()) as Record<string, unknown>;
      await route.fulfill({ response, json: { ...info, writable: false } });
    },
  );
  await routeTasks(page, conversationId, () => [
    planCard(executionId, {
      expiresAt: new Date(Date.now() - HOUR).toISOString(),
    }),
  ]);
  await page.goto(`/chat/${conversationId}`);
  const plan = planOf(page);
  await expect(plan).toHaveAttribute("data-plan-look", "readonly");
  await expect(plan.getByTestId("plan-step")).toHaveCount(2);
  await expect(plan.getByTestId("plan-card-state")).toHaveCount(0);
  await expect(plan.getByRole("button")).toHaveCount(0);
});

test("답이 도는 동안 대기 줄로 보낸 고칠게요를 취소하면 쓴 글과 그 답장 대상이 입력창에 돌아온다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `대기 계획 수정 ${Date.now()}`,
  );
  // 다른 turn 이 도는 중이라 보낸 글이 대기 줄로 간다. 계획은 저장된 앞 답에 붙어 누를 수 있다.
  let served = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      if (served) return new Promise(() => {});
      served = true;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: `data: ${JSON.stringify({ type: "started", conversationId, executionId: 990_002 })}\n\n`,
      });
    },
  );
  await routeTasks(page, conversationId, () => [planCard(executionId)]);
  const text = "계획을 이렇게 고쳐 줘: 비교는 한 곳만 해 줘";
  const item = {
    id: 7_001,
    text,
    createdAt: new Date().toISOString(),
    messageId: null,
    replyMessageId: null,
  };
  let queued: (typeof item)[] = [];
  const posted: Record<string, unknown>[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/pending`,
    async (route: Route) => {
      if (route.request().method() === "POST") {
        posted.push(route.request().postDataJSON() as Record<string, unknown>);
        queued = [item];
        return route.fulfill({
          json: { held: false, items: queued, added: item },
        });
      }
      return route.fulfill({ json: { held: false, items: queued } });
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/pending/${item.id}`,
    (route: Route) => {
      queued = [];
      return route.fulfill({ status: 204, body: "" });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  await expect(page.getByTestId("pending-assistant")).toBeVisible();
  await planOf(page).getByRole("button", { name: "고칠게요" }).click();
  const box = page.getByRole("textbox", { name: "메시지" });
  await box.pressSequentially("비교는 한 곳만 해 줘");
  await box.press("Enter");
  await expect.poll(() => posted.length).toBe(1);
  expect(posted[0]).toMatchObject({ text, planWorkId: 88, planChoices: [] });
  await expect(box).toHaveValue("");

  await page
    .getByRole("button", { name: "보내기 취소" })
    .first()
    .dispatchEvent("click");
  await expect(box).toHaveValue(text);
  await expect(page.getByTestId("reply-chip")).toContainText("강릉 1박 숙소");
});
