import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import { advanceClockUntil } from "./helpers.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 맡은 에이전트의 질문 카드를 본다(docs/features/agent/delegated-ask/spec.md 의 REQ2, REQ4, REQ6, design.md 의 「화면」).
 * 카드 목록과 답 API 는 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 360px 로 줄여 본다.
 */

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};
const LEDGER = { code: "ledger", name: "가계부 담당", icon: null, color: null };
const SCOUT = { code: "scout", name: "조회 담당", icon: null, color: null };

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

/** REQ2 의 결제 카드 질문이다. 서버 `WorkAskView` 모양 그대로다. */
const CARD_QUESTION = {
  header: "결제 카드",
  text: "가계부에 어느 카드 결제를 넣을까요?",
  why: "결제 카드가 둘이에요. 가계부에 어느 쪽을 넣을지 정해야 해요",
  multiple: false,
  options: [
    { label: "국민카드", emoji: null, description: null, recommended: false },
    { label: "신한카드", emoji: null, description: null, recommended: true },
  ],
  reason: "지난달에도 생활비는 신한카드로만 넣었어요",
};

const MONTH_QUESTION = {
  header: "기간",
  text: "어느 달까지 넣을까요?",
  why: "내역이 석 달 치 있어요",
  multiple: false,
  options: [],
  reason: null,
};

/** 여러 개 고르는 질문이다. 권장 조합(식비, 생활용품)이 미리 골라진다. */
const CATEGORY_QUESTION = {
  header: "분류",
  text: "어느 분류를 넣을까요?",
  why: "분류가 셋이에요",
  multiple: true,
  options: [
    { label: "식비", emoji: null, description: null, recommended: true },
    { label: "교통", emoji: null, description: null, recommended: false },
    { label: "생활용품", emoji: null, description: null, recommended: true },
  ],
  reason: "가계부에는 늘 두 분류만 넣었어요",
};

function ask(askId: number, extra: Partial<Ask> = {}): Ask {
  return {
    askId,
    agent: LEDGER,
    questions: [CARD_QUESTION],
    state: "OPEN",
    closedReason: null,
    answers: null,
    askedAt: "2026-12-06T00:00:00Z",
    ...extra,
  };
}

type Ask = NonNullable<TaskCard["asks"]>[number];

function line(
  subtaskId: number,
  name: string,
  state: Line["state"],
  extra: Partial<Line> = {},
): Line {
  return {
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
    ...extra,
  };
}

type Line = TaskCard["subtasks"][number];

function workCard(
  answerExecutionId: number | null,
  state: TaskCard["state"],
  subtasks: Line[],
) {
  return taskCardFixture({
    workId: 88,
    answerExecutionId,
    state,
    agent: subtasks.length === 1 ? subtasks[0].agent : SHOPPING,
    startedAt: "2026-12-06T00:00:00Z",
    workTitle: "이번 달 가계부 정리",
    subtasks,
    asks: subtasks.flatMap((row) => row.asks),
  });
}

/** 카드 목록을 대역하고 읽은 수를 센다. `recheck` 면 답마다 곧 다시 읽게 한다. */
async function routeTasks(
  page: Page,
  conversationId: string,
  cards: () => unknown[],
  recheck = false,
) {
  const reads = { count: 0 };
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) => {
      reads.count += 1;
      return route.fulfill({
        json: {
          cards: cards(),
          recheckAt: recheck ? new Date().toISOString() : null,
        },
      });
    },
  );
  return reads;
}

/** `recheckAt` 이 지금이면 화면은 1초 뒤 카드를 다시 읽는다. 화면의 `nextReadDelay` 가 더하는 1초와 같다. */
const CARD_RECHECK_MS = 1_000;

/** 답 API 를 대역하고 받은 경로와 본문을 남긴다. */
async function routeAnswer(
  page: Page,
  conversationId: string,
  reply: () => { status: number; json: unknown },
) {
  const calls: { path: string; body: unknown }[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/asks/*/answer`,
    (route: Route) => {
      calls.push({
        path: new URL(route.request().url()).pathname,
        body: route.request().postDataJSON(),
      });
      return route.fulfill(reply());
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

/** 맡은 에이전트의 보고다. 질문 카드는 그때까지의 보고 아래에 온다(multi-task-card spec DECISION42) */
const LEDGER_REPORT: NonNullable<Line["report"]> = {
  steps: false,
  kind: "ledger",
  basis: "이번 달 가계부",
  summary: "카드 내역 12건을 찾았어요",
  fields: [],
  nextAction: null,
  view: null,
};

/** 앞 요소가 문서 순서로 뒤 요소보다 먼저 오는지 본다 */
async function expectBefore(first: Locator, second: Locator) {
  const handle = await second.elementHandle();
  expect(
    await first.evaluate(
      (a, b) =>
        Boolean(
          b && a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING,
        ),
      handle,
    ),
  ).toBe(true);
}

function userMessages(page: Page) {
  return page.getByTestId("user-message");
}

test("줄 안의 질문 카드는 왜 묻는지와 미리 고른 권장, 이유, 물은 에이전트를 보이고, 보내면 대화에 메시지 없이 답 API 를 한 번 부른다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `가계부 질문 ${Date.now()}`,
  );
  const open = ask(41, {
    agent: SCOUT,
    questions: [CARD_QUESTION, MONTH_QUESTION, CATEGORY_QUESTION],
  });
  const chosen = [["국민카드"], ["11월까지"], ["식비", "생활용품"]];
  let cards: unknown[] = [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "카드 내역 조회", "SUCCEEDED"),
      line(2, "가계부에 넣기", "NEEDS_ACTION", {
        agent: LEDGER,
        asks: [open],
        report: LEDGER_REPORT,
      }),
    ]),
  ];
  // 답마다 곧 다시 읽어, 카드를 다시 읽어도 고른 값과 직접 입력이 남는지 본다(rule-61).
  const reads = await routeTasks(page, conversationId, () => cards, true);
  const calls = await routeAnswer(page, conversationId, () => ({
    status: 200,
    json: { askId: 41, state: "ANSWERED", answers: chosen },
  }));
  // 카드 다시 읽기는 `recheckAt` 뒤 1초마다 온다. 그 기다림은 가상 시계로 앞당긴다.
  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  const card = row(inline, "가계부에 넣기").getByTestId("delegated-ask");
  await expect(card).toHaveAttribute("data-ask-id", "41");
  // 확인 필요인 줄은 보고를 펼친 채 보이고, 질문 카드는 그 보고 아래에 있다.
  await expectBefore(
    row(inline, "가계부에 넣기").getByTestId("work-report"),
    card,
  );
  // 하위 작업 안에서 다시 맡긴 실행의 질문은 누가 묻는지 이름표가 있다(REQ3).
  await expect(card.getByTestId("delegated-ask-agent")).toHaveText(
    "조회 담당의 질문",
  );
  await expect(card.getByTestId("ask-why")).toHaveText([
    CARD_QUESTION.why,
    MONTH_QUESTION.why,
    CATEGORY_QUESTION.why,
  ]);
  await expect(card.getByTestId("ask-reason")).toHaveText([
    `추천 이유 ${CARD_QUESTION.reason}`,
    `추천 이유 ${CATEGORY_QUESTION.reason}`,
  ]);
  // 권장은 앞에 서고 그 바로 아래에 이유가 있다(DECISION9). 여러 개 고르는 질문은 권장 조합 뒤에 있다.
  const cardOptions = card.getByTestId("ask-options").nth(0);
  const categoryOptions = card.getByTestId("ask-options").nth(1);
  await expect(cardOptions.locator("> *")).toHaveText([
    /신한카드/,
    `추천 이유 ${CARD_QUESTION.reason}`,
    /국민카드/,
    "직접 입력",
  ]);
  await expect(categoryOptions.locator("> *")).toHaveText([
    /식비/,
    /생활용품/,
    `추천 이유 ${CATEGORY_QUESTION.reason}`,
    /교통/,
    "직접 입력",
  ]);
  await expect(card.getByRole("radio", { name: /신한카드/ })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: /식비/ })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: /생활용품/ })).toBeChecked();
  await expect(card.getByRole("checkbox", { name: /교통/ })).not.toBeChecked();
  // 선택지 없는 질문은 직접 입력 칸만 있다.
  const month = card.getByRole("textbox", { name: "기간 직접 입력" });
  await expect(month).toBeVisible();
  await expect(card.getByTestId("ask-submit")).toBeDisabled();
  const turns = await userMessages(page).count();
  // 360px 폭에서도 세 질문과 이유가 화면 밖으로 넘치지 않는다.
  expect(
    await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    ),
  ).toBeLessThanOrEqual(0);
  await page.screenshot({
    path: testInfo.outputPath("delegated-ask-open.png"),
  });

  await card.getByRole("radio", { name: /국민카드/ }).check();
  await month.fill("11월까지");
  const seen = reads.count;
  await advanceClockUntil(
    page,
    CARD_RECHECK_MS,
    () => reads.count > seen + 1,
    "고른 뒤 두 번 다시 읽은 카드",
  );
  await expect(month).toHaveValue("11월까지");
  await expect(card.getByRole("radio", { name: /국민카드/ })).toBeChecked();

  // 보낸 뒤 늦게 온 다시 읽기가 아직 열린 질문을 돌려줘도 카드는 다시 열리지 않는다(rule-68).
  await card.getByTestId("ask-submit").click();
  await expect(card.getByTestId("ask-answered")).toContainText("선택했어요");
  await expect(card.getByTestId("ask-answered")).toContainText(
    "국민카드 / 11월까지 / 식비, 생활용품",
  );
  const afterSend = reads.count;
  await advanceClockUntil(
    page,
    CARD_RECHECK_MS,
    () => reads.count > afterSend + 1,
    "보낸 뒤 두 번 다시 읽은 카드",
  );
  await expect(card.getByTestId("ask-answered")).toBeVisible();
  // 답한 질문은 한 줄로 줄고 누를 수 있는 선택지가 남지 않는다.
  await expect(card.getByTestId("ask-answered-name")).toHaveText(
    "결제 카드, 기간, 분류",
  );
  await expect(card.getByRole("radio")).toHaveCount(0);
  await expect(card.getByTestId("ask-submit")).toHaveCount(0);

  // 서버가 답함으로 읽으면 그 줄은 다시 진행 중이다(REQ4).
  cards = [
    workCard(executionId, "RUNNING", [
      line(1, "카드 내역 조회", "SUCCEEDED"),
      line(2, "가계부에 넣기", "RUNNING", {
        agent: LEDGER,
        asks: [{ ...open, state: "ANSWERED", answers: chosen }],
      }),
    ]),
  ];
  await expect(
    row(inline, "가계부에 넣기").getByTestId("work-subtask-state"),
  ).toHaveText("진행 중이에요");
  await expect(card).toHaveAttribute("data-state", "ANSWERED");
  await expect(card.getByTestId("ask-answered")).toContainText(
    "국민카드 / 11월까지 / 식비, 생활용품",
  );
  expect(calls).toEqual([
    {
      path: `/api/chat/conversations/${conversationId}/works/88/asks/41/answer`,
      body: { answers: chosen, selectedOptionIndexes: [[0], [], [0, 2]] },
    },
  ]);
  // 답은 비서를 거치지 않아 대화에 내 메시지가 생기지 않는다(REQ4).
  await expect(userMessages(page)).toHaveCount(turns);
  // 긴 답은 카드 안에서 말줄임되고, 줄과 카드가 옆으로 넘치지 않는다.
  const cardBox = (await inline.boundingBox())!;
  const lineBox = (await card.getByTestId("ask-answered").boundingBox())!;
  expect(lineBox.x + lineBox.width).toBeLessThanOrEqual(
    cardBox.x + cardBox.width,
  );
  await page.screenshot({
    path: testInfo.outputPath("delegated-ask-answered.png"),
  });

  // 누르면 원래 질문과 고른 답을 글로 펼친다. 직접 입력한 답도 보인다.
  await card.getByTestId("ask-answered").click();
  await expect(card.getByTestId("ask-why")).toHaveCount(3);
  await expect(
    card.locator('[data-testid="ask-past-option"][data-chosen="true"]'),
  ).toHaveText(["국민카드", "11월까지", "식비", "생활용품"]);
  await expect(card.getByRole("button")).toHaveCount(1);
  expect(
    await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    ),
  ).toBeLessThanOrEqual(0);
  await page.screenshot({
    path: testInfo.outputPath("delegated-ask-answered-open.png"),
  });
});

test("질문과 왜 묻는지에 든 줄바꿈은 답하기 전과 답한 뒤의 카드에서 줄로 보인다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `여러 줄 질문 ${Date.now()}`,
  );
  const text =
    "아래 전문으로 등록할까요?\n\n상태: 지켜보는 중\n다음 확인일: 2027-05-18";
  const why = "함께 쓰는 사람도 보는 글입니다.\n주문이 아닙니다.";
  const open = ask(42, {
    agent: null,
    questions: [{ ...CARD_QUESTION, text, why }],
  });
  let cards = [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "가설 적기", "NEEDS_ACTION", { agent: LEDGER, asks: [open] }),
    ]),
  ];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);

  // innerText 는 그려진 줄을 준다. 줄바꿈이 빈칸으로 접히면 한 줄로 나온다.
  const card = page.getByTestId("task-card").getByTestId("delegated-ask");
  await expect(card.locator("legend")).toContainText("아래 전문으로");
  const drawn = (found: Locator) =>
    found.evaluate((node: HTMLElement) => node.innerText);
  expect(await drawn(card.locator("legend"))).toContain(text);
  expect(await drawn(card.getByTestId("ask-why"))).toBe(why);
  await page.screenshot({ path: testInfo.outputPath("ask-lines.png") });

  cards = [
    workCard(executionId, "RUNNING", [
      line(1, "가설 적기", "RUNNING", {
        agent: LEDGER,
        asks: [{ ...open, state: "ANSWERED", answers: [["국민카드"]] }],
      }),
    ]),
  ];
  await page.reload();
  await card.getByTestId("ask-answered").click();
  expect(await drawn(card)).toContain(text);
  expect(await drawn(card.getByTestId("ask-why"))).toBe(why);
});

test("하위 작업이 하나인 일 카드의 질문은 고르면 바로 한 번만 보내고, 이미 답한 질문이면 알리고 카드를 다시 읽는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `한 줄 질문 ${Date.now()}`,
  );
  const cards = [
    workCard(executionId, "NEEDS_ACTION", [
      line(5, "가계부에 넣기", "NEEDS_ACTION", {
        agent: LEDGER,
        asks: [ask(51)],
        report: LEDGER_REPORT,
      }),
    ]),
  ];
  const reads = await routeTasks(page, conversationId, () => cards);
  const calls = await routeAnswer(page, conversationId, () => ({
    status: 409,
    json: { code: "ASK_ALREADY_ANSWERED" },
  }));
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  await expect(inline.getByTestId("work-subtask")).toHaveCount(0);
  const card = inline.getByTestId("delegated-ask");
  await expect(card.getByTestId("delegated-ask-agent")).toHaveCount(0);
  await expectBefore(inline.getByTestId("work-report"), card);
  await expect(card.getByTestId("ask-why")).toHaveText(CARD_QUESTION.why);
  // 질문 하나에 하나만 고르면 누르는 즉시 보낸다. 권장은 미리 눌린 모양이다.
  await expect(card.getByRole("button", { name: /신한카드/ })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  const before = reads.count;
  // 같은 틀에서 두 번 눌러도 답 API 는 한 번만 부른다.
  await card
    .getByRole("button", { name: /국민카드/ })
    .evaluate((button: HTMLButtonElement) => {
      button.click();
      button.click();
    });

  await expect(card.getByTestId("ask-error")).toHaveText(
    "이미 답한 질문이에요.",
  );
  await expect.poll(() => reads.count).toBeGreaterThan(before);
  expect(calls.map((call) => call.body)).toEqual([
    { answers: [["국민카드"]], selectedOptionIndexes: [[0]] },
  ]);
});

test("저장 선택지는 저장할 긴 글을 줄바꿈까지 자르지 않고 보인다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `저장할 글 ${Date.now()}`,
  );
  const lines = Array.from({ length: 60 }, (_, at) => `- 찾는 직무 ${at + 1}`);
  const description = `고르면 기존 기억을 이 내용으로 바꿔요(기본). 「커리어: 역할 선호」\n${lines.join("\n")}`;
  const cards = [
    workCard(executionId, "NEEDS_ACTION", [
      line(5, "공고 추천", "NEEDS_ACTION", {
        asks: [
          ask(51, {
            questions: [
              {
                ...CARD_QUESTION,
                options: [
                  {
                    label: "이번만 쓰기",
                    emoji: null,
                    description: null,
                    recommended: true,
                  },
                  {
                    label: "저장하고 추천",
                    emoji: null,
                    description,
                    recommended: false,
                  },
                ],
              },
            ],
          }),
        ],
      }),
    ]),
  ];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);

  const option = page
    .getByTestId("task-card")
    .getByTestId("delegated-ask")
    .getByRole("button", { name: /저장하고 추천/ });
  await expect(option).toContainText("찾는 직무 60");
  const shown = await option.evaluate((button: HTMLElement) => ({
    text: button.innerText,
    hidden:
      button.scrollHeight > button.clientHeight + 1 ||
      button.scrollWidth > button.clientWidth + 1,
  }));
  expect(shown.text).toContain(lines.join("\n"));
  expect(shown.hidden).toBe(false);
});

test("아침 브리핑의 질문 카드에서 선택지와 같은 글을 직접 입력하면 선택 번호 없이 보낸다", async ({
  page,
}) => {
  const { conversationId } = await createConversation(
    page,
    `아침 브리핑 질문 ${Date.now()}`,
  );
  const chosen = [["국민카드"]];
  await routeTasks(page, conversationId, () => [
    workCard(null, "NEEDS_ACTION", [
      line(5, "가계부에 넣기", "NEEDS_ACTION", {
        agent: LEDGER,
        asks: [ask(55)],
      }),
    ]),
  ]);
  const calls = await routeAnswer(page, conversationId, () => ({
    status: 200,
    json: { askId: 55, state: "ANSWERED", answers: chosen },
  }));
  await page.goto(`/chat/${conversationId}`);

  const card = page.getByTestId("task-card");
  const question = card.getByTestId("delegated-ask");
  await expect(question).toBeVisible();
  await expectBefore(page.getByTestId("assistant-message").last(), card);
  await question.getByRole("button", { name: /직접 입력/ }).click();
  await question
    .getByRole("textbox", { name: "결제 카드 직접 입력" })
    .fill("국민카드");
  await question.getByTestId("ask-custom-submit").click();
  await expect(question.getByTestId("ask-answered")).toContainText("국민카드");
  expect(calls).toEqual([
    {
      path: `/api/chat/conversations/${conversationId}/works/88/asks/55/answer`,
      body: { answers: chosen },
    },
  ]);
});

test("아침 브리핑이 맡긴 일이 끝나면 카드는 대화 끝이 아니라 결과 답 아래에 한 줄 질문으로 남고, 결과 답이 화면에 없으면 그리지 않는다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `아침 브리핑 결과 ${Date.now()}`,
  );
  const next = await page.request.post("/api/chat", {
    data: {
      text: "그 뒤에 나눈 다른 이야기",
      agentCode: "browser",
      conversationId,
    },
  });
  expect(next.ok()).toBeTruthy();
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: { id: number; role: string }[] };
  const firstQuestion = messages.find((message) => message.role === "USER")!.id;
  const card = (state: TaskCard["state"], extra: Partial<TaskCard> = {}) => ({
    ...workCard(null, state, [
      line(5, "가계부에 넣기", state === "RUNNING" ? "RUNNING" : "SUCCEEDED", {
        agent: LEDGER,
        asks: [ask(55, { state: "ANSWERED", answers: [["국민카드"]] })],
      }),
    ]),
    ...extra,
  });
  let cards: unknown[] = [card("RUNNING")];
  await routeTasks(page, conversationId, () => cards);

  const task = page.getByTestId("task-card");
  const answers = page.getByTestId("assistant-message");
  await test.step("진행 중이면 대화 끝에 있다", async () => {
    await page.goto(`/chat/${conversationId}`);
    await expect(task).toHaveAttribute("data-state", "RUNNING");
    await expect(answers).toHaveCount(2);
    await expectBefore(answers.nth(1), task);
  });
  await test.step("끝나면 결과 답 아래, 뒤 대화 위에 있다", async () => {
    cards = [card("SUCCEEDED", { resultExecutionId: executionId })];
    await page.reload();
    await expect(task).toHaveAttribute("data-state", "SUCCEEDED");
    await expect(task).toHaveCount(1);
    await expectBefore(answers.nth(0), task);
    await expectBefore(task, page.getByTestId("user-message").nth(1));
    await expect(task.getByTestId("ask-answered")).toContainText(
      "선택했어요국민카드",
    );
    await expect(task.getByRole("button", { name: /신한카드/ })).toHaveCount(0);
    await page.screenshot({
      path: testInfo.outputPath("briefing-task-ended.png"),
    });
  });
  await test.step("결과 답 없이 실패하면 마지막으로 사람 차례가 된 메시지 아래에 남는다", async () => {
    cards = [
      card("FAILED", {
        movedAt: "2026-12-06T00:01:00Z",
        movedAfterMessageId: firstQuestion,
      }),
    ];
    await page.reload();
    await expect(task).toHaveAttribute("data-state", "FAILED");
    await expectBefore(page.getByTestId("user-message").nth(0), task);
    await expectBefore(task, answers.nth(0));
  });
  await test.step("결과 답이 화면에 없으면 대화 끝에도 그리지 않는다", async () => {
    cards = [card("SUCCEEDED", { resultExecutionId: executionId + 100_000 })];
    const read = page.waitForResponse(
      `**/api/chat/conversations/${conversationId}/tasks`,
    );
    await page.reload();
    await (await read).finished();
    await expect(answers).toHaveCount(2);
    await expect(task).toHaveCount(0);
  });
});

test("그만둔 줄과 끝나지 못한 줄의 질문 카드는 흐리고 닫힌 까닭을 보이며 누를 수 없다", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `닫힌 질문 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [
    workCard(executionId, "RUNNING", [
      line(1, "카드 내역 조회", "RUNNING"),
      line(2, "가계부에 넣기", "STOPPED", {
        agent: LEDGER,
        asks: [ask(61, { state: "CLOSED", closedReason: "STOPPED" })],
      }),
      line(3, "영수증 정리", "FAILED", {
        agent: LEDGER,
        asks: [ask(62, { state: "CLOSED", closedReason: "ENDED" })],
      }),
    ]),
  ]);
  const calls = await routeAnswer(page, conversationId, () => ({
    status: 200,
    json: {},
  }));
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  const stopped = row(inline, "가계부에 넣기").getByTestId("delegated-ask");
  const ended = row(inline, "영수증 정리").getByTestId("delegated-ask");
  await expect(stopped.getByTestId("ask-closed")).toHaveText("그만둔 일이에요");
  await expect(ended.getByTestId("ask-closed")).toHaveText(
    "끝나지 못한 일이에요",
  );
  for (const card of [stopped, ended]) {
    await expect(card.getByTestId("ask-card")).toHaveAttribute(
      "data-state",
      "closed",
    );
    await expect(
      card.getByTestId("ask-card").locator(".opacity-50").first(),
    ).toBeVisible();
    await expect(card.getByRole("button", { name: /국민카드/ })).toBeDisabled();
    // 닫힌 카드는 답하지 않은 카드라 권장을 고른 것처럼 보이지 않는다.
    await expect(
      card.getByRole("button", { name: /신한카드/ }),
    ).toHaveAttribute("aria-pressed", "false");
  }
  await page.screenshot({
    path: testInfo.outputPath("delegated-ask-closed.png"),
  });
  expect(calls).toEqual([]);
});

test("확인 필요인 줄을 그만두면 그 줄의 열린 질문 카드가 닫혀 그만둔 일이라고 보이고 누를 수 없다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `질문 그만두기 ${Date.now()}`,
  );
  const after = () =>
    workCard(executionId, "RUNNING", [
      line(1, "카드 내역 조회", "RUNNING"),
      line(2, "가계부에 넣기", "STOPPED", {
        agent: LEDGER,
        asks: [ask(71, { state: "CLOSED", closedReason: "STOPPED" })],
      }),
    ]);
  let cards: unknown[] = [
    workCard(executionId, "NEEDS_ACTION", [
      line(1, "카드 내역 조회", "RUNNING"),
      line(2, "가계부에 넣기", "NEEDS_ACTION", {
        agent: LEDGER,
        asks: [ask(71)],
      }),
    ]),
  ];
  await routeTasks(page, conversationId, () => cards);
  await page.route(
    `**/api/chat/conversations/${conversationId}/works/*/subtasks/*/stop`,
    (route: Route) =>
      route.fulfill({ json: { result: "STOPPED", card: after() } }),
  );
  const calls = await routeAnswer(page, conversationId, () => ({
    status: 200,
    json: {},
  }));
  await page.goto(`/chat/${conversationId}`);

  const inline = page.getByTestId("task-card");
  const card = row(inline, "가계부에 넣기").getByTestId("delegated-ask");
  await expect(card.getByRole("button", { name: /국민카드/ })).toBeEnabled();
  await row(inline, "가계부에 넣기")
    .getByRole("button", { name: "가계부에 넣기 그만두기" })
    .click();
  cards = [after()];
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "그만두기" })
    .click();

  await expect(
    row(inline, "가계부에 넣기").getByTestId("work-subtask-state"),
  ).toHaveText("그만뒀어요");
  await expect(card.getByTestId("ask-closed")).toHaveText("그만둔 일이에요");
  await expect(card.getByRole("button", { name: /국민카드/ })).toBeDisabled();
  expect(calls).toEqual([]);
});
