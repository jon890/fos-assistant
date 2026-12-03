import {
  CONVERSATION_URL,
  conversationIdOf,
  expect,
  test,
  type FakeHermesControl,
} from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

const PENDING_ROUTE = "**/api/chat/conversations/*/pending";

/** 화면이 대화 단위 SSE 를 다시 열기까지 기다리는 시간이다. 화면의 값과 같아야 한다. */
const EVENTS_RECONNECT_MS = 5_000;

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
  await page.goto("/new");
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

/** 대기 메시지를 더하는 요청만 그 오류로 채운다. 대기 줄 읽기는 그대로 둔다. */
async function rejectEnqueue(page: Page, code: string) {
  await page.route(PENDING_ROUTE, (route) => {
    if (route.request().method() !== "POST") return route.continue();
    return route.fulfill({
      status: 409,
      contentType: "application/json",
      body: JSON.stringify({ code, message: "대기 메시지를 받지 못한 응답" }),
    });
  });
}

/** 대화 목록의 마지막 줄이다. 대기 말풍선은 도는 답 아래 맨 끝에 있어야 한다 */
function lastListItem(page: Page) {
  return page.getByTestId("message-scroll").locator("ol > li").last();
}

test("답이 도는 중 보낸 글은 맨 아래 내 말풍선이 되고 차례가 열리면 마지막 말풍선 아래로 읽음이 옮겨 간다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "대기 줄 첫 질문");
  await expect(messageBox(page)).toBeEnabled();
  await expect(sendButton(page)).toBeVisible();
  await expect(stopButton(page)).toBeVisible();

  await queueByButton(page, "창가로", 1);
  await expect(messageBox(page)).toHaveValue("");
  await queueByButton(page, "2명", 2);
  await expect(messageBox(page)).toHaveValue("");
  // 입력창 위 대기 칸은 없고, 도는 답 아래 맨 끝에 말풍선 둘이 보낸 순서로 있다.
  await expect(page.getByTestId("pending-queue")).toHaveCount(0);
  await expect(page.getByTestId("queued-bubble").locator("p")).toHaveText(["창가로", "2명"]);
  await expect(lastListItem(page)).toContainText("2명");
  await expect(page.getByTestId("queued-status")).toHaveCount(1);
  await expect(lastListItem(page).getByTestId("queued-status")).toHaveText(
    "답이 끝나면 읽어요",
  );
  // 앞 질문은 비서가 읽고 답하는 중이라 그 아래 "읽음" 이 남는다.
  await expect(page.getByTestId("read-marker")).toHaveCount(1);
  await expect(
    page.locator("li", { has: page.getByTestId("read-marker") }),
  ).toContainText("대기 줄 첫 질문");

  await releaseAndSettle(page, hermes, 2);
  const expectSplitBubbles = async () => {
    // 비서는 두 글을 한 번에 받았지만 말풍선은 보낸 대로 둘이고 마지막 말풍선 아래에만 "읽음" 이 있다.
    await expect(page.getByTestId("user-message").locator("p")).toHaveText([
      "대기 줄 첫 질문",
      "창가로",
      "2명",
    ]);
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(page.getByTestId("queued-status")).toHaveCount(0);
    await expect(page.getByTestId("read-marker")).toHaveCount(1);
    await expect(
      page.locator("li", { has: page.getByTestId("read-marker") }),
    ).toContainText("2명");
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  };
  await expectSplitBubbles();
  await page.reload();
  await expectSplitBubbles();
});

test("대기 말풍선의 보내기를 취소하면 글이 입력창으로 돌아온다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "대기 되돌리기 첫 질문");
  await queueByButton(page, "취소할 대기 글", 1);
  // 넓은 화면은 말풍선 옆 단추를, 휴대폰은 길게 누르기를 쓴다. 휴대폰의 단추는 화면 낭독기용이라 초점을 두고 누른다.
  const cancel = page.getByRole("button", { name: "보내기 취소" });
  await cancel.focus();
  await cancel.press("Enter");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
  await expect(messageBox(page)).toHaveValue("취소할 대기 글");

  await releaseAndSettle(page, hermes, 1);
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(page.getByTestId("user-message")).toContainText(
    "대기 되돌리기 첫 질문",
  );
});

test("중지하면 대기 말풍선이 멈춰 뒀어요로 바뀌고, 멈춘 동안 보낸 글이 뒤에 붙어 함께 간다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "대기 멈춤 첫 질문");
  await queueByButton(page, "중지 뒤에 보낼 글", 1);
  await stopButton(page).click();
  await expect(page.getByTestId("stopped-mark")).toBeVisible({
    timeout: 30_000,
  });

  const release = page.getByTestId("pending-release");
  await expect(release).toBeVisible();
  await expect(release).toHaveAccessibleName("멈춘 메시지 보내기");
  await expect(page.getByTestId("queued-status")).toContainText("멈춰 뒀어요");
  // 멈춘 말풍선은 대화 맨 아래에 남고 저마다 "보내기 취소" 가 있다. 사용자 메시지도 도는 turn 도 새로 생기지 않는다.
  await expect(lastListItem(page)).toContainText("중지 뒤에 보낼 글");
  await expect(page.getByRole("button", { name: "보내기 취소" })).toHaveCount(1);
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(stopButton(page)).toHaveCount(0);

  // 멈춘 동안 입력창에서 보낸 글은 뒤에 붙고 멈춘 글과 함께 다음 차례로 간다.
  await messageBox(page).fill("이어 붙인 글");
  await sendButton(page).click();
  const questions = page.getByTestId("user-message").locator("p");
  await expect(questions).toHaveText(
    ["대기 멈춤 첫 질문", "중지 뒤에 보낼 글", "이어 붙인 글"],
    { timeout: 30_000 },
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
    timeout: 30_000,
  });
  await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
  await expect(
    page.locator("li", { has: page.getByTestId("read-marker") }),
  ).toContainText("이어 붙인 글");
});

test("멈춘 대기 말풍선은 보내기로 다음 차례에 간다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "보내기 단추 첫 질문");
  await queueByButton(page, "보내기로 보낼 글", 1);
  await stopButton(page).click();
  await expect(page.getByTestId("pending-release")).toBeVisible({
    timeout: 30_000,
  });
  await page.getByTestId("pending-release").click();
  await expect(page.getByTestId("user-message").locator("p")).toHaveText(
    ["보내기 단추 첫 질문", "보내기로 보낼 글"],
    { timeout: 30_000 },
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
    timeout: 30_000,
  });
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
});

test("말풍선 둘 뒤의 답을 다시 생성해도 말풍선 둘이 그대로다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "다시 생성 첫 질문");
  await queueByButton(page, "창가로", 1);
  await queueByButton(page, "2명", 2);
  await releaseAndSettle(page, hermes, 2);

  await page.getByRole("button", { name: "답 다시 만들기" }).click();
  await expect(page.getByTestId("assistant-message")).toHaveCount(2, {
    timeout: 30_000,
  });
  await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
  await expect(page.getByTestId("user-message").locator("p")).toHaveText([
    "다시 생성 첫 질문",
    "창가로",
    "2명",
  ]);
});

test("Enter 로도 대기시킨다", async ({ page, hermes }) => {
  await beginHeldTurn(page, hermes, "대기 Enter 첫 질문");
  await messageBox(page).fill("Enter 로 보낸 대기 글");
  await messageBox(page).press("Enter");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
  await expect(page.getByTestId("queued-bubble")).toContainText(
    "Enter 로 보낸 대기 글",
  );
  await expect(messageBox(page)).toHaveValue("");

  await releaseAndSettle(page, hermes, 2);
});

test("대기 줄이 가득 차면 글을 되돌린다", async ({ page, hermes }) => {
  await beginHeldTurn(page, hermes, "대기 상한 첫 질문");
  await rejectEnqueue(page, "PENDING_QUEUE_FULL");
  await messageBox(page).fill("상한을 넘은 대기 글");
  await sendButton(page).click();
  await expect(page.getByText("대기 중인 메시지가 가득 찼어요")).toBeVisible();
  await expect(messageBox(page)).toHaveValue("상한을 넘은 대기 글");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);

  await releaseAndSettle(page, hermes, 1);
});

test("대기 메시지를 받지 않으면 까닭을 알린다", async ({
  page,
  hermes,
}) => {
  await beginHeldTurn(page, hermes, "대기 미수신 첫 질문");
  await rejectEnqueue(page, "CONVERSATION_BUSY");
  await messageBox(page).fill("받지 않는 대기 글");
  await sendButton(page).click();
  await expect(
    page.getByText("이 대화는 답이 끝난 뒤 보낼 수 있어요"),
  ).toBeVisible();
  await expect(messageBox(page)).toHaveValue("받지 않는 대기 글");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);

  await releaseAndSettle(page, hermes, 1);
});

test("다른 창에서 쌓은 대기 메시지가 보인다", async ({ page, hermes }) => {
  // `started`는 보내는 스트림에서 온다. 대화 사건의 연결도 열려야 다른 창의 변경을 받을 수 있다.
  const connected = page.waitForResponse(
    (response) =>
      /\/api\/chat\/conversations\/[^/]+\/events$/.test(response.url()) &&
      response.ok(),
  );
  const conversationId = await beginHeldTurn(
    page,
    hermes,
    "대기 다른 창 첫 질문",
  );
  await connected;
  const added = await page.request.post(
    `/api/chat/conversations/${conversationId}/pending`,
    {
      data: { text: "다른 창에서 쌓은 글" },
    },
  );
  expect(added.status(), "대기 메시지를 더한 응답의 상태").toBe(201);
  // 이 창이 보낸 turn 이 아직 돈다. 그동안에도 대기 줄 사건은 보류하지 않고 곧바로 반영한다.
  await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
  await expect(page.getByTestId("queued-bubble")).toContainText(
    "다른 창에서 쌓은 글",
  );
  await expect(stopButton(page)).toBeVisible();

  await releaseAndSettle(page, hermes, 2);
});

test("대화 사건 연결 직전에 쌓인 대기 메시지도 연결 뒤에 보인다", async ({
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
    "사건 연결 전 대기 메시지",
  );
  await expect
    .poll(() => readInitialQueue && openEvents !== undefined)
    .toBe(true);
  const added = await page.request.post(
    `/api/chat/conversations/${conversationId}/pending`,
    {
      data: { text: "연결되기 전에 쌓은 글" },
    },
  );
  expect(added.status()).toBe(201);
  const connected = page.waitForResponse(
    (response) =>
      response.url().endsWith(`/conversations/${conversationId}/events`) &&
      response.ok(),
  );
  await openEvents!();
  await connected;
  await expect(page.getByTestId("queued-bubble")).toContainText(
    "연결되기 전에 쌓은 글",
  );
  await releaseAndSettle(page, hermes, 2);
});

test("대기 메시지를 보내지 못하면 입력창 위에 까닭을 알린다", async ({
  page,
}) => {
  const created = await page.request.post("/api/chat", {
    data: { text: `대기 실패 알림 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok(), "대화를 만든 응답").toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };

  // 쌓인 글이 하나 있는 대기 줄을 채운다. 실패 사건 뒤에 다시 읽으면 멈춘 줄로 돌려준다.
  let failed = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/pending`,
    (route) =>
      route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          held: failed,
          items: [
            {
              id: 90_000_101,
              text: "보내지 못한 대기 글",
              createdAt: new Date().toISOString(),
            },
          ],
        }),
      }),
  );
  // turn 을 열지 못하면 `started` 없이 `error` 와 `pending` 이 온다. 대기 줄이 화면에 보인 뒤에 보낸다.
  let eventRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route) => {
      eventRequests += 1;
      if (eventRequests > 1) {
        // 두 번째 연결부터는 붙잡아 둔다. 같은 사건을 두 번 받지 않게 한다.
        await new Promise(() => {});
        return;
      }
      await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
      failed = true;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: [
          {
            type: "error",
            conversationId,
            code: "AGENT_DISABLED",
            message: "꺼진 에이전트라는 응답",
          },
          { type: "pending", conversationId },
        ]
          .map((event) => `data: ${JSON.stringify(event)}\n\n`)
          .join(""),
      });
    },
  );

  await page.goto(`/chat/${conversationId}`);

  await expect(
    page.getByText("이 에이전트는 지금 사용할 수 없어요."),
  ).toBeVisible();
  await expect(page.getByTestId("pending-release")).toBeVisible();
  await expect(page.getByTestId("queued-bubble")).toContainText(
    "보내지 못한 대기 글",
  );
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("대화 단위 SSE 가 다시 붙으면 대기 줄을 다시 읽는다", async ({ page }) => {
  const created = await page.request.post("/api/chat", {
    data: { text: `대기 줄 재연결 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok(), "대화를 만든 응답").toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };

  // 연결이 끊긴 사이에 대기 메시지가 보내져 대기 줄이 비었다. 그 `pending` 사건은 화면에 닿지 않는다.
  let sentWhileDisconnected = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/pending`,
    (route) =>
      route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          held: false,
          items: sentWhileDisconnected
            ? []
            : [
                {
                  id: 90_000_201,
                  text: "끊긴 사이에 보내진 글",
                  createdAt: new Date().toISOString(),
                },
              ],
        }),
      }),
  );
  let eventRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route) => {
      eventRequests += 1;
      if (eventRequests === 1) {
        // 대기 줄이 화면에 보인 뒤에 첫 연결을 사건 없이 닫는다. 화면이 잠시 뒤 다시 연다.
        await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
      } else {
        // 첫 연결 뒤의 초기 읽기는 옛 줄을 받는다. 끊긴 사이의 변화는 다시 연결할 때부터 보인다.
        sentWhileDisconnected = true;
      }
      // 다시 붙은 연결도 응답을 준다. 화면은 응답 머리글을 받아야 다시 붙었다고 본다. 붙잡아 두면 끝내 붙지 않는다.
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: ": connected\n\n",
      });
    },
  );

  await page.goto(`/chat/${conversationId}`);

  await expect(page.getByTestId("queued-bubble")).toContainText(
    "끊긴 사이에 보내진 글",
  );
  // 다시 읽은 줄에서 빠졌지만 기록에도 없는 글이라 확인 읽기 뒤 말풍선이 사라진다.
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0, {
    timeout: EVENTS_RECONNECT_MS + 10_000,
  });
  expect(
    eventRequests,
    "다시 연결하기 전에 대기 줄이 비었다",
  ).toBeGreaterThanOrEqual(2);
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test.describe("휴대폰", () => {
  test.use({ hasTouch: true, isMobile: true });

  test("읽기 전 말풍선을 길게 누르면 보내기 취소 하나만 있고, 읽은 말풍선에는 답장과 복사가 있다", async ({
    page,
    hermes,
  }) => {
    await beginHeldTurn(page, hermes, "휴대폰 첫 질문");
    await queueByButton(page, "길게 누를 글", 1);
    await longPress(page.getByTestId("queued-bubble"));
    await expect(page.getByTestId("reply-menu").getByRole("menuitem")).toHaveText(
      ["보내기 취소"],
    );
    await page.getByRole("menuitem", { name: "보내기 취소" }).click();
    await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
    await expect(messageBox(page)).toHaveValue("길게 누를 글");

    await releaseAndSettle(page, hermes, 1);
    await longPress(page.getByTestId("user-message").first());
    await expect(page.getByTestId("reply-menu").getByRole("menuitem")).toHaveText(
      ["답장", "복사"],
    );
  });
});

/** 터치 포인터로 0.7초 누른다. 메뉴는 그 뒤에 열린다 */
async function longPress(target: ReturnType<Page["getByTestId"]>) {
  const rect = (await target.boundingBox())!;
  await target.dispatchEvent("pointerdown", {
    pointerType: "touch",
    pointerId: 2,
    bubbles: true,
    clientX: rect.x + rect.width / 2,
    clientY: rect.y + rect.height / 2,
  });
  await target.page().waitForTimeout(700);
  await target.dispatchEvent("pointerup", {
    pointerType: "touch",
    pointerId: 2,
    bubbles: true,
  });
}

test("배포 중이라 보내기를 거절하면 대기 메시지로 넣지 않고 글을 입력창에 남긴다", async ({
  page,
}) => {
  // 무중단 배포 스펙 REQ1. 대화 잠금(`CONVERSATION_BUSY`)과 달리 업데이트 중 거절은 대기 메시지로 넣지 않는다.
  const created = await page.request.post("/api/chat", {
    data: { text: `배포 중 보내기 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok(), "대화를 만든 응답의 상태").toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  let enqueued = 0;
  await page.route(PENDING_ROUTE, async (route) => {
    if (route.request().method() === "POST") enqueued += 1;
    await route.fallback();
  });
  await page.route("**/api/chat/stream", (route) =>
    route.fulfill({
      status: 409,
      json: { code: "SERVICE_UPDATING", message: "the service is updating" },
    }),
  );
  await page.goto(`/chat/${conversationId}`);

  await messageBox(page).fill("배포 중에 쓴 글");
  await sendButton(page).click();
  await expect(
    page.getByText("업데이트 중이에요. 잠시 뒤 다시 보내 주세요."),
  ).toBeVisible();
  await expect(messageBox(page)).toHaveValue("배포 중에 쓴 글");
  await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
  expect(enqueued, "대기 메시지를 더한 요청 수").toBe(0);
});
