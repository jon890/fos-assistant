import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import { progressLine, routeHandoffEvents } from "./helpers.ts";
import { fakeScreen } from "./fake-screen.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

/**
 * 맡긴 일 카드와 입력창 위 「맡긴 일 N건」, 다시 열 때의 위쪽 안내, 카드의 한 줄을 본다(docs/features/chat/mobile-default-chat/spec.md 의 REQ1,
 * REQ5-REQ8).
 * 카드 목록과 넘기기 읽기는 대역하고 대화와 답은 실제로 저장한다. 휴대폰 폭은 스펙대로 360px 로 줄여 본다.
 */

const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000cc",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "DEVICE_CHECK",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-29T00:00:00Z",
};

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
  ).json()) as { messages: { role: string; executionId: number | null }[] };
  const executionId = messages.find(
    (message) => message.role === "ASSISTANT",
  )?.executionId;
  expect(executionId).toBeTruthy();
  return { conversationId, executionId: executionId as number };
}

function card(
  answerExecutionId: number,
  state: TaskCard["state"],
  extra: Partial<TaskCard> = {},
) {
  return taskCardFixture({
    taskId: answerExecutionId + 1000,
    answerExecutionId,
    state,
    agent: SHOPPING,
    startedAt: "2026-11-29T00:00:00Z",
    ...extra,
  });
}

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

async function routeHandoffs(
  page: Page,
  conversationId: string,
  open: unknown[],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: open }),
  );
}

test("맡긴 일 카드는 답 아래에 하나로 보이고 확인할 일과 나중에 할 결제를 구분한다 @both", async ({
  page,
}) => {
  await test.step("맡긴 일은 답 아래 카드 하나로 보이고 「맡긴 일 N건」 을 눌러 고르면 그 카드로 간다", async () => {
    const { conversationId, executionId } = await createConversation(
      page,
      `운동화 찾아 줘 ${Date.now()}`,
    );
    await routeTasks(page, conversationId, () => [
      card(executionId, "RUNNING"),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline).toHaveCount(1);
    await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
    await expect(inline).toContainText("쇼핑 담당에게 맡긴 일");
    // 대화방은 맨 아래가 보이고 입력창이 있다(REQ1).
    await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
    await expect(page.getByTestId("assistant-message").last()).toBeInViewport();

    // 위 막대 한 줄이 진행 중을 세고, 1건이면 누를 때 그 카드로 간다(single-chat-ui REQ6, DECISION25).
    await expect(progressLine(page)).toHaveText("맡긴 일 1건 진행 중");
    await expect(page.getByTestId("attention-notice")).toHaveCount(0);
    await progressLine(page).click();
    await expect(inline).toBeInViewport();
    // 맡긴 일 카드는 대화 흐름에만 있다. 옆 패널은 없다(chat-flow-only spec REQ2, todo-screen spec REQ6).
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("확인이 필요한 카드는 그 안에 넘기기 단추가 보이고, 위 막대 한 줄을 눌러 그 카드로 간다", async () => {
    await startNextCondition(page);
    await fakeScreen(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `로그인 필요한 쇼핑 ${Date.now()}`,
    );
    await routeHandoffs(page, conversationId, [HANDOFF]);
    await routeTasks(page, conversationId, () => [
      card(executionId, "NEEDS_ACTION", { handoffIds: [HANDOFF.handoffId] }),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("task-card-state")).toHaveText("확인 필요");
    await expect(
      inline.getByRole("button", { name: "화면 열기" }),
    ).toBeVisible();
    // 맡긴 일 카드 안의 넘기기도 원격 화면을 창 오른쪽(좁으면 전체 화면)에 연다(todo-screen design 「넘기기 원격 화면(PR2)」).
    await inline.getByRole("button", { name: "화면 열기" }).click();
    await expect(page.getByTestId("handoff-screen")).toBeVisible();
    // 넘겨받은 화면에는 닫기 단추가 없다. Esc 가 화면만 접는다(handoff-screen 스펙 REQ5).
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
    // 카드 안의 넘기기는 따로 세지 않는다. 맡긴 일 하나가 한 건이다(DECISION19).
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    // 위쪽 「확인할 일 N건」 안내는 없다(single-chat-ui DECISION45).
    await expect(page.getByTestId("attention-notice")).toHaveCount(0);
    await progressLine(page).click();
    await expect(inline).toBeInViewport();
  });

  await test.step("결제를 나중에 하기로 내린 카드는 「나중에 하기로 했어요」 로 멈춘 채 남고 「맡긴 일 N건」 에서 빠진다", async () => {
    await startNextCondition(page);
    /** payment-handoff 스펙 REQ8, DECISION18 의 멈춘 카드 글이 빠지거나 카드가 사라지면 깨진다. */
    const { conversationId, executionId } = await createConversation(
      page,
      `장보기 결제 ${Date.now()}`,
    );
    await routeTasks(page, conversationId, () => [
      card(executionId, "DEFERRED"),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "나중에 하기로 했어요",
    );
    await expect(progressLine(page)).toHaveCount(0);
    // 이어 가기는 결제 할 일의 「지금 하기」 가 맡는다. 카드에는 「⋯」 메뉴 하나만 있다.
    await expect(inline.getByRole("button")).toHaveCount(1);
  });

  await test.step("비서가 대화에서 직접 넘긴 결제를 할 일로 내리면 결제 카드는 닫히고 그 답 아래에 「나중에 하기로 했어요」 카드 한 장이 남는다", async () => {
    await startNextCondition(page);
    /** 맡긴 일이 없는 결제의 카드가 할 일로 내린 뒤 사라지거나 두 장이 되면 깨진다(payment-handoff 스펙 DECISION23). */
    const { conversationId, executionId } = await createConversation(
      page,
      `바로 결제 ${Date.now()}`,
    );
    const payment = {
      ...HANDOFF,
      need: "PAYMENT",
      originExecutionId: executionId,
      finalAmountKrw: null,
      expectedTotalKrw: null,
    };
    // 서버는 비서가 직접 넘긴 화면에도 그 답의 카드를 하나 만든다. 번호는 그 답의 실행 번호다.
    let deferred = false;
    await routeTasks(page, conversationId, () => [
      card(executionId, deferred ? "DEFERRED" : "NEEDS_ACTION", {
        taskId: executionId,
        handoffIds: deferred ? [] : [payment.handoffId],
      }),
    ]);
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs`,
      (route: Route) => route.fulfill({ json: deferred ? [] : [payment] }),
    );
    const events = await routeHandoffEvents(page, conversationId);
    await page.goto(`/chat/${conversationId}`);
    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("handoff-card")).toHaveCount(1);
    await expect(progressLine(page)).toHaveText("확인할 일 1건");

    deferred = true;
    await events.bump();
    await expect(page.getByTestId("handoff-card")).toHaveCount(0);
    await expect(inline).toHaveCount(1);
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "나중에 하기로 했어요",
    );
    await expect(progressLine(page)).toHaveCount(0);
    await page.reload();
    await expect(inline).toHaveCount(1);
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "나중에 하기로 했어요",
    );
  });
});

test("맡긴 일에 딸린 승인은 그 카드나 띄운 답 아래에 있고 답이 없으면 대화 끝에 보인다", async ({
  page,
}) => {
  await test.step("끝난 카드는 한 줄로 접혀 수에서 빠지고, 실패한 카드의 「다시 맡기기」 는 원래 요청을 입력창에 채운다", async () => {
    const question = `택배 조회해 줘 ${Date.now()}`;
    const { conversationId, executionId } = await createConversation(
      page,
      question,
    );
    let cards: unknown[] = [
      card(executionId, "SUCCEEDED", { resultExecutionId: executionId }),
    ];
    await routeTasks(page, conversationId, () => cards);
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
    await expect(
      inline.getByRole("button", { name: "결과 보기" }),
    ).toBeVisible();
    await expect(progressLine(page)).toHaveCount(0);

    cards = [card(executionId, "FAILED")];
    await page.reload();
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "실패했어요",
    );
    await inline.getByRole("button", { name: "다시 맡기기" }).click();
    await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue(
      question,
    );

    cards = [card(executionId, "STOPPED")];
    await page.reload();
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "그만뒀어요",
    );
    // 그만둔 카드에는 「⋯」 메뉴 하나만 있다.
    await expect(inline.getByRole("button")).toHaveCount(1);
    await expect(
      inline.getByRole("button", { name: "맡긴 일 메뉴" }),
    ).toBeVisible();
  });

  await test.step("맡긴 일에 딸린 승인은 대화 안 카드에 그리고 「맡긴 일 N건」 에서 따로 세지 않는다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `메모 맡기기 ${Date.now()}`,
    );
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201aa";
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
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

    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("approval-card")).toHaveCount(1);
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    // 카드 안 승인은 대화 맨 아래 승인 목록에 다시 그리지 않는다.
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
  });

  await test.step("카드가 달린 답이 대화 안에 보이지 않으면 그 카드가 승인을 안에 품고 대화 맨 아래에 보이며 수는 한 건이다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `숨은 답 ${Date.now()}`,
    );
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201bb";
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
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

    // 답이 화면에 없는 진행 중이나 확인 필요 카드는 대화 맨 아래에 그린다(chat-flow-only spec REQ2).
    const scroll = page.getByTestId("message-scroll");
    const loose = scroll.getByTestId("task-card");
    await expect(loose).toHaveCount(1);
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    // 승인은 그 카드 안에 한 번만 보인다.
    await expect(loose.getByTestId("approval-card")).toHaveCount(1);
    await expect(scroll.getByTestId("approval-card")).toHaveCount(1);
    // 대화 맨 아래 자리다. 마지막 답보다 뒤에 있다.
    const order = await scroll.evaluate((root) => {
      const answer = [
        ...root.querySelectorAll('[data-testid="assistant-message"]'),
      ].at(-1);
      const taskCard = root.querySelector('[data-testid="task-card"]');
      return answer && taskCard
        ? Boolean(
            answer.compareDocumentPosition(taskCard) &
            Node.DOCUMENT_POSITION_FOLLOWING,
          )
        : false;
    });
    expect(order).toBe(true);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("답 아래 승인을 승인해 실행 중이 되어도 카드는 그 답 아래에 남는다", async () => {
    await startNextCondition(page);
    // 승인 응답에는 그 줄을 띄운 루트가 없다. 앞 값을 지키지 않으면 카드가 대화 맨 아래로 옮겨 간다.
    const { conversationId, executionId } = await createConversation(
      page,
      `승인 뒤 자리 ${Date.now()}`,
    );
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201ee";
    const pending = directApproval(actionId, executionId);
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) => route.fulfill({ json: [pending] }),
    );
    await page.route(
      `**/api/connector-actions/${actionId}/approve`,
      (route: Route) =>
        route.fulfill({
          json: { ...pending, status: "EXECUTING", rootExecutionId: null },
        }),
    );
    await routeTasks(page, conversationId, () => []);
    await page.goto(`/chat/${conversationId}`);

    const answerApprovals = page
      .getByTestId("message-scroll")
      .getByTestId("answer-approvals");
    await answerApprovals.getByTestId("approval-approve").click();
    await expect(answerApprovals.getByTestId("approval-card")).toHaveAttribute(
      "data-status",
      "EXECUTING",
    );
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
  });

  await test.step("승인을 띄운 답이 아직 받지 않은 앞 기록이면 승인은 대화 맨 아래에 보인다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `앞 기록 승인 ${Date.now()}`,
    );
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201dd";
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
        route.fulfill({
          json: [directApproval(actionId, executionId + 999_999)],
        }),
    );
    await routeTasks(page, conversationId, () => []);
    await page.goto(`/chat/${conversationId}`);

    await expect(
      page
        .getByTestId("message-scroll")
        .getByTestId("approval-list")
        .getByTestId("approval-card"),
    ).toHaveCount(1);
    await expect(page.getByTestId("answer-approvals")).toHaveCount(0);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("승인 알림으로 들어오면 위로 밀린 맡긴 일 카드 안의 승인으로 간다", async () => {
    await startNextCondition(page);
    await page.setViewportSize({ width: 390, height: 520 });
    const { conversationId, executionId } = await createConversation(
      page,
      `카드 안 승인 진입 ${Date.now()}`,
    );
    // 뒤에 답을 더 쌓아 카드가 달린 첫 답을 화면 위로 밀어낸다.
    for (let index = 0; index < 4; index += 1) {
      const sent = await page.request.post("/api/chat", {
        data: {
          conversationId,
          text: `뒤 물음 ${index}`,
          agentCode: "browser",
        },
      });
      expect(sent.ok()).toBeTruthy();
    }
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201ff";
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
        route.fulfill({
          json: [
            { ...directApproval(actionId, executionId), title: "메모 쓰기" },
          ],
        }),
    );
    await routeTasks(page, conversationId, () => [
      card(executionId, "NEEDS_ACTION", { approvalIds: [actionId] }),
    ]);
    await page.goto(`/chat/${conversationId}?todo=open`);

    const inCard = page.getByTestId("task-card").getByTestId("approval-card");
    await expect(inCard).toHaveCount(1);
    await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
    await expect(inCard).toBeInViewport();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });
});

/** 맡긴 일 카드 없이 비서가 바로 부른 승인 줄이다. `rootExecutionId` 가 그 줄을 띄운 답의 실행 번호다. */
function directApproval(actionId: string, rootExecutionId: number) {
  return {
    actionId,
    connectorId: "fos-assistant",
    toolName: "browser_page_act",
    title: "브라우저 화면 조작",
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ page: "편집기", steps: "본문 넣기" }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-12-03T10:31:11Z",
    expiresAt: "2026-12-04T10:31:11Z",
    grantAllowed: false,
    hiddenArgs: false,
    rootExecutionId,
  };
}

/** 그만두기 경로를 대역한다. 부른 횟수를 센다. */
async function routeStop(
  page: Page,
  conversationId: string,
  answer: () => unknown,
) {
  const calls: string[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks/*/stop`,
    (route: Route) => {
      calls.push(route.request().url());
      return route.fulfill({ json: answer() });
    },
  );
  return calls;
}

function menuOf(page: Page) {
  return page
    .getByTestId("task-card")
    .getByRole("button", { name: "맡긴 일 메뉴" });
}

test("맡긴 일 카드의 자리와 단추 크기, 그만두기, 지난 시간이 맞게 보인다 @both", async ({
  page,
}) => {
  await test.step("맡긴 일 카드에 묶이지 않은 넘기기는 띄운 답 바로 아래에, 답이 화면에 없는 맡긴 일 카드 가운데 끝난 것은 그리지 않는다", async () => {
    const { conversationId, executionId } = await createConversation(
      page,
      `답 아래 넘기기 ${Date.now()}`,
    );
    // 뒤에 답을 하나 더 쌓아 넘기기를 띄운 답이 마지막 답이 아니게 한다.
    const sent = await page.request.post("/api/chat", {
      data: { conversationId, text: "뒤 물음", agentCode: "browser" },
    });
    expect(sent.ok()).toBeTruthy();
    await routeHandoffs(page, conversationId, [
      { ...HANDOFF, originExecutionId: executionId },
    ]);
    await routeTasks(page, conversationId, () => [
      card(executionId + 999_999, "SUCCEEDED"),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const scroll = page.getByTestId("message-scroll");
    const handoff = scroll.getByTestId("handoff-card");
    await expect(handoff).toHaveCount(1);
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    // 첫 답 뒤, 둘째 답 앞이다(chat-flow-only spec REQ1).
    const between = await handoff.evaluate((element) => {
      const answers = [
        ...document.querySelectorAll('[data-testid="assistant-message"]'),
      ];
      const after = (node: Element | undefined) =>
        node
          ? Boolean(
              node.compareDocumentPosition(element) &
              Node.DOCUMENT_POSITION_FOLLOWING,
            )
          : false;
      return after(answers[0]) && !after(answers[1]);
    });
    expect(between).toBe(true);
    // 답이 화면에 없는 끝난 맡긴 일 카드는 대화 맨 아래에 쌓지 않는다(DECISION4).
    await expect(scroll.getByTestId("task-card")).toHaveCount(0);
    await expect(progressLine(page)).toHaveText("확인할 일 1건");
    await progressLine(page).click();
    await expect(handoff).toBeInViewport();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("맡긴 일 카드가 없는 답이 띄운 승인은 그 답 바로 아래에 보이고, 위 막대 한 줄을 누르면 그 카드로 간다", async () => {
    await startNextCondition(page);
    // 운영 회귀(2026-12-03): 비서가 넘기기 없이 바로 부른 승인은 맡긴 일 카드가 없어 패널에만 그려져 대화에서 보이지 않았다.
    const { conversationId, executionId } = await createConversation(
      page,
      `바로 부른 승인 ${Date.now()}`,
    );
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201cc";
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
        route.fulfill({ json: [directApproval(actionId, executionId)] }),
    );
    await routeTasks(page, conversationId, () => []);
    await page.goto(`/chat/${conversationId}`);

    const answerApprovals = page
      .getByTestId("message-scroll")
      .getByTestId("answer-approvals");
    await expect(answerApprovals.getByTestId("approval-card")).toHaveCount(1);
    await expect(answerApprovals.getByTestId("approval-card")).toContainText(
      "브라우저 화면 조작",
    );
    // 답 바로 아래다. 대화 맨 아래 목록에는 다시 그리지 않는다.
    const follows = await answerApprovals.evaluate((element) => {
      const answer = [
        ...document.querySelectorAll('[data-testid="assistant-message"]'),
      ].at(-1);
      return answer
        ? Boolean(
            answer.compareDocumentPosition(element) &
            Node.DOCUMENT_POSITION_FOLLOWING,
          )
        : false;
    });
    expect(follows).toBe(true);
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);

    const line = progressLine(page);
    await expect(line).toHaveText("확인할 일 1건");
    await page.getByTestId("message-scroll").evaluate((element) => {
      element.scrollTop = 0;
    });
    await line.click();
    // 패널을 열지 않고 대화 안의 그 카드로 간다.
    await expect(answerApprovals.getByTestId("approval-card")).toBeInViewport();
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("카드의 작은 단추는 보이는 크기는 그대로 두고 누르는 높이가 44px 이상이다", async () => {
    await startNextCondition(page);
    const question = `누르기 쉬운 단추 ${Date.now()}`;
    const { conversationId, executionId } = await createConversation(
      page,
      question,
    );
    await routeTasks(page, conversationId, () => [card(executionId, "FAILED")]);
    await page.goto(`/chat/${conversationId}`);

    const retry = page
      .getByTestId("task-card")
      .getByRole("button", { name: "다시 맡기기" });
    await expect(retry).toBeVisible();
    const box = (await retry.boundingBox())!;
    // 보이는 단추는 24px 그대로다.
    expect(Math.round(box.height)).toBe(24);
    const hitHeight = await retry.evaluate(
      (el) => getComputedStyle(el, "::after").height,
    );
    expect(parseFloat(hitHeight)).toBeGreaterThanOrEqual(44);
    // 단추 밖 위아래 9px 을 눌러도 그 단추가 받는다.
    const x = box.x + box.width / 2;
    for (const y of [box.y - 9, box.y + box.height + 9]) {
      const hit = await page.evaluate(
        ([px, py]) =>
          document.elementFromPoint(px!, py!)?.closest("button")?.textContent ??
          null,
        [x, y],
      );
      expect(hit).toBe("다시 맡기기");
    }
    await page.mouse.click(x, box.y - 9);
    await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue(
      question,
    );
    const menu = page
      .getByTestId("task-card")
      .getByRole("button", { name: "맡긴 일 메뉴" });
    const menuBox = (await menu.boundingBox())!;
    const menuHit = await menu.evaluate(
      (el) => getComputedStyle(el, "::after").height,
    );
    expect(
      Math.max(menuBox.height, parseFloat(menuHit) || 0),
    ).toBeGreaterThanOrEqual(44);
  });

  await test.step("그만두기는 확인 창을 거치고, 취소하면 부르지 않고 확인하면 한 번 불러 카드가 「그만뒀어요」 로 접힌다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `그만두기 ${Date.now()}`,
    );
    // 서버가 멈춤을 아직 적지 못해 다시 읽어도 진행 중인 경우다.
    await routeTasks(page, conversationId, () => [
      card(executionId, "RUNNING"),
    ]);
    const calls = await routeStop(page, conversationId, () => ({
      result: "STOPPED",
      card: card(executionId, "RUNNING"),
    }));
    await page.goto(`/chat/${conversationId}`);
    const inline = page.getByTestId("task-card");

    await menuOf(page).click();
    await page.getByRole("menuitem", { name: "그만두기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(dialog).toContainText("이 일을 그만둘까요?");
    // 결정이 둘뿐인 확인 창은 두 단추가 같은 폭이다(warm-companion 스펙 REQ6).
    const cancelBox = await dialog
      .getByRole("button", { name: "취소" })
      .boundingBox();
    const stopBox = await dialog
      .getByRole("button", { name: "그만두기" })
      .boundingBox();
    expect(Math.abs(cancelBox!.width - stopBox!.width)).toBeLessThanOrEqual(1);
    expect(cancelBox!.x).toBeLessThan(stopBox!.x);
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(dialog).toHaveCount(0);
    expect(calls).toHaveLength(0);
    await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");

    await menuOf(page).click();
    await page.getByRole("menuitem", { name: "그만두기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "그만두기" })
      .click();
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "그만뒀어요",
    );
    expect(calls).toHaveLength(1);
    expect(calls[0]).toContain(`/tasks/${executionId + 1000}/stop`);
    await expect(inline.getByTestId("task-card-notice")).toHaveCount(0);
  });

  await test.step("카드 머리는 작업 이름과 N분째를 보이고, 1분마다 다시 그리되 서버를 다시 부르지 않으며, 이름이 없으면 에이전트 이름이다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `두유 주문 ${Date.now()}`,
    );
    const now = Date.parse("2026-12-04T00:10:00Z");
    // 시계는 대화를 만든 뒤 고정한다. 2분 30초 전에 시작한 카드는 「2분째」 로 보인다.
    await page.clock.install({ time: now });
    const startedAt = new Date(now - 150_000).toISOString();
    let reads = 0;
    let cards: unknown[] = [
      card(executionId, "RUNNING", { startedAt, title: "두유 주문" }),
    ];
    await page.route(
      `**/api/chat/conversations/${conversationId}/tasks`,
      (route: Route) => {
        reads += 1;
        return route.fulfill({ json: { cards, recheckAt: null } });
      },
    );
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("task-card-name")).toHaveText("두유 주문");
    await expect(inline).not.toContainText("쇼핑 담당에게 맡긴 일");
    await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
    await expect(inline.getByTestId("task-card-elapsed")).toHaveText("2분째");
    // 휴대폰 폭에서도 머리가 한 줄 안에 들어 카드가 옆으로 넘치지 않는다.
    const box = await inline.boundingBox();
    const viewport = page.viewportSize();
    expect(box && viewport && box.x + box.width <= viewport.width).toBeTruthy();

    const readsBefore = reads;
    await page.clock.fastForward(60_000);
    await expect(inline.getByTestId("task-card-elapsed")).toHaveText("3분째");
    expect(reads).toBe(readsBefore);

    // 이름 없이 맡긴 카드는 지금처럼 에이전트 이름이고, 끝난 카드에는 지난 시간을 보이지 않는다.
    cards = [card(executionId, "RUNNING", { startedAt })];
    await page.reload();
    await expect(inline.getByTestId("task-card-name")).toHaveText(
      "쇼핑 담당에게 맡긴 일",
    );
    cards = [
      card(executionId, "SUCCEEDED", {
        startedAt,
        title: "두유 주문",
        resultExecutionId: executionId,
      }),
    ];
    await page.reload();
    await expect(inline.getByTestId("task-card-name")).toHaveText("두유 주문");
    await expect(inline.getByTestId("task-card-elapsed")).toHaveCount(0);
  });
});

/**
 * 하위 작업이 하나인 일 카드(multi-task-card 설계 「카드 응답」)다. 맡긴 일 카드 번호(`taskId`)는 비고 일 번호(`workId`)로 가리킨다. 하위 작업이
 * 둘 이상인 큰 작업 카드는 `work-card.spec.ts` 가 본다.
 */
function workCard(
  answerExecutionId: number,
  state: TaskCard["state"],
  extra: Partial<TaskCard> = {},
): TaskCard {
  return {
    ...card(answerExecutionId, state),
    taskId: null,
    workId: 77,
    subtasks: [
      {
        subtaskId: 1,
        offerIds: [],
        asks: [],
        lastStepAt: null,
        name: "운동화 찾기",
        agent: SHOPPING,
        state: "RUNNING",
        progress: null,
        handoffIds: [],
        approvalIds: [],
        report: null,
        stepCount: 0,
      },
    ],
    ...extra,
  };
}

test("맡긴 일 카드는 진행 안내와 메뉴, 그만둠, 결과 다시 전달을 상태에 맞게 보인다", async ({
  page,
}, testInfo) => {
  await test.step("진행 중 카드의 한 줄은 도구 문구에서 중간 안내로 바뀌고 대화에는 새 줄이 생기지 않으며, 새로 고쳐도 남고 끝나면 사라진다", async () => {
    const { conversationId, executionId } = await createConversation(
      page,
      `운동화 검색 ${Date.now()}`,
    );
    let cards: unknown[] = [
      card(executionId, "RUNNING", {
        progress: { text: null, toolName: "web_search", connector: null },
      }),
    ];
    await routeTasks(page, conversationId, () => cards);
    // 대화 단위 SSE 는 테스트가 풀어 줄 때 task_progress 하나만 보내고, 다시 연결하면 사건 없이 붙잡아 둔다.
    let release = () => {};
    const released = new Promise<void>((resolve) => {
      release = resolve;
    });
    let sent = false;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async (route: Route) => {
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
      },
    );
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    const line = inline.getByTestId("task-card-progress");
    await expect(line).toHaveText("검색하고 있어요");
    await expect(line).not.toHaveAttribute("data-interim", "true");
    const messages = await page.getByTestId("assistant-message").count();

    cards = [
      card(executionId, "RUNNING", {
        progress: {
          text: "운동화 3개를 찾았어요. 가격을 비교할게요",
          toolName: null,
          connector: null,
        },
      }),
    ];
    release();
    await expect(line).toContainText(
      "운동화 3개를 찾았어요. 가격을 비교할게요",
    );
    await expect(line).toContainText("비서 안내");
    await expect(line).toHaveAttribute("data-interim", "true");
    await expect(page.getByTestId("assistant-message")).toHaveCount(messages);

    await page.reload();
    await expect(line).toContainText("운동화 3개를 찾았어요");

    cards = [
      card(executionId, "SUCCEEDED", { resultExecutionId: executionId }),
    ];
    await page.reload();
    await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
    await expect(line).toHaveCount(0);
  });

  await test.step("「⋯」 의 그만두기는 진행 중과 확인 필요 카드에만 있고, 「진행 내역 보기」 는 그 일의 작업 과정을 연다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `메뉴 항목 ${Date.now()}`,
    );
    let state: TaskCard["state"] = "RUNNING";
    await routeTasks(page, conversationId, () => [card(executionId, state)]);
    const trees: string[] = [];
    await page.route("**/api/usage/executions/*/tree", (route: Route) => {
      trees.push(new URL(route.request().url()).pathname);
      return route.fulfill({
        status: 404,
        json: { code: "EXECUTION_NOT_FOUND" },
      });
    });
    await page.goto(`/chat/${conversationId}`);

    for (const shown of [
      "RUNNING",
      "NEEDS_ACTION",
      "SUCCEEDED",
      "FAILED",
      "STOPPED",
    ] as const) {
      state = shown;
      await page.reload();
      await expect(page.getByTestId("task-card")).toHaveAttribute(
        "data-state",
        shown,
      );
      await menuOf(page).click();
      await expect(
        page.getByRole("menuitem", { name: "진행 내역 보기" }),
      ).toBeVisible();
      await expect(
        page.getByRole("menuitem", { name: "그만두기" }),
      ).toHaveCount(shown === "RUNNING" || shown === "NEEDS_ACTION" ? 1 : 0);
    }

    // 마지막으로 연 메뉴(그만둔 카드)에서 고른다.
    await page.getByRole("menuitem", { name: "진행 내역 보기" }).click();
    await expect(page.getByTestId("activity-panel")).toBeVisible();
    await expect
      .poll(() => trees)
      .toContain(`/api/usage/executions/${executionId + 1000}/tree`);
  });

  await test.step("다른 창이 멈추는 중이면 「이미 끝났어요」 와 그만둔 카드가, 승인한 실행이 돌면 마무리 중이라는 글과 진행 중 카드가 보인다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `이미 끝남 ${Date.now()}`,
    );
    await routeTasks(page, conversationId, () => [
      card(executionId, "RUNNING"),
    ]);
    let answer: unknown = {
      result: "APPROVED_RUNNING",
      card: card(executionId, "RUNNING"),
    };
    await routeStop(page, conversationId, () => answer);
    await page.goto(`/chat/${conversationId}`);
    const inline = page.getByTestId("task-card");

    await menuOf(page).click();
    await page.getByRole("menuitem", { name: "그만두기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "그만두기" })
      .click();
    await expect(inline.getByTestId("task-card-notice")).toHaveText(
      "승인한 작업을 마무리하는 중이에요",
    );
    await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");

    answer = { result: "ALREADY_ENDED", card: card(executionId, "RUNNING") };
    await menuOf(page).click();
    await page.getByRole("menuitem", { name: "그만두기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "그만두기" })
      .click();
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "그만뒀어요",
    );
    await expect(inline.getByTestId("task-card-notice")).toHaveText(
      "이미 끝났어요",
    );
  });

  await test.step("그만둔 카드에 딸린 거절된 승인은 접힌 카드 안에 거절된 승인 카드로 남는다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `거절된 승인 ${Date.now()}`,
    );
    const actionId = "0f0e0d0c-0b0a-4908-8706-0504030201cc";
    await page.route(
      `**/api/chat/conversations/${conversationId}/connector-actions`,
      (route: Route) =>
        route.fulfill({
          json: [
            {
              actionId,
              connectorId: "demo-notes",
              toolName: "write_note",
              title: "메모 쓰기",
              risk: "WRITE",
              status: "REJECTED",
              argsJson: JSON.stringify({ title: "장보기" }),
              resultText: null,
              errorCode: "task_stopped",
              createdAt: "2026-11-29T00:00:00Z",
              expiresAt: "2026-11-30T00:00:00Z",
              grantAllowed: true,
              hiddenArgs: false,
            },
          ],
        }),
    );
    await routeTasks(page, conversationId, () => [
      card(executionId, "STOPPED", { approvalIds: [actionId] }),
    ]);
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "그만뒀어요",
    );
    await expect(inline.getByTestId("approval-rejected")).toHaveText(
      "일을 그만둬서 거절됐어요",
    );
    await expect(inline.getByTestId("approval-reject")).toHaveCount(0);
  });

  await test.step("하위 작업 하나인 일 카드는 맡긴 답 아래 지금 카드 모양으로 보이고, 그만두기는 일 그만두기 경로를 부른다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `일 카드 ${Date.now()}`,
    );
    await routeTasks(page, conversationId, () => [
      workCard(executionId, "RUNNING"),
    ]);
    const workStops: string[] = [];
    await page.route(
      `**/api/chat/conversations/${conversationId}/works/*/stop`,
      (route: Route) => {
        workStops.push(new URL(route.request().url()).pathname);
        return route.fulfill({
          json: { result: "STOPPED", card: workCard(executionId, "RUNNING") },
        });
      },
    );
    const taskStops = await routeStop(page, conversationId, () => ({
      result: "STOPPED",
      card: null,
    }));
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline).toHaveCount(1);
    await expect(inline).toHaveAttribute("data-task-key", "work:77");
    await expect(inline.getByTestId("task-card-state")).toHaveText("진행 중");
    await expect(inline).toContainText("쇼핑 담당에게 맡긴 일");
    await expect(progressLine(page)).toHaveText("맡긴 일 1건 진행 중");
    // CI 브라우저 job 이 `warm-*.png` 를 산출물로 올린다. PR 의 휴대폰과 넓은 화면 사진이다.
    await page.screenshot({
      path: testInfo.outputPath("warm-work-card-running.png"),
    });

    // 일 카드에는 기준 실행이 없어 진행 내역 보기가 없다.
    await menuOf(page).click();
    await expect(
      page.getByRole("menuitem", { name: "진행 내역 보기" }),
    ).toHaveCount(0);
    await page.getByRole("menuitem", { name: "그만두기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "그만두기" })
      .click();

    await expect(inline.getByTestId("task-card-state")).toHaveText(
      "그만뒀어요",
    );
    expect(workStops).toEqual([
      `/api/chat/conversations/${conversationId}/works/77/stop`,
    ]);
    expect(taskStops).toEqual([]);
  });

  await test.step("결과 답이 실패한 일 카드에는 「결과 다시 전달」 이 있고 누르면 그 묶음을 다시 전달한다", async () => {
    await startNextCondition(page);
    const { conversationId, executionId } = await createConversation(
      page,
      `일 카드 다시 전달 ${Date.now()}`,
    );
    await routeTasks(page, conversationId, () => [
      workCard(executionId, "SUCCEEDED", {
        resultDelivery: { deliveryId: 31, status: "FAILED" },
      }),
    ]);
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
    await expect(inline.getByTestId("task-card-state")).toHaveText("끝났어요");
    await expect(inline.getByTestId("delivery-status")).toHaveText(
      "결과를 정리하지 못했어요",
    );
    // 끝난 일 카드는 고를 메뉴 항목이 없어 메뉴를 그리지 않는다.
    await expect(menuOf(page)).toHaveCount(0);
    await page.screenshot({
      path: testInfo.outputPath("warm-work-card-retry.png"),
    });

    await inline.getByRole("button", { name: "결과 다시 전달" }).click();
    await expect
      .poll(() => retries)
      .toEqual([
        `/api/chat/conversations/${conversationId}/deliveries/31/retry`,
      ]);
  });

  await test.step("`/` 스킬로 맡긴 일 카드는 그 질문 메시지 바로 아래에 보이고 대화 끝에 겹쳐 보이지 않는다", async () => {
    await startNextCondition(page);
    const { conversationId } = await createConversation(
      page,
      `스킬 일 카드 ${Date.now()}`,
    );
    const { messages } = (await (
      await page.request.get(
        `/api/chat/conversations/${conversationId}/messages/page`,
      )
    ).json()) as { messages: { id: number; role: string }[] };
    const questionId = messages.find((message) => message.role === "USER")?.id;
    expect(questionId).toBeTruthy();
    await routeTasks(page, conversationId, () => [
      {
        ...workCard(0, "RUNNING"),
        answerExecutionId: null,
        anchorMessageId: questionId,
      },
    ]);
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    await expect(inline).toHaveCount(1);
    await expect(inline).toHaveAttribute("data-task-key", "work:77");
    // 질문 말풍선 뒤, 그 질문의 답 앞이다(스펙 multi-task-card DECISION31).
    const order = await page.evaluate(() => {
      const question = document.querySelector('[data-testid="user-message"]');
      const card = document.querySelector('[data-testid="task-card"]');
      const answer = document.querySelector(
        '[data-testid="assistant-message"]',
      );
      if (!question || !card || !answer) return null;
      return {
        afterQuestion: Boolean(
          question.compareDocumentPosition(card) &
          Node.DOCUMENT_POSITION_FOLLOWING,
        ),
        beforeAnswer: Boolean(
          card.compareDocumentPosition(answer) &
          Node.DOCUMENT_POSITION_FOLLOWING,
        ),
      };
    });
    expect(order).toEqual({ afterQuestion: true, beforeAnswer: true });
    await page.screenshot({
      path: testInfo.outputPath("warm-skill-work-card.png"),
    });
  });
});
