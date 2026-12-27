import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

/**
 * 사람 차례가 된 일 카드가 대화 맨 아래로 옮겨 오고, 원래 자리에 한 줄이 남으며, 진행 중 줄이 최근 동작 세 줄을 보이는지 본다
 * (docs/features/agent/work-in-view/spec.md 의 REQ1, REQ2, REQ3). 카드 목록과 줄 API 는 대역하고 대화와 답은 실제로 저장한다.
 * 휴대폰 폭은 스펙대로 360px 로 줄여 본다. 옮길지와 옮길 자리의 판단은 test/unit/task-card-moved.test.ts 가 본다.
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

type Message = {
  id: number;
  role: string;
  executionId: number | null;
  content: string;
};

/** 질문 셋과 답 셋을 저장한 대화를 만든다. 첫 답이 일을 맡긴 답이다. */
async function conversationWithLaterTurns(page: Page) {
  const stamp = Date.now();
  const created = await page.request.post("/api/chat", {
    data: { text: `구매 준비 맡겨 줘 ${stamp}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  for (const text of [`날씨 알려 줘 ${stamp}`, `일정 알려 줘 ${stamp}`]) {
    const sent = await page.request.post("/api/chat", {
      data: { conversationId, text, agentCode: "browser" },
    });
    expect(sent.ok()).toBeTruthy();
  }
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: Message[] };
  const answers = messages.filter((message) => message.role === "ASSISTANT");
  expect(answers).toHaveLength(3);
  return {
    conversationId,
    delegatedBy: answers[0].executionId as number,
    lastAnsweredBy: answers[2].executionId as number,
    lastMessageId: messages.at(-1)?.id as number,
    lastQuestion: `일정 알려 줘 ${stamp}`,
  };
}

type Line = TaskCard["subtasks"][number];

function line(state: Line["state"], extra: Partial<Line> = {}): Line {
  return {
    subtaskId: 7,
    offerIds: [],
    asks: [],
    lastStepAt: null,
    name: "구매 준비",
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

function workCard(
  answerExecutionId: number,
  state: TaskCard["state"],
  extra: Partial<TaskCard> = {},
  lineExtra: Partial<Line> = {},
) {
  const lineState: Line["state"] =
    state === "NEEDS_ACTION"
      ? "NEEDS_ACTION"
      : state === "SUCCEEDED"
        ? "SUCCEEDED"
        : "RUNNING";
  return taskCardFixture({
    workId: 91,
    answerExecutionId,
    state,
    agent: SHOPPING,
    title: "구매 준비",
    startedAt: new Date(Date.now() - 120_000).toISOString(),
    subtasks: [line(lineState, lineExtra)],
    ...extra,
  });
}

async function routeTasks(
  page: Page,
  conversationId: string,
  cards: () => unknown[],
) {
  // 답마다 곧 다시 읽으라고 해 같은 카드가 바뀌는 것을 본다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({
        json: { cards: cards(), recheckAt: new Date().toISOString() },
      }),
  );
}

/** 화면이 앞으로 돌아온 것처럼 알려 바뀐 카드를 곧바로 다시 읽게 한다. 예약한 다시 읽기(1초 뒤)를 기다리지 않는다. */
async function rereadTasks(page: Page) {
  await page.evaluate(() =>
    document.dispatchEvent(new Event("visibilitychange")),
  );
}

test("사람 차례가 된 일 카드는 그때의 마지막 메시지 아래로 옮겨 오고 원래 자리에 한 줄이 남으며, 새로 고쳐도 사람 차례가 끝나도 그 자리에 있고, 이미 맨 아래면 옮기지 않는다 @both", async ({
  page,
}) => {
  const {
    conversationId,
    delegatedBy,
    lastAnsweredBy,
    lastMessageId,
    lastQuestion,
  } = await conversationWithLaterTurns(page);
  const movedAt = new Date().toISOString();
  let cards: unknown[] = [workCard(delegatedBy, "RUNNING")];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  const movedLine = page.getByTestId("task-card-moved");
  const question = page.getByText(lastQuestion, { exact: true });
  await expect(card).toHaveCount(1);
  await expect(movedLine).toHaveCount(0);
  // 진행 중인 카드는 맡긴 답 아래, 뒤에 쌓인 질문보다 위에 있다.
  expect((await card.boundingBox())!.y).toBeLessThan(
    (await question.boundingBox())!.y,
  );

  cards = [
    workCard(delegatedBy, "NEEDS_ACTION", {
      movedAt,
      movedAfterMessageId: lastMessageId,
    }),
  ];
  await rereadTasks(page);
  // 카드는 한 곳에만 있고 마지막 메시지 아래로 옮겨 오며, 원래 자리에는 한 줄이 남는다(REQ1, REQ2).
  await expect(movedLine).toHaveCount(1);
  await expect(card).toHaveCount(1);
  await expect(movedLine).toHaveText("구매 준비 카드는 맨 아래로 옮겼어요");
  await expect(card.getByTestId("task-card-state")).toHaveText("확인 필요");
  const placedBelow = async () => {
    const lineBox = (await movedLine.boundingBox())!;
    const questionBox = (await question.boundingBox())!;
    const cardBox = (await card.boundingBox())!;
    expect(lineBox.y).toBeLessThan(questionBox.y);
    expect(cardBox.y).toBeGreaterThan(questionBox.y);
  };
  await placedBelow();
  // 이 화면에서 옮겨 오는 것을 본 카드는 펼쳐지며 나타난다. 움직임 시간을 기다리지 않고 끝 상태만 본다.
  await expect(page.locator(`[data-moved-card="work:91"]`)).toHaveAttribute(
    "data-open",
    "true",
  );

  // 원래 자리 한 줄을 누르면 옮겨 간 카드로 간다(REQ2).
  await page.evaluate(() => window.scrollTo(0, 0));
  await movedLine.click();
  await expect(card).toBeInViewport();

  // 새로 고쳐도 같은 자리이고, 옮긴 카드는 움직임 없이 바로 보인다(REQ1).
  await page.reload();
  await expect(movedLine).toHaveCount(1);
  await placedBelow();
  await expect(page.locator(`[data-moved-card="work:91"]`)).toHaveAttribute(
    "data-open",
    "true",
  );

  // 사람 차례가 끝나 다시 돌아도 카드는 옮겨 온 자리에 남는다(REQ3, DECISION5).
  cards = [
    workCard(delegatedBy, "RUNNING", {
      movedAt,
      movedAfterMessageId: lastMessageId,
    }),
  ];
  await rereadTasks(page);
  await expect(card.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(movedLine).toHaveCount(1);
  await placedBelow();

  // 사람 차례가 된 때의 마지막 메시지가 맡긴 답이면 이미 맨 아래라 옮기지 않는다. 카드는 그 답 아래에 한 장뿐이다.
  cards = [
    workCard(lastAnsweredBy, "NEEDS_ACTION", {
      movedAt,
      movedAfterMessageId: lastMessageId,
    }),
  ];
  await rereadTasks(page);
  await expect(movedLine).toHaveCount(0);
  await expect(card).toHaveCount(1);
  await expect(card.getByTestId("task-card-state")).toHaveText("확인 필요");
  await expect(page.locator("[data-moved-card]")).toHaveCount(0);
  expect((await card.boundingBox())!.y).toBeGreaterThan(
    (await question.boundingBox())!.y,
  );
});

test("진행 중인 일 카드는 맡은 에이전트의 최근 동작 세 줄을 보이고, 새 동작이 오면 바꾸며, 끝나면 세 줄을 접는다", async ({
  page,
}) => {
  const { conversationId, delegatedBy } =
    await conversationWithLaterTurns(page);
  const step = (purpose: string) => ({
    toolName: "mcp__fos_ctx__browser_page_read",
    connector: null,
    purpose,
    detail: null,
    durationMs: 2_000,
    failed: false,
    blocked: false,
  });
  let steps = [step("상품 목록 열기"), step("옵션 읽기"), step("가격 비교")];
  const asked: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/91/subtasks/7/steps*`,
    (route: Route) => {
      asked.push(new URL(route.request().url()).search);
      return route.fulfill({ json: { steps, truncated: true } });
    },
  );
  let cards: unknown[] = [
    workCard(delegatedBy, "RUNNING", {}, { stepCount: 4 }),
  ];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);

  const recent = page.getByTestId("recent-steps");
  await expect(recent.getByTestId("activity-label")).toHaveText([
    "상품 목록 열기",
    "옵션 읽기",
    "가격 비교",
  ]);
  await expect(recent).toHaveAttribute("data-open", "true");
  // 비서가 한 일과 같은 줄이라 종류 아이콘과 걸린 시간도 보인다.
  await expect(recent.getByTestId("activity-kind-icon")).toHaveCount(3);
  await expect(recent.getByTestId("activity-item").first()).toContainText(
    "2초",
  );
  // 마지막 세 줄만 읽는다.
  expect(asked.every((search) => search === "?last=3")).toBe(true);

  // 조작 수가 바뀌면 다시 읽어 새 동작을 보인다(REQ3). 여기서만 서버가 준 `recheckAt` 의 예약한 다시 읽기를 그대로 기다린다.
  steps = [step("옵션 읽기"), step("가격 비교"), step("장바구니 담기")];
  cards = [workCard(delegatedBy, "RUNNING", {}, { stepCount: 5 })];
  await expect(recent.getByTestId("activity-label")).toHaveText([
    "옵션 읽기",
    "가격 비교",
    "장바구니 담기",
  ]);

  // 끝나면 세 줄이 접힌다.
  cards = [workCard(delegatedBy, "SUCCEEDED", {}, { stepCount: 5 })];
  await rereadTasks(page);
  await expect(recent).toHaveAttribute("data-open", "false");
});

test("위로 올려 대화 중간을 읽는 동안 위쪽 카드가 맨 아래로 옮겨 가도 읽던 메시지는 같은 자리에 있다 @both", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 520 });
  const { conversationId, delegatedBy, lastMessageId } =
    await conversationWithLaterTurns(page);
  let cards: unknown[] = [workCard(delegatedBy, "RUNNING")];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("task-card");
  await expect(card).toHaveCount(1);

  // 맡긴 답 아래 카드보다 아래에 있는 둘째 질문이 화면 위쪽에 오게 올린다.
  const scroll = page.getByTestId("message-scroll");
  const reading = page.locator("[data-message-id]").nth(2);
  await reading.evaluate((element) =>
    element.scrollIntoView({ block: "start" }),
  );
  await scroll.evaluate((element) =>
    element.dispatchEvent(new Event("scroll")),
  );
  const before = (await reading.boundingBox())!.y;
  // 올리자마자 카드가 바뀌면 읽던 자리가 가끔 어긋난다. 사람이 읽는 동안처럼 예약한 다시 읽기(1초 뒤)를 기다린다.

  cards = [
    workCard(delegatedBy, "NEEDS_ACTION", {
      movedAt: new Date().toISOString(),
      movedAfterMessageId: lastMessageId,
    }),
  ];
  await expect(page.getByTestId("task-card-moved")).toHaveCount(1);
  await expect(page.locator(`[data-moved-card="work:91"]`)).toHaveAttribute(
    "data-open",
    "true",
  );
  await expect
    .poll(async () => Math.abs((await reading.boundingBox())!.y - before))
    .toBeLessThan(4);
});
