import {
  CONVERSATION_URL,
  conversationIdOf,
  expect,
  test,
  type FakeHermesControl,
} from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { openStart, advanceClockUntil } from "./helpers.ts";
import {
  gateStartedEvents,
  openStartedGate,
  setStartedGate,
  waitForHeldStart,
} from "./started-gate.ts";

const PENDING_ROUTE = "**/api/chat/conversations/*/pending";

/** 화면이 대화 단위 SSE 를 다시 열기까지 기다리는 시간이다. 화면의 값과 같아야 한다. */
const EVENTS_RECONNECT_MS = 5_000;

/** 말풍선의 메뉴가 열릴 때까지 누르고 있는 시간이다. 화면의 값과 같아야 한다. */
const LONG_PRESS_MS = 500;

function composer(page: Page) {
  return page.getByTestId("composer-shell");
}

/** 입력창의 보내기다. 멈춘 대기 말풍선의 「보내기」 와 이름이 겹쳐 입력창 안으로 한정해 고른다. */
function sendButton(page: Page) {
  return composer(page).getByRole("button", { name: "보내기" });
}

function stopButton(page: Page) {
  return composer(page).getByRole("button", { name: "중지" });
}

function messageBox(page: Page) {
  return page.getByRole("textbox", { name: "메시지" });
}

/**
 * 답을 붙잡아 둔 채 첫 글을 보낸다. 붙잡힌 turn 의 대화 식별자를 돌려준다.
 *
 * <p>화면이 `started` 를 받아 대화 식별자와 실행 번호를 안 뒤에 돌려준다. 그전에는 대기 메시지를 받을 대화가 없다.
 */
async function beginHeldTurn(
  page: Page,
  hermes: FakeHermesControl,
  text: string,
): Promise<string> {
  await hermes.holdNextRun();
  await openStart(page);
  await messageBox(page).fill(text);
  await sendButton(page).click();
  await hermes.waitForHeldRun();
  await expect(page).toHaveURL(CONVERSATION_URL);
  await expect(stopButton(page)).toBeEnabled();
  return conversationIdOf(page.url());
}

/** 입력창에 글을 쓰고 보내기를 눌러 대기시킨다. 대기 줄이 그 수가 될 때까지 기다린다. */
async function queueByButton(page: Page, text: string, expectedCount: number) {
  await messageBox(page).fill(text);
  await sendButton(page).click();
  await expect(page.getByTestId("queued-bubble")).toHaveCount(expectedCount);
}

/** 붙잡은 run 을 풀고 답이 그 수만큼 쌓여 도는 turn 이 없을 때까지 기다린다. 다음 검사가 붙잡힌 run 에 걸리지 않게 한다. */
async function releaseAndSettle(
  page: Page,
  hermes: FakeHermesControl,
  expectedAnswers: number,
) {
  await hermes.releaseHeldRun();
  await expect(page.getByTestId("assistant-message")).toHaveCount(
    expectedAnswers,
    { timeout: 30_000 },
  );
  await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
}

/** 답 조각이 화면에 흐르기 시작한 뒤 중지를 누른다. 멈춘 자리까지의 답이 남는다. */
async function stopStreamingAnswer(page: Page) {
  await expect(page.getByTestId("assistant-message").last()).toContainText(
    "화면에서만",
    { timeout: 30_000 },
  );
  await stopButton(page).click();
}

/** 대화 목록의 마지막 줄이다. 대기 말풍선은 도는 답 아래 맨 끝에 있어야 한다 */
function lastListItem(page: Page) {
  return page.getByTestId("message-scroll").locator("ol > li").last();
}

test("답이 도는 중 보낸 글은 맨 아래 대기 말풍선이 되고, 받지 못하거나 취소한 글은 입력창에 남으며, 차례가 열리면 읽음이 옮겨 간다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "대기 줄 첫 질문");
  await expect(messageBox(page)).toBeEnabled();
  await expect(sendButton(page)).toBeVisible();
  await expect(stopButton(page)).toBeVisible();

  await test.step("대기 줄이 받지 않으면 까닭을 알리고 글을 되돌린다", async () => {
    let code = "";
    await page.route(PENDING_ROUTE, (route) =>
      route.request().method() === "POST"
        ? route.fulfill({
            status: 409,
            json: { code, message: "대기 메시지를 받지 못한 응답" },
          })
        : route.fallback(),
    );
    for (const [refused, reason] of [
      ["PENDING_QUEUE_FULL", "대기 중인 메시지가 가득 찼어요"],
      ["CONVERSATION_BUSY", "이 대화는 답이 끝난 뒤 보낼 수 있어요"],
    ] as const) {
      code = refused;
      await messageBox(page).fill(`받지 않는 글 ${refused}`);
      await sendButton(page).click();
      await expect(page.getByText(reason)).toBeVisible();
      await expect(messageBox(page)).toHaveValue(`받지 않는 글 ${refused}`);
      await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    }
    await page.unroute(PENDING_ROUTE);
  });

  await test.step("보내기를 취소하면 글이 입력창으로 돌아온다", async () => {
    await queueByButton(page, "취소할 대기 글", 1);
    // 넓은 화면은 말풍선 옆 단추를, 휴대폰은 길게 누르기를 쓴다. 단추는 화면 낭독기도 쓰므로 초점을 두고 누른다.
    const cancel = page.getByRole("button", { name: "보내기 취소" });
    await cancel.focus();
    await cancel.press("Enter");
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(messageBox(page)).toHaveValue("취소할 대기 글");
  });

  await queueByButton(page, "창가로", 1);
  await expect(messageBox(page)).toHaveValue("");
  // Enter 로도 대기시킨다.
  await messageBox(page).fill("2명");
  await messageBox(page).press("Enter");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(2);
  await expect(messageBox(page)).toHaveValue("");
  // 입력창 위 대기 칸은 없고, 도는 답 아래 맨 끝에 말풍선 둘이 보낸 순서로 있다.
  await expect(page.getByTestId("pending-queue")).toHaveCount(0);
  await expect(page.getByTestId("queued-bubble").locator("p")).toHaveText([
    "창가로",
    "2명",
  ]);
  await expect(lastListItem(page)).toContainText("2명");
  await expect(page.getByTestId("queued-status")).toHaveCount(1);
  await expect(lastListItem(page).getByTestId("queued-status")).toHaveText(
    "답이 끝나면 읽어요",
  );
  // 앞 질문은 비서가 읽고 답하는 중이라 그 아래 "읽음" 이 남는다.
  await expect(page.getByTestId("read-marker")).toHaveCount(1);
  await expect(
    page.locator("li[data-message-id]", {
      has: page.getByTestId("read-marker"),
    }),
  ).toContainText("대기 줄 첫 질문");

  await releaseAndSettle(page, hermes, 2);
  const expectSplitBubbles = async () => {
    // 비서는 두 글을 한 번에 받았지만 말풍선은 보낸 대로 둘이고 마지막 말풍선 아래에만 "읽음" 이 있다. 취소한 글은 가지 않았다.
    await expect(page.getByTestId("user-message").locator("p")).toHaveText([
      "대기 줄 첫 질문",
      "창가로",
      "2명",
    ]);
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(page.getByTestId("queued-status")).toHaveCount(0);
    await expect(page.getByTestId("read-marker")).toHaveCount(1);
    await expect(
      page.locator("li[data-message-id]", {
        has: page.getByTestId("read-marker"),
      }),
    ).toContainText("2명");
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  };
  await expectSplitBubbles();
  await page.reload();
  await expectSplitBubbles();
});

test("중지하면 대기하던 글만 다음 차례로 한 번 가고, 대기하던 글이 없으면 새 차례가 열리지 않는다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "대기 없이 중지할 질문");
  await stopStreamingAnswer(page);
  // 새로 고친 뒤의 모습은 아래 차례까지 마치고 함께 본다. 새 차례가 열렸으면 답과 질문의 수가 달라진다.
  await expect(page.getByTestId("stopped-mark")).toHaveCount(1, {
    timeout: 30_000,
  });
  await expect(stopButton(page)).toHaveCount(0);
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);

  await hermes.holdNextRun();
  await messageBox(page).fill("중지 뒤 보내기 질문");
  await sendButton(page).click();
  await hermes.waitForHeldRun();
  await expect(stopButton(page)).toBeEnabled();
  await queueByButton(page, "중지 뒤에 갈 글", 1);
  await queueByButton(page, "함께 갈 글", 2);
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await stopStreamingAnswer(page);
  const expectSentOnce = async () => {
    await expect(page.getByTestId("user-message").locator("p")).toHaveText(
      [
        "대기 없이 중지할 질문",
        "중지 뒤 보내기 질문",
        "중지 뒤에 갈 글",
        "함께 갈 글",
      ],
      { timeout: 30_000 },
    );
    await expect(page.getByTestId("assistant-message")).toHaveCount(3, {
      timeout: 30_000,
    });
    await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
    await expect(page.getByTestId("stopped-mark")).toHaveCount(2);
    // 보낸 글은 대기 말풍선으로 남지 않고 「멈춰 뒀어요」 와 「보내기」 도 없다.
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(page.getByTestId("queued-status")).toHaveCount(0);
    await expect(page.getByTestId("pending-release")).toHaveCount(0);
    await expect(
      page.locator("li[data-message-id]", {
        has: page.getByTestId("read-marker"),
      }),
    ).toContainText("함께 갈 글");
  };
  await expectSentOnce();
  await page.reload();
  await expectSentOnce();
});

test("다른 창에서 쌓은 대기 메시지는 대화 사건이 붙기 직전에 쌓였어도, 붙은 뒤에 쌓였어도 보인다", async ({
  page,
  hermes,
}) => {
  let openEvents: (() => Promise<void>) | undefined;
  let readInitialQueue = false;
  await page.route("**/api/chat/conversations/*/events", (route) => {
    openEvents = () => route.continue();
  });
  await page.route(PENDING_ROUTE, (route) => {
    if (route.request().method() !== "GET" || readInitialQueue)
      return route.continue();
    readInitialQueue = true;
    return route.fulfill({ json: { held: false, items: [] } });
  });
  const conversationId = await beginHeldTurn(
    page,
    hermes,
    "다른 창 대기 메시지",
  );
  await expect
    .poll(() => readInitialQueue && openEvents !== undefined)
    .toBe(true);
  const addElsewhere = async (text: string) => {
    const added = await page.request.post(
      `/api/chat/conversations/${conversationId}/pending`,
      { data: { text } },
    );
    expect(added.status(), "대기 메시지를 더한 응답의 상태").toBe(201);
  };
  const queued = page.getByTestId("queued-bubble").locator("p");

  await addElsewhere("연결되기 전에 쌓은 글");
  await expect(queued).toHaveCount(0);
  await openEvents!();
  await expect(queued).toHaveText(["연결되기 전에 쌓은 글"]);

  // 이 창이 보낸 turn 이 아직 돈다. 그동안에도 대기 줄 사건은 보류하지 않고 곧바로 반영한다.
  await addElsewhere("연결된 뒤에 쌓은 글");
  await expect(queued).toHaveText([
    "연결되기 전에 쌓은 글",
    "연결된 뒤에 쌓은 글",
  ]);
  await expect(stopButton(page)).toBeVisible();
  await releaseAndSettle(page, hermes, 2);
});

test("대기 메시지를 보내지 못하면 입력창 위에 까닭을 알리고, 대화 단위 SSE 가 다시 붙으면 대기 줄을 다시 읽는다", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: `대기 실패 알림 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok(), "대화를 만든 응답").toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };

  // 쌓인 글이 하나 있는 대기 줄이다. 실패 사건 뒤에는 멈춘 줄이고, 연결이 끊긴 사이에 그 글이 보내져 빈다.
  let queue: "waiting" | "held" | "sent" = "waiting";
  await page.route(
    `**/api/chat/conversations/${conversationId}/pending`,
    (route) =>
      route.fulfill({
        json: {
          held: queue === "held",
          items:
            queue === "sent"
              ? []
              : [
                  {
                    id: 90_000_101,
                    text: "보내지 못한 대기 글",
                    createdAt: new Date().toISOString(),
                  },
                ],
        },
      }),
  );
  let eventRequests = 0;
  // 다시 붙는 연결은 멈춘 줄을 다 본 뒤에 푼다. 가상 시계도 흐르므로, 느린 컴퓨터에서 보는 사이 줄이 비지 않게 한다.
  let letReconnect = () => {};
  const checkedHeld = new Promise<void>((resolve) => {
    letReconnect = resolve;
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route) => {
      eventRequests += 1;
      // turn 을 열지 못하면 `started` 없이 `error` 와 `pending` 이 온다. 대기 줄이 화면에 보인 뒤에 보내고 연결을 닫는다.
      const events =
        eventRequests === 1
          ? [
              {
                type: "error",
                conversationId,
                code: "AGENT_DISABLED",
                message: "꺼진 에이전트라는 응답",
              },
              { type: "pending", conversationId },
            ]
          : [];
      if (eventRequests === 1) {
        await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
        queue = "held";
      } else {
        // 끊긴 사이의 변화는 다시 연결할 때부터 보인다. 그 `pending` 사건은 화면에 닿지 않는다.
        await checkedHeld;
        queue = "sent";
      }
      // 다시 붙은 연결도 응답을 준다. 화면은 응답 머리글을 받아야 다시 붙었다고 본다. 붙잡아 두면 끝내 붙지 않는다.
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: [
          ": connected\n\n",
          ...events.map((event) => `data: ${JSON.stringify(event)}\n\n`),
        ].join(""),
      });
    },
  );

  // 화면이 닫힌 연결을 다시 여는 5초는 가상 시계로 앞당긴다.
  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);
  await expect(
    page.getByText("이 에이전트는 지금 사용할 수 없어요."),
  ).toBeVisible();
  await expect(page.getByTestId("pending-release")).toBeVisible();
  await expect(page.getByTestId("queued-bubble")).toContainText(
    "보내지 못한 대기 글",
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  letReconnect();

  // 다시 읽은 줄에서 빠졌지만 기록에도 없는 글이라 확인 읽기 뒤 말풍선이 사라진다.
  await advanceClockUntil(
    page,
    EVENTS_RECONNECT_MS,
    async () => (await page.getByTestId("queued-bubble").count()) === 0,
    "다시 연결한 뒤 비운 대기 줄",
  );
  expect(
    eventRequests,
    "다시 연결하기 전에 대기 줄이 비었다",
  ).toBeGreaterThanOrEqual(2);
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("도는 답을 보던 창에서 앞 답이 끝나는 사이 차례가 열린 대기 글은 답을 받지 못했다고 하지 않는다", async ({
  page,
  hermes,
}) => {
  await gateStartedEvents(page);
  const conversationId = await beginHeldTurn(page, hermes, "보던 답 질문");
  // 새로고침하면 이 창은 스트림 없이 도는지 물어 가며 답을 본다
  await page.reload();
  await expect(stopButton(page)).toBeEnabled();
  await queueByButton(page, "보는 사이 차례가 열린 글", 1);
  await setStartedGate(page, "hold");

  // 앞 답이 끝난 직후에 물은 답이다. 이어 읽는 이력은 다음 질문이 열릴 때까지 늦추고, 그 질문의 답이 저장되기 전의 것으로 준다
  let readHistory = () => {};
  const opened = new Promise<void>((resolve) => {
    readHistory = resolve;
  });
  let historyAsked = () => {};
  const finishing = new Promise<void>((resolve) => {
    historyAsked = resolve;
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route) => {
      historyAsked();
      await opened;
      const response = await route.fetch();
      const history = (await response.json()) as {
        messages: { role: string }[];
      };
      const last = history.messages.findLastIndex(
        (message) => message.role === "USER",
      );
      await route.fulfill({
        response,
        json: { ...history, messages: history.messages.slice(0, last + 1) },
      });
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/running`,
    (route) =>
      route.fulfill({
        json: { running: false, executionId: null, startedAt: null },
      }),
  );
  await finishing;
  await hermes.releaseHeldRun();
  await waitForHeldStart(page);
  readHistory();

  await expect(stopButton(page)).toHaveCount(0);
  await expect(page.getByTestId("user-message").last()).toContainText(
    "보는 사이 차례가 열린 글",
  );
  await expect(page.getByTestId("no-answer")).toHaveCount(0);
  await page.unroute(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
  );
  await openStartedGate(page);
  await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
    timeout: 30_000,
  });
  await expect(page.getByTestId("no-answer")).toHaveCount(0);
});

test("답이 열린 뒤 연결이 끊겨 실패를 놓쳤으면 다시 붙었을 때 답을 받지 못했다고 알린다", async ({
  page,
}) => {
  // 가짜 Hermes 가 답을 만들지 못해 질문만 남은 대화다
  const created = await page.request.post("/api/chat/conversations", {
    data: { agentCode: "browser" },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.request.post("/api/chat", {
    data: { conversationId, text: "빈 답 두 번 검사" },
  });
  const history = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  const { messages } = (await history.json()) as {
    messages: { id: number; role: string; content: string }[];
  };
  const question = messages.findLast((message) => message.role === "USER")!;

  // 처음 붙은 연결은 답을 열었다는 사건까지만 주고 끊긴다. 다시 붙은 연결에는 놓친 사건이 다시 오지 않는다
  let phase: "opened" | "missed" = "opened";
  let connect = () => {};
  const shown = new Promise<void>((resolve) => {
    connect = resolve;
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route) => {
      await shown;
      const opened = {
        type: "user",
        conversationId,
        messageId: question.id,
        text: question.content,
      };
      await route.fulfill({
        status: 200,
        headers: { "Content-Type": "text/event-stream; charset=utf-8" },
        body:
          phase === "opened"
            ? `: connected\n\ndata: ${JSON.stringify(opened)}\n\n`
            : ": connected\n\n",
      });
    },
  );
  const noAnswer = page.getByTestId("no-answer");
  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);
  await expect(noAnswer).toBeVisible();
  connect();
  await expect(noAnswer).toHaveCount(0);

  phase = "missed";
  await advanceClockUntil(
    page,
    EVENTS_RECONNECT_MS,
    () => noAnswer.isVisible(),
    "다시 연결한 뒤에도 놓친 실패를 알리지 않는다",
  );
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test.describe("휴대폰", () => {
  test.use({ hasTouch: true, isMobile: true });

  test("읽기 전 말풍선을 길게 누르면 보내기 취소 하나만 있고, 읽은 말풍선에는 답장과 복사가 있다 @both", async ({
    page,
    hermes,
  }) => {
    // 누르고 있는 시간은 가상 시계로 앞당긴다.
    await page.clock.install();
    await beginHeldTurn(page, hermes, "휴대폰 첫 질문");
    await queueByButton(page, "길게 누를 글", 1);
    await longPress(page.getByTestId("queued-bubble"));
    await expect(
      page.getByTestId("reply-menu").getByRole("menuitem"),
    ).toHaveText(["보내기 취소"]);
    await page.getByRole("menuitem", { name: "보내기 취소" }).click();
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(messageBox(page)).toHaveValue("길게 누를 글");

    await releaseAndSettle(page, hermes, 1);
    await longPress(page.getByTestId("user-message").first());
    await expect(
      page.getByTestId("reply-menu").getByRole("menuitem"),
    ).toHaveText(["답장", "복사"]);
  });
});

/** 터치 포인터로 메뉴가 열릴 때까지 누르고 손가락을 뗀다 */
async function longPress(target: ReturnType<Page["getByTestId"]>) {
  const rect = (await target.boundingBox())!;
  await target.dispatchEvent("pointerdown", {
    pointerType: "touch",
    pointerId: 2,
    bubbles: true,
    clientX: rect.x + rect.width / 2,
    clientY: rect.y + rect.height / 2,
  });
  await target.page().clock.fastForward(LONG_PRESS_MS);
  await expect(target.page().getByTestId("reply-menu")).toBeVisible();
  await target.dispatchEvent("pointerup", {
    pointerType: "touch",
    pointerId: 2,
    bubbles: true,
  });
}

test("차례가 열린 대기 글은 답이 시작하기 전에 답을 받지 못했다고 하지 않고, 시작하지 못하고 실패하면 그때 알린다", async ({
  page,
  hermes,
}) => {
  await gateStartedEvents(page);
  const noAnswer = page.getByTestId("no-answer");

  await test.step("답을 열었다는 사건을 받고 시작을 기다리는 동안에는 실패로 보이지 않는다", async () => {
    await beginHeldTurn(page, hermes, "시작 틈 첫 질문");
    await setStartedGate(page, "hold");
    await queueByButton(page, "시작을 기다리는 대기 글", 1);
    await hermes.releaseHeldRun();
    // 앞 답이 끝나 보내는 중 표시가 풀리고, 대기 글이 저장된 질문으로 바뀌었다
    await waitForHeldStart(page);
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(page.getByTestId("user-message").last()).toContainText(
      "시작을 기다리는 대기 글",
    );
    await expect(stopButton(page)).toHaveCount(0);
    await expect(noAnswer).toHaveCount(0);
    await openStartedGate(page);
    await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
      timeout: 30_000,
    });
    await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
    await expect(noAnswer).toHaveCount(0);
  });

  await test.step("시작하지 못하고 실패하면 답을 받지 못했다고 알리고 다시 시도를 보인다", async () => {
    await setStartedGate(page, "pass");
    await hermes.holdNextRun();
    await messageBox(page).fill("실패를 볼 앞 질문");
    await sendButton(page).click();
    await hermes.waitForHeldRun();
    await expect(stopButton(page)).toBeEnabled();
    // 가짜 Hermes 는 이 글에 답을 만들지 못한다. 시작 사건을 버려, 시작하기 전에 실패한 답처럼 끝 사건만 받는다
    await queueByButton(page, "빈 답 두 번 검사", 1);
    await setStartedGate(page, "drop");
    await hermes.releaseHeldRun();
    await expect(page.getByTestId("user-message").last()).toContainText(
      "빈 답 두 번 검사",
      { timeout: 30_000 },
    );
    await expect(noAnswer).toBeVisible({ timeout: 30_000 });
    await expect(
      noAnswer.getByRole("button", { name: "다시 시도" }),
    ).toBeVisible();
  });
});
