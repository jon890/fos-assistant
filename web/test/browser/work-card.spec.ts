import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import { advanceClockUntil, progressLine } from "./helpers.ts";
import { fakeScreen } from "./fake-screen.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { touchProblems } from "./touch-targets.ts";

/**
 * 큰 작업 카드(하위 작업이 둘 이상인 일 카드)를 본다(docs/features/agent/multi-task-card/spec.md 의 REQ2, REQ5, REQ6, REQ7, REQ9).
 * 카드 목록, 넘기기, 승인, 줄 API 는 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

/** `recheckAt` 이 지금이면 화면은 1초 뒤 카드를 다시 읽는다. 화면의 `nextReadDelay` 가 더하는 1초와 같다. */
const CARD_RECHECK_MS = 1_000;

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};
const LEDGER = { code: "ledger", name: "가계부 담당", icon: null, color: null };

const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000dd",
  connectorId: "coupang",
  connectorTitle: "쿠팡",
  need: "DEVICE_CHECK",
  tab: "ABCDEF0123456789",
  createdAt: "2026-12-06T00:00:00Z",
};

const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-0504030201bb";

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
  ).json()) as { messages: { role: string; executionId: number | null }[] };
  const executionId = messages.find(
    (message) => message.role === "ASSISTANT",
  )?.executionId;
  expect(executionId).toBeTruthy();
  return { conversationId, executionId: executionId as number };
}

type Line = TaskCard["subtasks"][number];

function line(
  subtaskId: number,
  name: string,
  state: Line["state"],
  extra: Partial<Line> = {},
): Line {
  return {
    subtaskId,
    offerIds: [],
    asks: [],
    lastStepAt: null,
    name,
    agent: SHOPPING,
    state,
    progress: null,
    handoffIds: [],
    approvalIds: [],
    report: null,
    stepCount: 0,
    ...extra,
  };
}

/** REQ1 의 가계부 일이다. 줄의 넘기기와 승인은 카드에도 모아 둔다(설계 「카드 응답」). */
function workCard(
  answerExecutionId: number,
  state: TaskCard["state"],
  subtasks: Line[],
  extra: Partial<TaskCard> = {},
) {
  return taskCardFixture({
    workId: 88,
    answerExecutionId,
    state,
    agent: SHOPPING,
    startedAt: "2026-12-06T00:00:00Z",
    handoffIds: subtasks.flatMap((row) => row.handoffIds),
    approvalIds: subtasks.flatMap((row) => row.approvalIds),
    workTitle: "이번 달 가계부 정리",
    subtasks,
    ...extra,
  });
}

const running = () => [
  line(1, "올리브영 조회", "SUCCEEDED"),
  line(2, "쿠팡 조회", "RUNNING", {
    progress: {
      text: "주문 내역을 읽고 있어요",
      toolName: null,
      connector: null,
    },
  }),
  line(3, "가계부에 넣기", "WAITING_PREVIOUS", { agent: LEDGER }),
];

async function routeTasks(
  page: Page,
  conversationId: string,
  cards: () => unknown[],
  recheckAt: () => string | null = () => null,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({ json: { cards: cards(), recheckAt: recheckAt() } }),
  );
}

async function routeResult(
  page: Page,
  conversationId: string,
  answer: (subtaskId: number) => { status: number; json: unknown },
) {
  const calls: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/subtasks/*/result`,
    (route: Route) => {
      const path = new URL(route.request().url()).pathname;
      calls.push(path);
      const subtaskId = Number(path.split("/").at(-2));
      return route.fulfill(answer(subtaskId));
    },
  );
  return calls;
}

function row(card: Locator, name: string) {
  return card.getByTestId("work-subtask").filter({
    has: card
      .page()
      .getByTestId("work-subtask-name")
      .getByText(name, { exact: true }),
  });
}

test("진행 알림과 재조회 시각이 없어도 열린 묶음 카드의 경과 시간과 단계가 바뀌고 끝나면 조회를 멈춘다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `가계부 진행 확인 ${Date.now()}`,
  );
  const now = Date.now();
  await page.clock.install({ time: now });
  const startedAt = new Date(now - 510_000).toISOString();
  let cards = [workCard(executionId, "RUNNING", running(), { startedAt })];
  let reads = 0;
  await routeTasks(page, conversationId, () => {
    reads += 1;
    return cards;
  });
  await page.goto(`/chat/${conversationId}`);
  const inline = page.getByTestId("task-card");
  const elapsed = inline.getByTestId("task-card-elapsed");
  await expect(elapsed).toHaveText("8분째");
  await expect(inline).toContainText("주문 내역을 읽고 있어요");

  // 서버가 같은 시작 시각을 돌려줘도 맡긴 시각에서 9분이 지나면 표시가 바뀐다.
  cards = [
    workCard(
      executionId,
      "RUNNING",
      [
        line(1, "올리브영 조회", "SUCCEEDED"),
        line(2, "쿠팡 조회", "SUCCEEDED"),
        line(3, "가계부에 넣기", "RUNNING", { agent: LEDGER }),
      ],
      { startedAt },
    ),
  ];
  await page.clock.fastForward(35_000);
  await expect(elapsed).toHaveText("9분째");
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 2건 끝남",
  );

  const ended = running().map(({ subtaskId, name, agent }) =>
    line(subtaskId, name, "SUCCEEDED", { agent }),
  );
  cards = [
    workCard(executionId, "RUNNING", ended, { startedAt, summarizing: true }),
  ];
  await page.clock.fastForward(15_000);
  await expect(inline.getByTestId("task-card-progress")).toHaveText(
    "결과를 정리하고 있어요",
  );

  cards = [workCard(executionId, "SUCCEEDED", ended, { startedAt })];
  await page.clock.fastForward(15_000);
  await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
  await expect(elapsed).toHaveCount(0);
  const after = reads;
  await page.clock.fastForward(60_000);
  expect(reads).toBe(after);
});

test("진행 중 묶음 카드의 조회가 일시적으로 실패해도 마지막 상태를 유지하고 다음 조회에서 새 단계로 갱신한다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `가계부 진행 조회 복구 ${Date.now()}`,
  );
  await page.clock.install();
  const original = workCard(executionId, "RUNNING", running());
  const updated = workCard(executionId, "RUNNING", [
    line(1, "올리브영 조회", "SUCCEEDED"),
    line(2, "쿠팡 조회", "SUCCEEDED"),
    line(3, "가계부에 넣기", "RUNNING", { agent: LEDGER }),
  ]);
  let fail = false;
  let failedReads = 0;
  let cards = [original];
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) => {
      if (fail) {
        failedReads += 1;
        return route.fulfill({ status: 503 });
      }
      return route.fulfill({ json: { cards, recheckAt: null } });
    },
  );
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("task-card");
  const count = card.getByTestId("work-card-count");
  await expect(count).toHaveText("3건 가운데 1건 끝남");

  fail = true;
  const failed = page.waitForResponse(
    (response) =>
      response.url().endsWith(`/conversations/${conversationId}/tasks`) &&
      response.status() === 503,
  );
  await advanceClockUntil(
    page,
    15_000,
    () => failedReads > 0,
    "진행 중 묶음 카드의 예약 조회가 실패한다",
  );
  await (await failed).finished();
  await expect(card).toHaveAttribute("data-state", "RUNNING");
  await expect(count).toHaveText("3건 가운데 1건 끝남");

  fail = false;
  cards = [updated];
  await advanceClockUntil(
    page,
    15_000,
    async () => (await count.textContent()) === "3건 가운데 2건 끝남",
    "다음 예약 조회로 카드가 복구된다",
  );
  await expect(card).toHaveCount(1);
});

test("하위 작업 셋인 카드는 일 이름과 셈, 줄마다 이름과 맡은 에이전트와 상태 문구를 보이고, 상태가 바뀌어도 대화에 새 줄이 생기지 않는다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `가계부 정리 ${Date.now()}`,
  );
  let cards: unknown[] = [workCard(executionId, "RUNNING", running())];
  // 답마다 곧 다시 읽으라고 해 같은 카드가 바뀌는 것을 본다.
  await routeTasks(
    page,
    conversationId,
    () => cards,
    () => new Date().toISOString(),
  );
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline).toHaveCount(1);
  await expect(inline).toHaveAttribute("data-task-key", "work:88");
  await expect(inline.getByTestId("task-card-name")).toHaveText(
    "이번 달 가계부 정리",
  );
  await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 1건 끝남",
  );
  await expect(inline.getByTestId("work-subtask-name")).toHaveText([
    "올리브영 조회",
    "쿠팡 조회",
    "가계부에 넣기",
  ]);
  await expect(inline.getByTestId("work-subtask-agent")).toHaveText([
    "쇼핑 담당",
    "쇼핑 담당",
    "가계부 담당",
  ]);
  await expect(inline.getByTestId("work-subtask-state")).toHaveText([
    "끝났어요",
    "주문 내역을 읽고 있어요",
    "앞 작업을 기다려요",
  ]);
  // 그만두기는 끝나지 않은 줄에만 있다(REQ7).
  await expect(
    row(inline, "올리브영 조회").getByRole("button", {
      name: "올리브영 조회 그만두기",
    }),
  ).toHaveCount(0);
  await expect(
    row(inline, "쿠팡 조회").getByRole("button", {
      name: "쿠팡 조회 그만두기",
    }),
  ).toBeVisible();
  await expect(
    row(inline, "가계부에 넣기").getByRole("button", {
      name: "가계부에 넣기 그만두기",
    }),
  ).toBeVisible();
  // 위 막대는 카드를 한 건으로 센다(REQ9).
  await expect(progressLine(page)).toHaveText("맡긴 일 1건 진행 중");
  await page.screenshot({
    path: testInfo.outputPath("warm-work-card-rows.png"),
  });
  const turns = await page
    .locator('[data-testid="user-message"], [data-testid="assistant-message"]')
    .count();

  cards = [
    workCard(executionId, "RUNNING", [
      line(1, "올리브영 조회", "SUCCEEDED"),
      line(2, "쿠팡 조회", "SUCCEEDED"),
      line(3, "가계부에 넣기", "QUEUED", { agent: LEDGER }),
    ]),
  ];
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 2건 끝남",
  );
  await expect(inline.getByTestId("work-subtask-state")).toHaveText([
    "끝났어요",
    "끝났어요",
    "차례를 기다려요",
  ]);
  await expect(page.getByTestId("task-card")).toHaveCount(1);
  await expect(
    page.locator(
      '[data-testid="user-message"], [data-testid="assistant-message"]',
    ),
  ).toHaveCount(turns);

  await progressLine(page).click();
  await expect(inline).toBeInViewport();
});

test("확인 필요 줄 둘은 「확인할 일 2건」 이고, 넘기기와 승인 카드가 각자 그 줄 안에 보인다 @both", async ({
  page,
}) => {
  await fakeScreen(page);
  const { conversationId, executionId } = await createConversation(
    page,
    `쿠팡 가계부 ${Date.now()}`,
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: [HANDOFF] }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route: Route) =>
      route.fulfill({
        json: [
          {
            actionId: ACTION_ID,
            connectorId: "demo-notes",
            toolName: "write_note",
            title: "가계부에 쓰기",
            risk: "WRITE",
            status: "PENDING",
            argsJson: JSON.stringify({ title: "12월" }),
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-06T00:00:00Z",
            expiresAt: "2026-12-07T00:00:00Z",
            grantAllowed: true,
            hiddenArgs: false,
          },
        ],
      }),
  );
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "올리브영 조회", "RUNNING"),
      line(2, "쿠팡 조회", "NEEDS_ACTION", { handoffIds: [HANDOFF.handoffId] }),
      line(3, "가계부에 넣기", "NEEDS_ACTION", {
        agent: LEDGER,
        approvalIds: [ACTION_ID],
      }),
    ]),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline.getByTestId("task-card-state")).toHaveText("확인 필요");
  await expect(
    row(inline, "쿠팡 조회").getByTestId("work-subtask-state"),
  ).toHaveText("확인이 필요해요");
  await expect(
    row(inline, "쿠팡 조회").getByRole("button", { name: "화면 열기" }),
  ).toBeVisible();
  await expect(
    row(inline, "가계부에 넣기").getByTestId("approval-card"),
  ).toHaveCount(1);
  await expect(
    row(inline, "올리브영 조회").getByRole("button", {
      name: "화면 열기",
    }),
  ).toHaveCount(0);
  // 카드 안의 승인과 넘기기는 대화 맨 아래에 다시 그리지 않는다.
  await expect(page.getByTestId("approval-card")).toHaveCount(1);
  await expect(page.getByTestId("approval-list")).toHaveCount(0);
  // 확인할 일은 사람 손을 기다리는 하위 작업마다 세고, 모두 한 카드라 누르면 그 카드로 간다(REQ9, DECISION16).
  await expect(progressLine(page)).toHaveText("확인할 일 2건");
  await progressLine(page).click();
  await expect(inline).toBeInViewport();
});

test("끝난 줄을 펼치면 결과 글을 한 번 읽어 보이고, 읽지 못하면 그 줄에 알린다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `결과 펼치기 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "RUNNING", [
      line(1, "올리브영 조회", "SUCCEEDED"),
      line(2, "쿠팡 조회", "SUCCEEDED"),
      line(3, "가계부에 넣기", "RUNNING", { agent: LEDGER }),
    ]),
  ]);
  const calls = await routeResult(page, conversationId, (subtaskId) =>
    subtaskId === 1
      ? {
          status: 200,
          json: {
            subtaskId: 1,
            status: "SUCCEEDED",
            text: "올리브영 결제 **3건**을 찾았어요",
          },
        }
      : { status: 502, json: { code: "INTERNAL_ERROR", message: "" } },
  );
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  const olive = row(inline, "올리브영 조회");
  await olive.getByRole("button", { name: "올리브영 조회" }).click();
  await expect(
    olive.getByRole("button", { name: "올리브영 조회" }),
  ).toHaveAttribute("aria-expanded", "true");
  await expect(olive.getByTestId("work-subtask-result")).toContainText(
    "올리브영 결제 3건을 찾았어요",
  );
  // 맡은 에이전트의 글은 Markdown 으로 그린다.
  await expect(
    olive.getByTestId("work-subtask-result").locator("strong"),
  ).toHaveText("3건");
  // 접었다 다시 펼쳐도 다시 읽지 않는다.
  await olive.getByRole("button", { name: "올리브영 조회" }).click();
  await expect(olive.getByTestId("work-subtask-result")).toHaveCount(0);
  await olive.getByRole("button", { name: "올리브영 조회" }).click();
  await expect(olive.getByTestId("work-subtask-result")).toBeVisible();
  expect(calls).toEqual([
    `/api/chat/conversations/${conversationId}/works/88/subtasks/1/result`,
  ]);

  const coupang = row(inline, "쿠팡 조회");
  await coupang.getByRole("button", { name: "쿠팡 조회" }).click();
  await expect(coupang.getByTestId("work-subtask-result")).toHaveText(
    "결과를 불러오지 못했어요",
  );
  // 끝나지 않은 줄은 펼치지 않는다.
  await expect(
    row(inline, "가계부에 넣기").getByRole("button", {
      name: "가계부에 넣기",
      exact: true,
    }),
  ).toHaveCount(0);
});

test("대화로 고쳐 다시 돈 줄은 다시 끝났을 때 펼치면 새 결과를 읽는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `다시 한 줄 ${Date.now()}`,
  );
  let oliveState: Line["state"] = "SUCCEEDED";
  const cards = () => [
    workCard(executionId, "RUNNING", [
      line(1, "올리브영 조회", oliveState),
      line(2, "쿠팡 조회", "RUNNING"),
    ]),
  ];
  // 답마다 곧 다시 읽으라고 해 줄 상태가 바뀌는 것을 본다.
  await routeTasks(page, conversationId, cards, () => new Date().toISOString());
  let text = "지난달 결제 3건이에요";
  const calls = await routeResult(page, conversationId, () => ({
    status: 200,
    json: { subtaskId: 1, status: "SUCCEEDED", text },
  }));
  await page.goto(`/chat/${conversationId}`);

  const olive = row(page.getByTestId("task-card"), "올리브영 조회");
  await olive.getByRole("button", { name: "올리브영 조회" }).click();
  await expect(olive.getByTestId("work-subtask-result")).toHaveText(
    "지난달 결제 3건이에요",
  );

  // 같은 줄이 같은 번호로 다시 돌면 펼침과 읽은 결과를 비운다.
  oliveState = "RUNNING";
  await expect(olive.getByTestId("work-subtask-state")).toHaveText(
    "진행 중이에요",
  );
  await expect(olive.getByTestId("work-subtask-result")).toHaveCount(0);

  text = "이번 달 결제 5건이에요";
  oliveState = "SUCCEEDED";
  await expect(olive.getByTestId("work-subtask-state")).toHaveText("끝났어요");
  await expect(
    olive.getByRole("button", { name: "올리브영 조회" }),
  ).toHaveAttribute("aria-expanded", "false");
  await olive.getByRole("button", { name: "올리브영 조회" }).click();
  await expect(olive.getByTestId("work-subtask-result")).toHaveText(
    "이번 달 결제 5건이에요",
  );
  expect(calls).toHaveLength(2);
});

test("줄의 그만두기는 확인 창을 거쳐 그 줄 경로를 한 번 부르고, 그 줄만 그만둠이 되며 카드는 계속 돈다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `줄 그만두기 ${Date.now()}`,
  );
  const after = () =>
    workCard(executionId, "RUNNING", [
      line(1, "올리브영 조회", "RUNNING"),
      line(2, "쿠팡 조회", "STOPPED"),
      line(3, "가계부에 넣기", "STOPPED", { agent: LEDGER }),
    ]);
  let cards: unknown[] = [
    workCard(executionId, "RUNNING", [
      line(1, "올리브영 조회", "RUNNING"),
      line(2, "쿠팡 조회", "RUNNING"),
      line(3, "가계부에 넣기", "WAITING_PREVIOUS", { agent: LEDGER }),
    ]),
  ];
  await routeTasks(page, conversationId, () => cards);
  const stops: string[] = [];
  let answer: () => unknown = () => ({ result: "STOPPED", card: after() });
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/subtasks/*/stop`,
    (route: Route) => {
      stops.push(new URL(route.request().url()).pathname);
      return route.fulfill({ json: answer() });
    },
  );
  const workStops: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/stop`,
    (route: Route) => {
      workStops.push(route.request().url());
      return route.fulfill({ json: { result: "STOPPED", card: null } });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  // 취소하면 부르지 않는다.
  await row(inline, "쿠팡 조회")
    .getByRole("button", { name: "쿠팡 조회 그만두기" })
    .click();
  const dialog = page.getByRole("alertdialog");
  await expect(dialog).toContainText("이 작업을 그만둘까요?");
  await dialog.getByRole("button", { name: "취소" }).click();
  expect(stops).toEqual([]);

  await row(inline, "쿠팡 조회")
    .getByRole("button", { name: "쿠팡 조회 그만두기" })
    .click();
  cards = [after()];
  await dialog.getByRole("button", { name: "그만두기" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(inline.getByTestId("work-subtask-state")).toHaveText([
    "진행 중이에요",
    "그만뒀어요",
    "그만뒀어요",
  ]);
  await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 0건 끝남, 2건 그만둠",
  );
  // 그만둬 단추가 사라지면 포커스는 그 줄로 간다.
  await expect(row(inline, "쿠팡 조회")).toBeFocused();
  expect(stops).toEqual([
    `/api/chat/conversations/${conversationId}/works/88/subtasks/2/stop`,
  ]);
  expect(workStops).toEqual([]);

  // 승인한 작업이 도는 줄은 바뀌지 않고 그 줄에 마무리 중이라는 글이 보인다.
  answer = () => ({
    result: "APPROVED_RUNNING",
    card: workCard(executionId, "RUNNING", [
      line(1, "올리브영 조회", "RUNNING"),
      line(2, "쿠팡 조회", "STOPPED"),
      line(3, "가계부에 넣기", "STOPPED", { agent: LEDGER }),
    ]),
  });
  await row(inline, "올리브영 조회")
    .getByRole("button", { name: "올리브영 조회 그만두기" })
    .click();
  await dialog.getByRole("button", { name: "그만두기" }).click();
  await expect(
    row(inline, "올리브영 조회").getByTestId("work-subtask-notice"),
  ).toHaveText("승인한 작업을 마무리하는 중이에요");
  await expect(
    row(inline, "올리브영 조회").getByTestId("work-subtask-state"),
  ).toHaveText("진행 중이에요");
});

test("카드 머리의 그만두기는 일 그만두기 경로를 부르고 카드를 접으며, 펼치면 끝난 줄의 결과가 남아 있다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `일 그만두기 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "올리브영 조회", "SUCCEEDED"),
      line(2, "쿠팡 조회", "NEEDS_ACTION", { handoffIds: [HANDOFF.handoffId] }),
      line(3, "가계부에 넣기", "WAITING_PREVIOUS", { agent: LEDGER }),
    ]),
  ]);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: [HANDOFF] }),
  );
  const workStops: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/stop`,
    (route: Route) => {
      workStops.push(new URL(route.request().url()).pathname);
      // 서버가 아직 확인 필요로 읽어도 그만둔 카드로 접는다.
      return route.fulfill({ json: { result: "STOPPED", card: null } });
    },
  );
  await routeResult(page, conversationId, () => ({
    status: 200,
    json: {
      subtaskId: 1,
      status: "SUCCEEDED",
      text: "올리브영 결제 3건을 찾았어요",
    },
  }));
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await inline.getByRole("button", { name: "맡긴 일 메뉴" }).click();
  await page.getByRole("menuitem", { name: "그만두기" }).click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "그만두기" })
    .click();

  await expect(inline.getByTestId("task-card-state")).toHaveText("그만뒀어요");
  expect(workStops).toEqual([
    `/api/chat/conversations/${conversationId}/works/88/stop`,
  ]);
  // 접힌 카드에는 줄이 없고, 펼치면 줄이 보인다. 끝나지 않은 줄은 그만둠이고 옛 넘기기 카드는 없다(DECISION27).
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
  await inline.getByRole("button", { name: "작업 목록 보기" }).click();
  await expect(inline.getByTestId("work-subtask-state")).toHaveText([
    "끝났어요",
    "그만뒀어요",
    "그만뒀어요",
  ]);
  await expect(inline.getByRole("button", { name: "화면 열기" })).toHaveCount(
    0,
  );
  await row(inline, "올리브영 조회")
    .getByRole("button", { name: "올리브영 조회" })
    .click();
  await expect(
    row(inline, "올리브영 조회").getByTestId("work-subtask-result"),
  ).toContainText("올리브영 결제 3건을 찾았어요");
  await inline.getByRole("button", { name: "접기" }).click();
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
});

test("결과를 정리하는 동안 머리 아래 한 줄이 보이고, 끝난 카드는 실패와 못 함을 세며 「결과 보기」 가 결과 답으로 간다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `끝난 큰 카드 ${Date.now()}`,
  );
  const ended = [
    line(1, "올리브영 조회", "SUCCEEDED"),
    line(2, "쿠팡 조회", "SUCCEEDED"),
    line(3, "네이버 조회", "FAILED"),
    line(4, "가계부에 넣기", "SKIPPED", { agent: LEDGER }),
  ];
  let cards: unknown[] = [
    workCard(executionId, "RUNNING", ended, { summarizing: true }),
  ];
  await routeTasks(page, conversationId, () => cards);
  // 펼친 결과 글이 길어 결과 답이 화면 밖으로 밀리게 한다.
  const long = Array.from(
    { length: 60 },
    (_, index) => `- ${index + 1}번째 결제를 찾았어요`,
  ).join("\n");
  await routeResult(page, conversationId, () => ({
    status: 200,
    json: { subtaskId: 1, status: "SUCCEEDED", text: long },
  }));
  const retries: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/deliveries/*/retry`,
    (route: Route) => {
      retries.push(new URL(route.request().url()).pathname);
      return route.fulfill({
        status: 409,
        json: { code: "CONVERSATION_BUSY", message: "busy" },
      });
    },
  );
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(inline.getByTestId("task-card-progress")).toHaveText(
    "결과를 정리하고 있어요",
  );

  cards = [
    workCard(executionId, "SUCCEEDED", ended, {
      resultExecutionId: executionId,
    }),
  ];
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "4건 중 1건 실패, 1건 못 함",
  );
  await expect(inline.getByTestId("task-card-progress")).toHaveCount(0);
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
  await expect(progressLine(page)).toHaveCount(0);
  await page.screenshot({
    path: testInfo.outputPath("warm-work-card-ended.png"),
  });

  await inline.getByRole("button", { name: "작업 목록 보기" }).click();
  await expect(inline.getByTestId("work-subtask-state")).toHaveText([
    "끝났어요",
    "끝났어요",
    "실패했어요",
    "앞 작업이 실패해 하지 않았어요",
  ]);
  await row(inline, "올리브영 조회")
    .getByRole("button", { name: "올리브영 조회" })
    .click();
  const result = row(inline, "올리브영 조회").getByTestId(
    "work-subtask-result",
  );
  await expect(result).toContainText("60번째 결제를 찾았어요");
  await result.locator("li").last().scrollIntoViewIfNeeded();
  const answer = page.getByTestId("assistant-message").last();
  await expect(answer).not.toBeInViewport();
  // 단추를 화면으로 끌어오지 않고 누른다. 「결과 보기」 가 스스로 결과 답으로 가는지 본다.
  await inline
    .getByRole("button", { name: "결과 보기" })
    .dispatchEvent("click");
  await expect(answer).toBeInViewport();

  // 결과 답이 실패한 카드에는 「결과 다시 전달」 이 있다.
  cards = [
    workCard(executionId, "SUCCEEDED", ended, {
      resultDelivery: { deliveryId: 41, status: "FAILED" },
    }),
  ];
  await page.reload();
  await inline.getByRole("button", { name: "결과 다시 전달" }).click();
  await expect
    .poll(() => retries)
    .toEqual([`/api/chat/conversations/${conversationId}/deliveries/41/retry`]);
});

/** REQ13 의 가계부 일 보고들이다. 쿠팡 조회는 칸 없이 결과 한 줄만, 가계부에 넣기는 저장을 기다리는 칸이 남았다. */
const OLIVE_REPORT: NonNullable<Line["report"]> = {
  steps: false,
  kind: "ledger",
  basis: "12월 결제",
  summary: "올리브영 결제 3건을 찾았어요",
  fields: [],
  nextAction: null,
  view: null,
};
const COUPANG_REPORT = {
  ...OLIVE_REPORT,
  summary: "쿠팡 결제 12건을 찾았어요",
};
const LEDGER_REPORT: NonNullable<Line["report"]> = {
  steps: false,
  kind: "ledger",
  basis: "이번 달 가계부",
  summary: "15건 가운데 14건을 넣었어요. 1건은 저장을 기다려요",
  fields: [
    {
      name: "식비",
      before: "120,000원",
      after: "132,800원",
      state: "applied",
      waitLabel: null,
      sensitive: false,
      stage: null,
    },
    {
      name: "생활용품",
      before: null,
      after: null,
      state: "waiting",
      waitLabel: "저장 기다림",
      sensitive: false,
      stage: null,
    },
  ],
  nextAction: {
    label: "가계부 저장하러 가기",
    url: "https://ledger.example/edit",
  },
  view: { site: "가계부", url: "https://ledger.example" },
};

test("보고가 있는 줄은 아이콘과 결과 한 줄을 보이고, 펼치면 칸 목록이며 확인 필요 줄은 펼쳐져 보고 아래 넘기기 카드가 있다 @both", async ({
  page,
}, testInfo) => {
  await fakeScreen(page);
  const { conversationId, executionId } = await createConversation(
    page,
    `보고 가계부 ${Date.now()}`,
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: [HANDOFF] }),
  );
  const results = await routeResult(page, conversationId, () => ({
    status: 200,
    json: { subtaskId: 1, status: "SUCCEEDED", text: "결과" },
  }));
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "올리브영 조회", "SUCCEEDED", {
        report: OLIVE_REPORT,
        stepCount: 4,
      }),
      line(2, "쿠팡 조회", "NEEDS_ACTION", {
        report: COUPANG_REPORT,
        handoffIds: [HANDOFF.handoffId],
        stepCount: 2,
      }),
      line(3, "가계부에 넣기", "WAITING_PREVIOUS", { agent: LEDGER }),
    ]),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline.getByTestId("task-card-name")).toHaveText(
    "이번 달 가계부 정리",
  );
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 1건 끝남",
  );
  // 확인 필요인 카드는 지난 시간 대신 상태 글만 보인다(DECISION56).
  await expect(inline.getByTestId("task-card-elapsed")).toHaveCount(0);
  const olive = row(inline, "올리브영 조회");
  await expect(olive.getByTestId("work-kind-icon")).toHaveAttribute(
    "data-kind",
    "ledger",
  );
  // 끝난 줄은 결과 한 줄이 상태 문구 자리를 쓴다.
  await expect(olive.getByTestId("work-subtask-summary")).toHaveText(
    "올리브영 결제 3건을 찾았어요",
  );
  await expect(olive.getByTestId("work-subtask-state")).toHaveCount(0);
  await expect(olive.getByTestId("work-report")).toHaveCount(0);
  // 확인 필요인 줄은 상태 문구와 결과 한 줄이 함께 보이고 펼쳐져 있으며, 넘기기 카드가 보고 아래에 있다.
  const coupang = row(inline, "쿠팡 조회");
  await expect(coupang.getByTestId("work-subtask-state")).toHaveText(
    "확인이 필요해요",
  );
  await expect(coupang.getByTestId("work-subtask-summary")).toHaveText(
    "쿠팡 결제 12건을 찾았어요",
  );
  await expect(coupang.getByTestId("work-report")).toBeVisible();
  await expect(
    coupang.getByRole("button", { name: "쿠팡 조회", exact: true }),
  ).toHaveAttribute("aria-expanded", "true");
  const handoff = coupang.getByRole("button", { name: "화면 열기" });
  await expect(handoff).toBeVisible();
  const reportBox = await coupang.getByTestId("work-report").boundingBox();
  const handoffBox = await handoff.boundingBox();
  expect(reportBox && handoffBox && handoffBox.y > reportBox.y).toBeTruthy();
  // 보고가 아직 없는 줄은 지금처럼 상태 문구만 보인다.
  await expect(
    row(inline, "가계부에 넣기").getByTestId("work-kind-icon"),
  ).toHaveCount(0);
  await expect(
    row(inline, "가계부에 넣기").getByTestId("work-subtask-state"),
  ).toHaveText("앞 작업을 기다려요");
  await page.screenshot({
    path: testInfo.outputPath("work-card-report-needs.png"),
    fullPage: true,
  });

  // 끝난 줄을 펼치면 결과 글 대신 보고(부제, 작업 과정)를 보이고 결과 글을 읽지 않는다.
  await olive.getByRole("button", { name: "올리브영 조회" }).click();
  await expect(olive.getByTestId("work-report-basis")).toHaveText("12월 결제");
  await expect(
    olive.getByRole("button", { name: "작업 과정 보기(조작 4번)" }),
  ).toBeVisible();
  expect(results).toEqual([]);
});

test("일부 끝남으로 끝난 카드는 펼친 채 끝나 저장을 기다리는 칸과 다음 할 일 단추가 있는 줄이 펼쳐져 있고, 「접기」 로 접는다", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `끝난 보고 가계부 ${Date.now()}`,
  );
  let cards: unknown[] = [
    workCard(
      executionId,
      "SUCCEEDED",
      [
        line(1, "올리브영 조회", "SUCCEEDED", { report: OLIVE_REPORT }),
        line(2, "쿠팡 조회", "SUCCEEDED", { report: COUPANG_REPORT }),
        line(3, "가계부에 넣기", "SUCCEEDED", {
          agent: LEDGER,
          report: LEDGER_REPORT,
          stepCount: 9,
        }),
      ],
      { partial: true, resultExecutionId: executionId },
    ),
  ];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline.getByTestId("task-card-state")).toHaveText("일부 끝남");
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "3건 가운데 3건 끝남",
  );
  await expect(inline.getByRole("button", { name: "접기" })).toHaveAttribute(
    "aria-expanded",
    "true",
  );
  await expect(inline.getByTestId("work-subtask")).toHaveCount(3);
  const ledger = row(inline, "가계부에 넣기");
  await expect(ledger.getByTestId("work-report-field-pill")).toHaveText([
    "반영함",
    "저장 기다림",
  ]);
  await expect(
    ledger.getByTestId("work-report-field").first().locator("del"),
  ).toHaveText("120,000원");
  await expect(
    ledger.getByRole("link", { name: "가계부 저장하러 가기" }),
  ).toHaveAttribute("href", "https://ledger.example/edit");
  await expect(
    ledger.getByRole("link", { name: "가계부에서 보기" }),
  ).toHaveAttribute("target", "_blank");
  // 반영하지 않은 칸이 없는 줄은 접혀 있다.
  await expect(
    row(inline, "올리브영 조회").getByTestId("work-report"),
  ).toHaveCount(0);
  await page.screenshot({
    path: testInfo.outputPath("work-card-report-ended.png"),
    fullPage: true,
  });
  await inline.getByRole("button", { name: "접기" }).click();
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
  await expect(
    inline.getByRole("button", { name: "작업 목록 보기" }),
  ).toHaveAttribute("aria-expanded", "false");

  // 카드 머리로 그만둔 카드는 보고가 있어도 접히고, 펼치면 끝난 줄의 보고가 단추 없이 보인다(DECISION46, DECISION54).
  cards = [
    workCard(executionId, "STOPPED", [
      line(1, "올리브영 조회", "SUCCEEDED", { report: OLIVE_REPORT }),
      line(2, "쿠팡 조회", "STOPPED"),
      line(3, "가계부에 넣기", "STOPPED", {
        agent: LEDGER,
        report: LEDGER_REPORT,
      }),
    ]),
  ];
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("그만뒀어요");
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
  await inline.getByRole("button", { name: "작업 목록 보기" }).click();
  const stopped = row(inline, "가계부에 넣기");
  await expect(stopped.getByTestId("work-subtask-state")).toHaveText(
    "그만뒀어요",
  );
  await stopped.getByRole("button", { name: "가계부에 넣기" }).click();
  await expect(stopped.getByTestId("work-report-field")).toHaveCount(2);
  await expect(stopped.getByTestId("work-report-links")).toHaveCount(0);
});

test("사람이 브라우저를 쥐어 기다리는 줄은 「브라우저를 돌려주시면 이어 할게요」 와 「돌려주기」 를 보이고, 다른 작업을 기다리는 줄은 단추 없이 앞에 선 수를 보인다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `브라우저 대기 ${Date.now()}`,
  );
  const bodies: (string | null)[] = [];
  await page.route("**/api/browser/give-back", (route: Route) => {
    bodies.push(route.request().postData());
    return route.fulfill({ status: 204 });
  });
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "RUNNING", [
      line(1, "쿠팡 조회", "BROWSER_WAIT", {
        progress: {
          text: "브라우저를 돌려주시면 이어 할게요",
          toolName: null,
          connector: null,
          browserWait: { reason: "HUMAN", ahead: 0, conversationId: null },
        },
      }),
      line(2, "올리브영 조회", "BROWSER_WAIT", {
        progress: {
          text: "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건",
          toolName: null,
          connector: null,
          browserWait: { reason: "OTHER", ahead: 1, conversationId: null },
        },
      }),
    ]),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  await expect(
    row(card, "쿠팡 조회").getByTestId("work-subtask-state"),
  ).toHaveText("브라우저를 돌려주시면 이어 할게요");
  await expect(
    row(card, "올리브영 조회").getByTestId("work-subtask-state"),
  ).toHaveText("다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건");
  await expect(
    row(card, "올리브영 조회").getByRole("button", { name: "돌려주기" }),
  ).toHaveCount(0);
  await row(card, "쿠팡 조회")
    .getByRole("button", { name: "돌려주기" })
    .click();
  await expect.poll(() => bodies).toEqual(["{}"]);
  await expect(
    row(card, "쿠팡 조회").getByRole("button", { name: "돌려줬어요" }),
  ).toBeDisabled();
});

test("다른 작업이 확인을 기다리며 브라우저를 붙잡아 기다리는 줄은 안내 글과 그 대화로 가는 링크를 보이고 「돌려주기」 는 없으며, 열 수 없는 대화면 링크도 없다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `붙잡힌 브라우저 대기 ${Date.now()}`,
  );
  const holder = "0190f5b4-0000-7000-8000-0000000000ee";
  const text = "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요";
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "RUNNING", [
      line(1, "쿠팡 조회", "BROWSER_WAIT", {
        progress: {
          text,
          toolName: null,
          connector: null,
          browserWait: { reason: "HELD", ahead: 0, conversationId: holder },
        },
      }),
      line(2, "올리브영 조회", "BROWSER_WAIT", {
        progress: {
          text,
          toolName: null,
          connector: null,
          browserWait: { reason: "HELD", ahead: 0, conversationId: null },
        },
      }),
    ]),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  const held = row(card, "쿠팡 조회");
  await expect(held.getByTestId("work-subtask-state")).toHaveText(text);
  await expect(held.getByTestId("held-wait-link")).toHaveAttribute(
    "href",
    `/chat/${holder}`,
  );
  await expect(held.getByRole("button", { name: "돌려주기" })).toHaveCount(0);
  const hidden = row(card, "올리브영 조회");
  await expect(hidden.getByTestId("work-subtask-state")).toHaveText(text);
  await expect(hidden.getByTestId("held-wait-link")).toHaveCount(0);
  await expect(hidden.getByRole("button", { name: "돌려주기" })).toHaveCount(0);
});

const reported = (state: Line["state"]) => [
  line(1, "올리브영 조회", "SUCCEEDED", { report: OLIVE_REPORT }),
  line(
    2,
    "쿠팡 조회",
    state,
    state === "SUCCEEDED"
      ? { report: COUPANG_REPORT }
      : {
          progress: {
            text: "주문 내역을 읽고 있어요",
            toolName: null,
            connector: null,
          },
        },
  ),
];

test("보고가 있는 카드도 끝남으로 바뀌면 머리 한 줄로 접히고, 다시 펼치고 접을 수 있으며 고른 모양은 카드를 다시 읽어도 남는다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `끝나면 접힘 ${Date.now()}`,
  );
  let cards: unknown[] = [
    workCard(executionId, "RUNNING", reported("RUNNING")),
  ];
  let reads = 0;
  // 답마다 곧 다시 읽으라고 해 같은 카드가 끝남으로 바뀌는 것을 본다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) => {
      reads += 1;
      return route.fulfill({
        json: { cards, recheckAt: new Date().toISOString() },
      });
    },
  );
  // `recheckAt` 뒤 1초마다 오는 다시 읽기는 가상 시계로 앞당긴다.
  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  const scroll = page.getByTestId("message-scroll");
  // 카드가 스크롤 내용에서 어디에 있는지를 재는 값이다. 접히면 목록이 짧아져 스크롤이 맨 위로 붙을 수 있어, 화면 좌표는 그만큼 내려간다.
  const cardPlace = () =>
    scroll.evaluate((element) => {
      const card = element.querySelector("[data-testid='task-card']");
      if (!(card instanceof HTMLElement)) return null;
      const cardTop = card.getBoundingClientRect().top;
      const viewTop = element.getBoundingClientRect().top;
      return cardTop - viewTop + element.scrollTop;
    });
  await expect(inline.getByTestId("work-subtasks")).toBeVisible();
  // 진행 중인 카드에는 접는 단추가 없다.
  await expect(inline.getByRole("button", { name: "접기" })).toHaveCount(0);
  const place = await cardPlace();

  cards = [
    workCard(executionId, "SUCCEEDED", reported("SUCCEEDED"), {
      resultExecutionId: executionId,
    }),
  ];
  await advanceClockUntil(
    page,
    CARD_RECHECK_MS,
    async () =>
      (await inline.getByTestId("task-card-state").allTextContents()).includes(
        "끝났어요",
      ),
    "다시 읽어 끝남으로 바뀐 카드",
  );
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
  await expect(inline.getByTestId("task-card-name")).toHaveText(
    "이번 달 가계부 정리",
  );
  await expect(inline.getByTestId("work-card-count")).toHaveText(
    "2건 가운데 2건 끝남",
  );
  await expect(inline.getByRole("button", { name: "결과 보기" })).toBeVisible();
  // 접혀도 카드 위에 줄이 늘거나 줄지 않는다(rule-69).
  expect(await cardPlace()).toBe(place);
  await page.screenshot({
    path: testInfo.outputPath("work-card-auto-collapsed.png"),
  });

  await inline.getByRole("button", { name: "작업 목록 보기" }).click();
  await expect(inline.getByTestId("work-subtasks")).toBeVisible();
  // 끝남인 줄은 상태 문구 대신 결과 한 줄을 보인다.
  await expect(
    row(inline, "쿠팡 조회").getByTestId("work-subtask-summary"),
  ).toHaveText("쿠팡 결제 12건을 찾았어요");
  await inline.getByRole("button", { name: "접기" }).click();
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();

  // 사람이 펼친 카드는 목록을 다시 읽어도 펼친 채다.
  await inline.getByRole("button", { name: "작업 목록 보기" }).click();
  const seen = reads;
  await advanceClockUntil(
    page,
    CARD_RECHECK_MS,
    () => reads > seen + 1,
    "펼친 뒤 두 번 다시 읽은 카드",
  );
  await expect(inline.getByTestId("work-subtasks")).toBeVisible();
  await expect(inline.getByRole("button", { name: "접기" })).toHaveAttribute(
    "aria-expanded",
    "true",
  );

  // 새로 고침하면 끝난 카드는 접힌 채 시작한다.
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();
});

test("실패로 끝난 카드와 확인 필요 카드는 접지 않고, 움직임 줄이기 설정에서는 접힘이 움직이지 않는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `실패는 펼침 ${Date.now()}`,
  );
  let cards: unknown[] = [
    workCard(executionId, "FAILED", [
      line(1, "올리브영 조회", "FAILED"),
      line(2, "쿠팡 조회", "SKIPPED"),
    ]),
  ];
  await routeTasks(page, conversationId, () => cards);
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline.getByTestId("task-card-state")).toHaveText("실패");
  await expect(inline.getByTestId("work-subtask-state")).toHaveText([
    "실패했어요",
    "앞 작업이 실패해 하지 않았어요",
  ]);
  await expect(inline.getByTestId("work-subtasks")).toBeVisible();
  // 실패한 카드도 사람이 접을 수 있고, 움직임 줄이기 설정이면 높이가 움직이지 않는다.
  await expect(inline.locator(":scope > .collapsible")).toHaveCSS(
    "transition-property",
    "none",
  );
  await inline.getByRole("button", { name: "접기" }).click();
  await expect(inline.getByTestId("work-subtasks")).toBeHidden();

  cards = [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "올리브영 조회", "SUCCEEDED", { report: OLIVE_REPORT }),
      line(2, "쿠팡 조회", "NEEDS_ACTION", { report: COUPANG_REPORT }),
    ]),
  ];
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("확인 필요");
  await expect(inline.getByTestId("work-subtasks")).toBeVisible();
  await expect(
    inline.getByRole("button", { name: "작업 목록 보기" }),
  ).toHaveCount(0);
  await expect(inline.getByRole("button", { name: "접기" })).toHaveCount(0);
});

test("로그인 만료로 끝난 단계에서 「다시 열기」를 누르면 그 줄과 뒤 작업이 다시 기다린다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "주문별 금액 정리",
  );
  const handoffId = "0190f5b4-0000-7000-8000-0000000000aa";
  let reopened = false;
  const lines = () =>
    reopened
      ? [
          line(1, "쿠팡 주문 내역 찾기", "BROWSER_WAIT"),
          line(2, "주문별 금액 정리", "WAITING_PREVIOUS"),
        ]
      : [
          line(1, "쿠팡 주문 내역 찾기", "TIMED_OUT", {
            timedOut: "LOGIN",
            loginExpiredSubtaskId: 1,
            expiredLogin: {
              handoffId,
              siteName: "쿠팡",
              reopen: "AVAILABLE",
            },
          }),
          line(2, "주문별 금액 정리", "SKIPPED", { loginExpiredSubtaskId: 1 }),
        ];
  await routeTasks(page, conversationId, () => [
    workCard(executionId, reopened ? "RUNNING" : "TIMED_OUT", lines()),
    workCard(
      executionId,
      reopened ? "RUNNING" : "TIMED_OUT",
      lines().slice(0, 1),
      { workId: 89 },
    ),
  ]);
  await page.route(`**/handoffs/${handoffId}/login/reopen`, (route) => {
    reopened = true;
    return route.fulfill({ status: 204 });
  });
  await page.goto(`/chat/${conversationId}`);
  const card = page.locator('[data-task-key="work:88"]');
  const single = page.locator('[data-task-key="work:89"]');
  await expect(single).toContainText("쿠팡 로그인 시간이 지났어요.");
  await expect(
    single.getByRole("button", { name: "쿠팡 로그인 다시 열기" }),
  ).toBeEnabled();
  const expired = row(card, "쿠팡 주문 내역 찾기");
  await expect(expired).toContainText("쿠팡 로그인 시간이 지났어요.");
  for (const key of ["work:88", "work:89"]) {
    expect(await touchProblems(page, `[data-task-key="${key}"]`)).toEqual([]);
  }
  await expired.getByRole("button", { name: "쿠팡 로그인 다시 열기" }).click();
  await expect(card.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(expired).toHaveAttribute("data-state", "BROWSER_WAIT");
  await expect(row(card, "주문별 금액 정리")).toHaveAttribute(
    "data-state",
    "WAITING_PREVIOUS",
  );
  await expect(page.getByTestId("login-reopen")).toHaveCount(0);
});

test("로그인 만료와 뒤 작업을 따로 세고 성공과 실패 여부에 맞게 카드 머리를 표시한다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    "주문별 금액 정리",
  );
  const expired = line(1, "쿠팡 주문 내역 찾기", "TIMED_OUT", {
    timedOut: "LOGIN",
    loginExpiredSubtaskId: 1,
  });
  const skipped = line(2, "주문별 금액 정리", "SKIPPED", {
    loginExpiredSubtaskId: 1,
  });
  await routeTasks(page, conversationId, () => [
    workCard(
      executionId,
      "SUCCEEDED",
      [expired, skipped, line(3, "지출 확인", "SUCCEEDED")],
      { partial: true },
    ),
    workCard(
      executionId,
      "FAILED",
      [expired, skipped, line(3, "지출 확인", "FAILED")],
      { workId: 89 },
    ),
    workCard(executionId, "TIMED_OUT", [expired, skipped], { workId: 90 }),
    workCard(
      executionId,
      "RUNNING",
      [expired, skipped, line(3, "지출 확인", "BROWSER_WAIT")],
      { workId: 91 },
    ),
  ]);
  await page.goto(`/chat/${conversationId}`);
  for (const [index, heading] of [
    "일부 끝남",
    "실패",
    "시간이 지났어요",
    "진행 중",
  ].entries()) {
    const card = page.locator(`[data-task-key="work:${88 + index}"]`);
    await expect(card.getByTestId("task-card-state")).toHaveText(heading);
    await expect(card.getByTestId("work-card-count")).toContainText(
      "1건 시간 지남, 1건 못 함",
    );
    await expect(row(card, expired.name)).toContainText(
      "대화에서 다시 요청해 주세요.",
    );
    await expect(row(card, skipped.name)).toContainText(
      "앞 작업의 로그인 시간이 지났어요.",
    );
    await expect(
      row(card, expired.name).getByRole("button", {
        name: /그만두기|다시 찾기/,
      }),
    ).toHaveCount(0);
    if (index !== 3)
      await expect(
        card.getByRole("button", { name: "맡긴 일 메뉴" }),
      ).toHaveCount(0);
  }
});
