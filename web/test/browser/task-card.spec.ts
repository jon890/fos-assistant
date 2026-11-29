import { expect, test } from "./fixtures.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 맡긴 일 카드와 입력창 위 「맡긴 일 N건」, 다시 열 때의 위쪽 안내, 카드의 한 줄을 본다(docs/features/mobile-default-chat/spec.md 의 REQ1,
 * REQ5-REQ8).
 * 카드 목록과 넘기기 읽기는 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000cc",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-29T00:00:00Z",
};

const SHOPPING = { code: "shopping", name: "쇼핑 담당", icon: null, color: null };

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
  const messages = (await (
    await page.request.get(`/api/chat/conversations/${conversationId}/messages`)
  ).json()) as { role: string; executionId: number | null }[];
  const executionId = messages.find(
    (message) => message.role === "ASSISTANT",
  )?.executionId;
  expect(executionId).toBeTruthy();
  return { conversationId, executionId: executionId as number };
}

function card(answerExecutionId: number, state: string, extra = {}) {
  return {
    taskId: answerExecutionId + 1000,
    answerExecutionId,
    state,
    agent: SHOPPING,
    startedAt: "2026-11-29T00:00:00Z",
    handoffIds: [],
    approvalIds: [],
    resultMessageId: null,
    resultExecutionId: null,
    ...extra,
  };
}

async function routeTasks(page: Page, conversationId: string, cards: () => unknown[]) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) => route.fulfill({ json: { cards: cards(), recheckAt: null } }),
  );
}

async function routeHandoffs(page: Page, conversationId: string, open: unknown[]) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: open }),
  );
}

test("맡긴 일은 답 아래 카드 하나로 보이고 「맡긴 일 N건」 을 눌러 고르면 그 카드로 간다", async ({ page }) => {
  const { conversationId, executionId } = await createConversation(page, `운동화 찾아 줘 ${Date.now()}`);
  await routeTasks(page, conversationId, () => [card(executionId, "RUNNING")]);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.locator('[data-testid="task-card"]:not([data-in-panel])');
  await expect(inline).toHaveCount(1);
  await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
  await expect(inline).toContainText("쇼핑 담당에게 맡긴 일");
  // 대화방은 맨 아래가 보이고 입력창이 있다(REQ1).
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
  await expect(page.getByTestId("assistant-message").last()).toBeInViewport();

  const summary = page.getByTestId("todo-summary");
  await expect(summary).toHaveText("맡긴 일 1건");
  await summary.click();
  const inPanel = page.locator('[data-testid="task-card"][data-in-panel="true"]');
  await expect(inPanel).toHaveCount(1);
  await inPanel.getByRole("button", { name: "이 카드로 가기" }).click();
  await expect(inPanel).toHaveCount(0);
  await expect(inline).toBeInViewport();
});

test("확인이 필요한 카드는 그 안에 넘기기 단추가 보이고, 다시 열면 위쪽 안내를 눌러 그 카드로 간다", async ({ page }) => {
  const { conversationId, executionId } = await createConversation(page, `로그인 필요한 쇼핑 ${Date.now()}`);
  await routeHandoffs(page, conversationId, [HANDOFF]);
  await routeTasks(page, conversationId, () => [
    card(executionId, "NEEDS_ACTION", { handoffIds: [HANDOFF.handoffId] }),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.locator('[data-testid="task-card"]:not([data-in-panel])');
  await expect(inline.getByTestId("task-card-state")).toHaveText("확인 필요");
  await expect(inline.getByRole("button", { name: "내 브라우저 열기" })).toBeVisible();
  // 카드 안의 넘기기는 따로 세지 않는다. 맡긴 일 하나가 한 건이다(DECISION19).
  await expect(page.getByTestId("todo-summary")).toHaveText("맡긴 일 1건");

  const notice = page.getByTestId("attention-notice");
  await expect(notice).toHaveText("확인할 일 1건");
  await notice.click();
  await expect(notice).toHaveCount(0);
  await expect(inline).toBeInViewport();
});

test("끝난 카드는 한 줄로 접혀 수에서 빠지고, 실패한 카드의 「다시 맡기기」 는 원래 요청을 입력창에 채운다", async ({ page }) => {
  const question = `택배 조회해 줘 ${Date.now()}`;
  const { conversationId, executionId } = await createConversation(page, question);
  let cards: unknown[] = [card(executionId, "SUCCEEDED", { resultExecutionId: executionId })];
  await routeTasks(page, conversationId, () => cards);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.locator('[data-testid="task-card"]:not([data-in-panel])');
  await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
  await expect(inline.getByRole("button", { name: "결과 보기" })).toBeVisible();
  await expect(page.getByTestId("todo-summary")).toHaveCount(0);

  cards = [card(executionId, "FAILED")];
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("실패했어요");
  await inline.getByRole("button", { name: "다시 맡기기" }).click();
  await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue(question);

  cards = [card(executionId, "STOPPED")];
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("그만뒀어요");
  await expect(inline.getByRole("button")).toHaveCount(0);
});

test("맡긴 일에 딸린 승인은 대화 안 카드에 그리고 「맡긴 일 N건」 에서 따로 세지 않는다", async ({ page }) => {
  const { conversationId, executionId } = await createConversation(page, `메모 맡기기 ${Date.now()}`);
  const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201aa";
  await page.route(`**/api/chat/conversations/${conversationId}/connector-actions`, (route: Route) =>
    route.fulfill({
      json: [
        {
          actionId,
          connectorId: "demo-notes",
          toolName: "write_note",
          title: "메모 쓰기",
          risk: "WRITE",
          status: "PENDING",
          argsJson: JSON.stringify({ title: "장보기" }),
          resultText: null,
          errorCode: null,
          createdAt: "2026-11-29T00:00:00Z",
          expiresAt: "2026-11-30T00:00:00Z",
          grantAllowed: true,
          hiddenArgs: false,
        },
      ],
    }),
  );
  await routeTasks(page, conversationId, () => [
    card(executionId, "NEEDS_ACTION", { approvalIds: [actionId] }),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const inline = page.locator('[data-testid="task-card"]:not([data-in-panel])');
  await expect(inline.getByTestId("approval-card")).toHaveCount(1);
  await expect(page.getByTestId("todo-summary")).toHaveText("맡긴 일 1건");
  await page.getByTestId("todo-summary").click();
  const inPanel = page.locator('[data-testid="task-card"][data-in-panel="true"]');
  await expect(inPanel).toContainText("승인을 기다려요");
  // 패널에는 같은 승인 카드를 다시 그리지 않는다.
  await expect(page.getByTestId("approval-list")).toHaveCount(0);
});

test("카드가 달린 답이 대화 안에 보이지 않으면 그 카드의 승인은 패널에 남고 수는 한 건이다", async ({ page }) => {
  const { conversationId, executionId } = await createConversation(page, `숨은 답 ${Date.now()}`);
  const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201bb";
  await page.route(`**/api/chat/conversations/${conversationId}/connector-actions`, (route: Route) =>
    route.fulfill({
      json: [
        {
          actionId,
          connectorId: "demo-notes",
          toolName: "write_note",
          title: "메모 쓰기",
          risk: "WRITE",
          status: "PENDING",
          argsJson: JSON.stringify({ title: "장보기" }),
          resultText: null,
          errorCode: null,
          createdAt: "2026-11-29T00:00:00Z",
          expiresAt: "2026-11-30T00:00:00Z",
          grantAllowed: true,
          hiddenArgs: false,
        },
      ],
    }),
  );
  // 답 없이 끝난 실행처럼 대화에 그 답이 없는 카드다.
  await routeTasks(page, conversationId, () => [
    card(executionId + 999_999, "NEEDS_ACTION", { approvalIds: [actionId] }),
  ]);
  await page.goto(`/chat/${conversationId}`);

  await expect(page.locator('[data-testid="task-card"]:not([data-in-panel])')).toHaveCount(0);
  await expect(page.getByTestId("todo-summary")).toHaveText("맡긴 일 1건");
  await page.getByTestId("todo-summary").click();
  await expect(page.getByTestId("approval-list").getByTestId("approval-card")).toHaveCount(1);
});

test("휴대폰 폭에서 카드의 작은 단추는 보이는 크기는 그대로 두고 누르는 높이가 44px 이상이다", async ({ page }, testInfo) => {
  const question = `누르기 쉬운 단추 ${Date.now()}`;
  const { conversationId, executionId } = await createConversation(page, question);
  await routeTasks(page, conversationId, () => [card(executionId, "FAILED")]);
  await page.goto(`/chat/${conversationId}`);

  const retry = page
    .locator('[data-testid="task-card"]:not([data-in-panel])')
    .getByRole("button", { name: "다시 맡기기" });
  await expect(retry).toBeVisible();
  const box = (await retry.boundingBox())!;
  // 보이는 단추는 24px 그대로다.
  expect(Math.round(box.height)).toBe(24);
  const hitHeight = await retry.evaluate((el) => getComputedStyle(el, "::after").height);
  if (testInfo.project.name === "mobile") {
    expect(parseFloat(hitHeight)).toBeGreaterThanOrEqual(44);
    // 단추 밖 위아래 9px 을 눌러도 그 단추가 받는다.
    const x = box.x + box.width / 2;
    for (const y of [box.y - 9, box.y + box.height + 9]) {
      const hit = await page.evaluate(
        ([px, py]) => document.elementFromPoint(px!, py!)?.closest("button")?.textContent ?? null,
        [x, y],
      );
      expect(hit).toBe("다시 맡기기");
    }
    await page.mouse.click(x, box.y - 9);
    await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue(question);
  } else {
    // 넓은 화면에서는 누르는 영역을 넓히지 않는다.
    expect(hitHeight).toBe("auto");
  }
});

test("진행 중 카드의 한 줄은 도구 문구에서 중간 안내로 바뀌고 대화에는 새 줄이 생기지 않으며, 새로 고쳐도 남고 끝나면 사라진다", async ({ page }) => {
  const { conversationId, executionId } = await createConversation(page, `운동화 검색 ${Date.now()}`);
  let cards: unknown[] = [
    card(executionId, "RUNNING", { progress: { text: null, toolName: "web_search", connector: null } }),
  ];
  await routeTasks(page, conversationId, () => cards);
  // 대화 단위 SSE 는 테스트가 풀어 줄 때 task_progress 하나만 보내고, 다시 연결하면 사건 없이 붙잡아 둔다.
  let release = () => {};
  const released = new Promise<void>((resolve) => {
    release = resolve;
  });
  let sent = false;
  await page.route(`**/api/chat/conversations/${conversationId}/events`, async (route: Route) => {
    if (sent) {
      await new Promise(() => {});
      return;
    }
    await released;
    sent = true;
    await route.fulfill({
      status: 200,
      headers: { "content-type": "text/event-stream" },
      body: `data: ${JSON.stringify({ type: "task_progress", conversationId })}\n\n`,
    });
  });
  await page.goto(`/chat/${conversationId}`);

  const inline = page.locator('[data-testid="task-card"]:not([data-in-panel])');
  const line = inline.getByTestId("task-card-progress");
  await expect(line).toHaveText("검색하고 있어요");
  await expect(line).not.toHaveAttribute("data-interim", "true");
  const messages = await page.getByTestId("assistant-message").count();

  cards = [
    card(executionId, "RUNNING", {
      progress: { text: "운동화 3개를 찾았어요. 가격을 비교할게요", toolName: null, connector: null },
    }),
  ];
  release();
  await expect(line).toContainText("운동화 3개를 찾았어요. 가격을 비교할게요");
  await expect(line).toContainText("비서 안내");
  await expect(line).toHaveAttribute("data-interim", "true");
  await expect(page.getByTestId("assistant-message")).toHaveCount(messages);

  await page.reload();
  await expect(line).toContainText("운동화 3개를 찾았어요");

  cards = [card(executionId, "SUCCEEDED", { resultExecutionId: executionId })];
  await page.reload();
  await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
  await expect(line).toHaveCount(0);
});
