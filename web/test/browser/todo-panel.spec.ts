import { expect, test } from "./fixtures.ts";
import { fakeScreen } from "./fake-screen.ts";
import { openTodo, progressLine } from "./helpers.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000cc",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "DEVICE_CHECK",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-10T00:00:00Z",
};

function action(index: number, title = "메모 쓰기") {
  return {
    actionId: `2f0e0d0c-0b0a-4908-8706-0504030201${String(index).padStart(2, "0")}`,
    connectorId: "demo-notes",
    toolName: `write_note_${index}`,
    title,
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ title: "장보기" }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-11-10T00:00:00Z",
    expiresAt: "2026-11-11T00:00:00Z",
    grantAllowed: true,
    hiddenArgs: false,
  };
}

async function createConversation(page: Page): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `할 일 탭 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/** 넘기기와 승인 줄 읽기를 대역한다. `state` 가 바뀌면 다음 읽기가 그 목록을 준다. */
async function routeTodo(
  page: Page,
  conversationId: string,
  state: { handoffs: unknown[]; actions: unknown[] },
) {
  const base = `**/api/chat/conversations/${conversationId}`;
  await page.route(`${base}/handoffs`, (route: Route) =>
    route.fulfill({ json: state.handoffs }),
  );
  await page.route(`${base}/connector-actions`, (route: Route) =>
    route.fulfill({ json: state.actions }),
  );
  // 카드 단추의 닫기다. 처음 닫은 요청이라 「다 했어요」 는 이어 가는 글을 보내게 답한다.
  await page.route(`${base}/handoffs/*/close`, (route: Route) =>
    route.fulfill({
      json: {
        result:
          route.request().postDataJSON()?.outcome === "STOP"
            ? "STOPPED"
            : "CONTINUE",
      },
    }),
  );
}

/** 대화 단위 SSE 를 붙잡아 두고, `bump` 를 부르면 승인 사건 하나를 보내 목록을 다시 읽게 한다. */
async function routeEvents(page: Page, conversationId: string) {
  const waiting: (() => void)[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      await new Promise<void>((resolve) => waiting.push(resolve));
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: `data: ${JSON.stringify({ type: "approval", conversationId, detail: "x" })}\n\n`,
      });
    },
  );
  return {
    bump: async () => {
      await expect
        .poll(() => waiting.length, { timeout: 15_000 })
        .toBeGreaterThan(0);
      waiting.shift()!();
    },
  };
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("승인과 넘기기는 대화 흐름에만 보이고, 「할 일」 탭은 대화로 안내하며, 「내 브라우저」 를 보는 중에 새 승인이 와도 탭을 바꾸지 않는다", async ({
  page,
}) => {
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  const state = { handoffs: [HANDOFF] as unknown[], actions: [action(0)] };
  await routeTodo(page, conversationId, state);
  const events = await routeEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);

  // 처음 열 때 이미 있던 승인과 넘기기는 띄운 답이 화면에 없어 대화 맨 아래에 보이고 패널은 열지 않는다(chat-flow-only spec REQ1).
  const summary = progressLine(page);
  const scroll = page.getByTestId("message-scroll");
  const inFlow = scroll.getByTestId("approval-card");
  await expect(summary).toHaveText("확인할 일 2건");
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(inFlow).toHaveCount(1);
  await expect(scroll.getByTestId("handoff-card")).toHaveCount(1);

  // 한 줄을 눌러도 패널을 열지 않는다(REQ5).
  await summary.click();
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);

  // 「할 일」 단추로 연 탭에는 카드를 다시 그리지 않고 대화로 안내한다(REQ6).
  await openTodo(page);
  const todo = page.getByTestId("todo-tab-todo");
  await expect(todo.getByTestId("todo-in-flow")).toContainText(
    "확인할 일은 대화에 있어요",
  );
  await expect(todo.getByTestId("handoff-card")).toHaveCount(0);
  await expect(todo.getByTestId("approval-card")).toHaveCount(0);
  await expect(todo).not.toContainText("지금 할 일이 없어요");
  // 넘기기를 고르기 전에는 「내 브라우저」 탭을 누를 수 없다.
  await expect(page.getByRole("tab", { name: "내 브라우저" })).toBeDisabled();
  await todo.getByRole("button", { name: "대화에서 보기" }).click();
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);

  await scroll.getByRole("button", { name: "내 브라우저 열기" }).click();
  await expect(page.getByTestId("handoff-panel")).toBeVisible();
  await expect(page.getByRole("tab", { name: "내 브라우저" })).toHaveAttribute(
    "aria-selected",
    "true",
  );

  // 새 승인은 셈에만 더하고 사람이 보던 「내 브라우저」 탭을 그대로 둔다.
  state.actions = [action(1, "일정 넣기"), action(0)];
  await events.bump();
  await expect(summary).toHaveText("확인할 일 3건", { timeout: 15_000 });
  await expect(page.getByTestId("handoff-panel")).toBeVisible();
  await expect(inFlow).toHaveCount(2);

  // 보던 넘기기는 기억해 「맡긴 일」 탭에서 「내 브라우저」 탭으로 돌아간다.
  await page.getByRole("tab", { name: "맡긴 일" }).click();
  await expect(todo).toBeVisible();
  await page.getByRole("tab", { name: "내 브라우저" }).click();
  await expect(page.getByTestId("handoff-panel")).toBeVisible();
});

test("이 대화의 승인 알림으로 들어오면 패널을 열지 않고 대화의 승인 카드를 보이며 주소에서 표시를 지운다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  await routeTodo(page, conversationId, { handoffs: [], actions: [action(0)] });
  await page.goto(`/chat/${conversationId}?todo=open`);

  const card = page.getByTestId("message-scroll").getByTestId("approval-card");
  await expect(card).toContainText("메모 쓰기");
  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(card).toBeInViewport();
});

test("기다리는 일이 없는 대화에 승인 알림으로 들어오면 대화만 연다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  await routeTodo(page, conversationId, { handoffs: [], actions: [] });
  await page.goto(`/chat/${conversationId}?todo=open`);

  await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(progressLine(page)).toHaveCount(0);
});

/** 같은 도구로 기다리는 줄이다. 묶음 하나가 되고 상시 허락을 줄 수 있어 「모두 승인」 이 있다. */
function sameTool(index: number) {
  return { ...action(index, "메모 쓰기"), toolName: "write_note" };
}

/** 승인 요청을 붙잡아 두었다가 `release` 로 하나씩 끝낸다. 끝낸 줄은 목록에서 빠진다. */
async function holdApprovals(
  page: Page,
  state: { actions: { actionId: string }[] },
) {
  const posts: string[] = [];
  const waiting: (() => void)[] = [];
  await page.route("**/api/connector-actions/*/approve", async (route) => {
    const actionId = new URL(route.request().url()).pathname.split("/").at(-2)!;
    posts.push(actionId);
    await new Promise<void>((resolve) => waiting.push(resolve));
    const done = state.actions.find((item) => item.actionId === actionId);
    state.actions = state.actions.filter((item) => item.actionId !== actionId);
    await route.fulfill({ json: { ...done, status: "SUCCEEDED" } });
  });
  return {
    posts,
    release: async () => {
      await expect.poll(() => waiting.length).toBeGreaterThan(0);
      waiting.shift()!();
    },
  };
}

test("승인을 보내는 중에 패널을 열었다 닫아도 같은 줄을 다시 보낼 수 없고 끝나면 카드가 사라진다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  const state = { handoffs: [], actions: [action(0), action(1, "일정 넣기")] };
  await routeTodo(page, conversationId, state);
  const approvals = await holdApprovals(page, state);
  await page.goto(`/chat/${conversationId}`);

  const first = page
    .getByTestId("approval-card")
    .filter({ hasText: "메모 쓰기" });
  await first.getByTestId("approval-approve").click();
  await expect.poll(() => approvals.posts.length).toBe(1);
  await openTodo(page);
  await page.getByRole("button", { name: "옆 패널 닫기" }).click();
  // 패널을 오가도 보내는 중인 줄의 단추는 막혀 있다.
  await expect(first.getByTestId("approval-approve")).toBeDisabled();

  await approvals.release();
  await expect(first).toHaveCount(0);
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
  expect(approvals.posts).toEqual([action(0).actionId]);
});

test("「모두 승인」 중에 패널을 열었다 닫아도 끝까지 보내고, 펼친 묶음과 남은 결과가 그대로다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  const state = {
    handoffs: [],
    actions: [sameTool(0), sameTool(1), sameTool(2)] as { actionId: string }[],
  };
  await routeTodo(page, conversationId, state);
  const approvals = await holdApprovals(page, state);
  await page.goto(`/chat/${conversationId}`);
  const group = page.getByTestId("approval-group");
  await group.getByTestId("approval-group-toggle").click();
  await group.getByTestId("approval-approve-all").click();
  await expect.poll(() => approvals.posts.length).toBe(1);

  await openTodo(page);
  await page.getByRole("button", { name: "옆 패널 닫기" }).click();
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await approvals.release();
  await approvals.release();
  await expect.poll(() => approvals.posts.length).toBe(3);
  // 패널을 오가는 동안에도 차례로 보냈고, 남은 한 건은 막힌 채 보인다.
  await expect(page.getByTestId("approval-card")).toHaveCount(1);
  await expect(
    page.getByTestId("approval-card").getByTestId("approval-approve"),
  ).toBeDisabled();
  await approvals.release();
  await expect(page.getByTestId("approval-card")).toHaveCount(0);
  expect(approvals.posts).toEqual([0, 1, 2].map((i) => sameTool(i).actionId));
});

test("대화 흐름의 넘기기 카드 「다 했어요」 는 사이트 이름을 붙인 정해 둔 글을 보낸다", async ({
  page,
}) => {
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  const state = { handoffs: [HANDOFF] as unknown[], actions: [action(0)] };
  await routeTodo(page, conversationId, state);
  await page.goto(`/chat/${conversationId}`);
  state.handoffs = [];
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "다 했어요", exact: true })
    .click();

  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(page.getByTestId("user-message").last().locator("p")).toHaveText(
    "[네이버 쇼핑] 「내 브라우저」에서 기기 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.",
  );
});

test("결제 카드는 「다 했어요」 대신 「결제했어요」 와 「사지 않을래요」 를 보이고, 「사지 않을래요」 는 카드만 닫고 글을 보내지 않는다", async ({
  page,
}) => {
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  const payment = {
    ...HANDOFF,
    need: "PAYMENT",
    finalAmountKrw: 3300,
    expectedTotalKrw: 3300,
  };
  const state = { handoffs: [payment] as unknown[], actions: [action(0)] };
  await routeTodo(page, conversationId, state);
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("message-scroll").getByTestId("handoff-card");
  await expect(card.getByRole("button", { name: "결제했어요" })).toBeVisible();
  await expect(card.getByRole("button", { name: "다 했어요" })).toHaveCount(0);
  const sent = await page.getByTestId("user-message").count();
  state.handoffs = [];
  const closed = page.waitForResponse((response) =>
    response.url().endsWith("/close"),
  );
  await card.getByRole("button", { name: "사지 않을래요" }).click();

  // 그만두는 글은 서버의 알림 줄이 남긴다. 화면은 비서에게 글을 보내지 않는다.
  expect((await closed).request().postDataJSON()).toEqual({ outcome: "STOP" });
  await expect(card).toHaveCount(0);
  await expect(page.getByTestId("user-message")).toHaveCount(sent);
});

test("「할 일」 탭을 보는 중에 기억한 넘기기가 닫히면 패널은 남고 「내 브라우저」 탭만 막힌다", async ({
  page,
}) => {
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  const other = { ...HANDOFF, handoffId: "0190f5b4-0000-7000-8000-0000000000dd" };
  const state = { handoffs: [HANDOFF, other] as unknown[], actions: [] };
  await routeTodo(page, conversationId, state);
  const events = await routeEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);
  await page
    .getByTestId("message-scroll")
    .getByTestId("handoff-card")
    .first()
    .getByRole("button", { name: "내 브라우저 열기" })
    .click();
  await page.getByRole("tab", { name: "맡긴 일" }).click();
  await expect(page.getByRole("tab", { name: "내 브라우저" })).toBeEnabled();

  state.handoffs = [other];
  await events.bump();
  await expect(page.getByTestId("handoff-card")).toHaveCount(1, {
    timeout: 15_000,
  });
  await expect(page.getByTestId("todo-tab-todo")).toBeVisible();
  await expect(page.getByRole("tab", { name: "내 브라우저" })).toBeDisabled();
});
