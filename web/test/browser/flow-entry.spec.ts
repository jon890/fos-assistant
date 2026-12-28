import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { fakeScreen } from "./fake-screen.ts";
import { progressLine } from "./helpers.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { resumeByServer } from "./server-resume.ts";

const DEVICE_DONE =
  "[네이버 쇼핑] 본인 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";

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

/** 답이 화면에 없어 대화 맨 아래에 놓이는 저장한 계좌 카드다. */
function account(cardId: string, state = "OPEN") {
  return {
    cardId,
    kind: "DELETE",
    state,
    accountId: "0a1b2c3d",
    owner: "SELF",
    holder: "김합성",
    bank: "가짜은행",
    nickname: "생활비",
    last4: "4821",
    newLast4: null,
    expiresAt: "2999-01-01T00:00:00Z",
    answerExecutionId: null,
  };
}

async function createConversation(page: Page): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `대화 흐름 진입 ${Date.now()}`, agentCode: "browser" },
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
  // 카드 단추의 닫기다. 처음 닫은 요청이라 「다 했어요」 는 서버가 이어 간 것으로 답한다.
  await page.route(`${base}/handoffs/*/close`, async (route: Route) => {
    const stopped = route.request().postDataJSON()?.outcome === "STOP";
    if (!stopped) await resumeByServer(page, conversationId, DEVICE_DONE);
    return route.fulfill({
      json: { result: stopped ? "STOPPED" : "RESUMED" },
    });
  });
}

test.afterEach(async ({ page }) => {
  await startNextCondition(page);
});

test("승인과 넘기기, 결제 카드는 대화 흐름에만 보이고 단추마다 정한 일만 보낸다 @both", async ({
  page,
}, testInfo) => {
  await test.step("승인과 넘기기는 대화 흐름에만 보이고, 대화에 옆 패널과 「할 일」 단추가 없다", async () => {
    await fakeScreen(page);
    const conversationId = await createConversation(page);
    const state = { handoffs: [HANDOFF] as unknown[], actions: [action(0)] };
    await routeTodo(page, conversationId, state);
    await page.goto(`/chat/${conversationId}`);

    // 처음 열 때 이미 있던 승인과 넘기기는 띄운 답이 화면에 없어 대화 맨 아래에 보인다(chat-flow-only spec REQ1).
    const summary = progressLine(page);
    const scroll = page.getByTestId("message-scroll");
    await expect(summary).toHaveText("확인할 일 2건");
    await expect(scroll.getByTestId("approval-card")).toHaveCount(1);
    await expect(scroll.getByTestId("handoff-card")).toHaveCount(1);
    // 휴대폰 위 막대와 넓은 화면 머리 줄에 「할 일」 단추가 없고 옆 패널도 없다(todo-screen spec REQ6).
    await expect(page.getByTestId("todo-entry")).toHaveCount(0);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);

    // 한 줄을 누르면 대화 흐름의 맨 위 카드로 간다(chat-flow-only spec REQ5).
    await summary.click();
    await expect(scroll.getByTestId("approval-card")).toBeInViewport();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("이 대화의 승인 알림으로 들어오면 대화의 승인 카드로 가고 주소에서 표시를 지운다", async () => {
    await startNextCondition(page);
    const conversationId = await createConversation(page);
    await routeTodo(page, conversationId, {
      handoffs: [],
      actions: [action(0)],
    });
    await page.goto(`/chat/${conversationId}?todo=open`);

    const card = page
      .getByTestId("message-scroll")
      .getByTestId("approval-card");
    await expect(card).toContainText("메모 쓰기");
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    await expect(card).toBeInViewport();
  });

  await test.step("결제 카드는 「다 했어요」 대신 「결제했어요」 와 「사지 않을래요」 를 보이고, 「사지 않을래요」 는 카드만 닫고 글을 보내지 않는다", async () => {
    await startNextCondition(page);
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
    await expect(
      card.getByRole("button", { name: "결제했어요" }),
    ).toBeVisible();
    await expect(card.getByRole("button", { name: "다 했어요" })).toHaveCount(
      0,
    );
    const sent = await page.getByTestId("user-message").count();
    state.handoffs = [];
    const closed = page.waitForResponse((response) =>
      response.url().endsWith("/close"),
    );
    await card.getByRole("button", { name: "사지 않을래요" }).click();

    // 그만두는 글은 서버의 알림 줄이 남긴다. 화면은 비서에게 글을 보내지 않는다.
    expect((await closed).request().postDataJSON()).toEqual({
      outcome: "STOP",
    });
    await expect(card).toHaveCount(0);
    await expect(page.getByTestId("user-message")).toHaveCount(sent);
  });

  await test.step("결제 뒤 인증 카드는 인증을 사람에게 맡기고, 「인증을 마쳤어요」 는 서버가 결과를 읽게 닫기만 하고 글을 보내지 않는다", async () => {
    await startNextCondition(page);
    await fakeScreen(page);
    const conversationId = await createConversation(page);
    const auth = { ...HANDOFF, need: "PAYMENT_AUTH" };
    const state = { handoffs: [auth] as unknown[], actions: [action(0)] };
    await routeTodo(page, conversationId, state);
    // 실제 서버는 인증 넘기기를 닫으면 결과만 읽고 이어 가는 글을 받지 않는다(`RESUMED`).
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs/*/close`,
      (route: Route) => route.fulfill({ json: { result: "RESUMED" } }),
    );
    await page.goto(`/chat/${conversationId}`);
    const card = page.getByTestId("message-scroll").getByTestId("handoff-card");
    await expect(card).toContainText("비밀번호나 휴대폰 인증을 직접 해 주세요");
    await expect(
      card.getByRole("button", { name: "인증하지 않을래요" }),
    ).toBeVisible();
    await expect(card.getByRole("button", { name: "다 했어요" })).toHaveCount(
      0,
    );
    const sent = await page.getByTestId("user-message").count();
    state.handoffs = [];
    const closed = page.waitForResponse((response) =>
      response.url().endsWith("/close"),
    );
    await card.getByRole("button", { name: "인증을 마쳤어요" }).click();

    expect((await closed).request().postDataJSON()).toEqual({
      outcome: "DONE",
    });
    await expect(card).toHaveCount(0);
    await expect(page.getByTestId("user-message")).toHaveCount(sent);
  });

  await test.step("기다리는 일이 없는 대화에 승인 알림으로 들어오면 대화만 연다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const conversationId = await createConversation(page);
    await routeTodo(page, conversationId, { handoffs: [], actions: [] });
    await page.goto(`/chat/${conversationId}?todo=open`);

    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    await expect(progressLine(page)).toHaveCount(0);
  });

  await test.step("대화 흐름의 넘기기 카드 「다 했어요」 는 그 카드를 닫고, 서버가 이어 간 답이 말풍선 없이 붙는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await fakeScreen(page);
    const conversationId = await createConversation(page);
    const state = { handoffs: [HANDOFF] as unknown[], actions: [action(0)] };
    await routeTodo(page, conversationId, state);
    await page.goto(`/chat/${conversationId}`);
    const done = page
      .getByTestId("handoff-card")
      .getByRole("button", { name: "다 했어요", exact: true });
    // 카드가 그려진 뒤 다음 읽기에서 빠지게 한다. 먼저 비우면 첫 읽기가 빈 목록을 받아 카드가 그려지지 않는다.
    await expect(done).toBeVisible();
    state.handoffs = [];
    await done.click();

    // 서버가 이어 간 글은 말풍선으로 그리지 않는다. 가짜 Hermes 가 받은 글을 답에 되돌려 이어 간 것을 안다
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      DEVICE_DONE,
    );
  });
});

test("계좌 카드의 알림은 넘기기나 다른 계좌 카드가 함께 열려 있어도 그 카드로 가고, 끝난 카드면 대화만 연다 @both", async ({
  page,
}) => {
  const TARGET = "0190f5b4-0000-7000-8000-0000000000a1";
  const others = Array.from({ length: 6 }, (_, index) =>
    account(`0190f5b4-0000-7000-8000-0000000000b${index}`),
  );
  await fakeScreen(page);
  const conversationId = await createConversation(page);
  const state = { handoffs: [HANDOFF] as unknown[], actions: [] };
  await routeTodo(page, conversationId, state);
  let cards = [account(TARGET), ...others];
  await page.route(
    `**/api/chat/conversations/${conversationId}/account-cards`,
    (route: Route) => route.fulfill({ json: cards }),
  );
  const scroll = page.getByTestId("message-scroll");
  const target = scroll.locator(`[data-account-open="${TARGET}"]`);
  const newest = scroll.locator(
    `[data-account-open="${others.at(-1)!.cardId}"]`,
  );
  const enter = async (query: string) => {
    await page.goto(`/chat/${conversationId}?${query}`);
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
  };

  await test.step("넘기기와 더 새 계좌 카드가 함께 열려 있다", async () => {
    await enter(`account=${TARGET}`);
    await expect(target).toBeInViewport();
    await expect(newest).not.toBeInViewport();
    await expect(scroll.getByTestId("handoff-card")).toHaveCount(1);
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
  });

  await test.step("같은 대화의 넘기기 알림은 넘기기 카드로 가서 화면을 펼친다", async () => {
    await enter(`handoff=${conversationId}`);
    await expect(page.getByTestId("handoff-screen")).toBeVisible();
  });

  await test.step("계좌 카드 하나만 열려 있다", async () => {
    state.handoffs = [];
    cards = [account(TARGET)];
    await enter(`account=${TARGET}`);
    await expect(target).toBeInViewport();
  });

  await test.step("그 카드는 끝났고 다른 카드가 열려 있으면 대화만 연다", async () => {
    state.handoffs = [HANDOFF];
    cards = [account(TARGET, "DONE"), ...others];
    await enter(`account=${TARGET}`);
    // 옮겨 가지 않으면 대화는 평소처럼 맨 아래에서 열린다
    await expect(newest).toBeAttached();
    await expect(target).toHaveCount(0);
    await expect
      .poll(() =>
        scroll.evaluate(
          (element) =>
            element.scrollHeight - element.scrollTop - element.clientHeight,
        ),
      )
      .toBeLessThan(4);
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
  });
});
