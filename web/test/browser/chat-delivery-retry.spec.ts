import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";
import { advanceClockUntil } from "./helpers.ts";

/** 시험이 채워 넣는 메시지 번호다. 실제로 저장된 메시지 번호와 겹치지 않게 크게 둔다. */
/** 화면이 닫힌 대화 사건 연결을 다시 여는 시간이다. 화면의 `EVENTS_RECONNECT_MS` 와 같다. */
const EVENTS_RECONNECT_MS = 5_000;
const EARLIER_NOTICE_ID = 91_000_001;
const LAST_NOTICE_ID = 91_000_002;
const RETRY_NOTICE_ID = 91_000_003;
const RETRY_ANSWER_ID = 91_000_004;
const RETRY_EXECUTION_ID = 91_000_005;
const DELIVERY_ID = 7;

const EARLIER_NOTICE = "첫 번째 도우미의 결과가 도착했어요.";
const LAST_NOTICE = "두 번째 도우미의 결과가 도착했어요.";
const RETRY_NOTICE = "두 번째 도우미의 결과를 다시 전달했어요.";
const RETRY_ANSWER = "도우미 두 곳의 결과를 하나로 정리했어요.";

type Delivery = { id: number; status: string } | null;
type Row = Record<string, unknown>;

const SSE_HEADERS = {
  "Content-Type": "text/event-stream; charset=utf-8",
  "Cache-Control": "no-cache",
};

function eventStream(events: Row[]): string {
  return events.map((event) => `data: ${JSON.stringify(event)}\n\n`).join("");
}

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 그 공개 식별자를 돌려준다. */
async function createConversation(page: Page, label: string): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

function notice(id: number, content: string, delivery: Delivery): Row {
  return {
    id,
    role: "SYSTEM",
    content,
    senderName: null,
    executionId: null,
    hasChildren: false,
    switchedTo: null,
    replacesMessageId: null,
    createdAt: new Date().toISOString(),
    attachments: [],
    artifacts: [],
    activity: null,
    status: null,
    delivery,
  };
}

function answer(
  id: number,
  content: string,
  executionId: number,
  delivery: Delivery = null,
): Row {
  return {
    id,
    role: "ASSISTANT",
    content,
    senderName: null,
    executionId,
    hasChildren: false,
    switchedTo: null,
    replacesMessageId: null,
    createdAt: new Date().toISOString(),
    attachments: [],
    artifacts: [],
    activity: null,
    status: "SUCCEEDED",
    delivery,
  };
}

/** 저장된 마지막 메시지 번호다. 서버가 실패 때의 마지막 메시지로 주는 값과 같다. */
async function lastMessageId(page: Page, conversationId: string) {
  const response = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  const { messages } = (await response.json()) as {
    messages: { id: number }[];
  };
  return messages[messages.length - 1].id;
}

/** 카드 목록을 대역한다. `failed()` 가 대화 끝에 다시 전달 단추를 그릴 묶음이다. */
async function routeFailedDeliveries(
  page: Page,
  conversationId: string,
  failed: () => Row[],
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route: Route) =>
      route.fulfill({
        json: {
          cards: [],
          recheckAt: null,
          elsewhere: [],
          failedDeliveries: failed(),
        },
      }),
  );
}

/** 저장된 메시지 끝에 `extra()` 가 돌려주는 줄을 덧붙여 이력으로 준다. */
async function routeMessages(
  page: Page,
  conversationId: string,
  extra: () => Row[],
  onServed?: () => void,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Row[];
      await route.fulfill({ response, json: asPage([...turns, ...extra()]) });
      onServed?.();
    },
  );
}

/** 대화 단위 SSE 는 사건 없이 붙잡아 둔다. 시험이 끝나며 경로를 풀 때 함께 버려진다. */
async function holdEvents(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
}

/** 마지막 알림 줄에 `delivery` 가 붙은 이력을 준다. 앞의 알림 줄에는 아무것도 붙지 않는다. */
async function openWithDelivery(
  page: Page,
  label: string,
  delivery: Delivery,
): Promise<string> {
  const conversationId = await createConversation(page, label);
  await routeMessages(page, conversationId, () => [
    notice(EARLIER_NOTICE_ID, EARLIER_NOTICE, null),
    notice(LAST_NOTICE_ID, LAST_NOTICE, delivery),
  ]);
  await holdEvents(page, conversationId);
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("system-message")).toHaveCount(2);
  return conversationId;
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("대화를 연 채 전달이 실패하거나 다른 답이 도는 동안에도 다시 전달 단추가 상태를 따른다", async ({
  page,
}) => {
  await test.step("대화를 연 채 자동 turn 이 시작 전에 실패하면 새로 고치지 않아도 단추를 보인다", async () => {
    const conversationId = await createConversation(page, "시작 전 실패 검사");
    // 처음 읽는 이력에는 알림 줄이 없다. 그 이력을 준 뒤 사건을 보내고, 실패한 뒤 읽는 이력에는 FAILED 가 붙는다.
    let failed = false;
    let firstMessagesServed!: () => void;
    const messagesServed = new Promise<void>((resolve) => {
      firstMessagesServed = resolve;
    });
    await routeMessages(
      page,
      conversationId,
      () =>
        failed
          ? [
              notice(LAST_NOTICE_ID, LAST_NOTICE, {
                id: DELIVERY_ID,
                status: "FAILED",
              }),
            ]
          : [],
      () => firstMessagesServed(),
    );
    let eventRequests = 0;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async (route: Route) => {
        eventRequests += 1;
        if (eventRequests > 1) {
          await new Promise(() => {});
          return;
        }
        await messagesServed;
        failed = true;
        await route.fulfill({
          status: 200,
          headers: SSE_HEADERS,
          body: eventStream([
            {
              type: "system",
              conversationId,
              messageId: LAST_NOTICE_ID,
              text: LAST_NOTICE,
            },
            {
              type: "error",
              conversationId,
              code: "HERMES_UNAVAILABLE",
              message: "connection refused",
            },
          ]),
        });
      },
    );

    await page.goto(`/chat/${conversationId}`);

    await expect(page.getByTestId("system-message")).toContainText(LAST_NOTICE);
    await expect(page.getByTestId("delivery-status")).toHaveText(
      "결과를 정리하지 못했어요",
    );
    await expect(
      page.getByRole("button", { name: "결과 다시 전달" }),
    ).toBeEnabled();
    await expect(page.getByTestId("system-message")).toHaveCount(1);
  });

  await test.step("대화를 연 채 결과 답 turn 이 시작 전에 실패하면 알림 줄이 없어도 새로 고치지 않고 대화 끝에 단추를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(
      page,
      "알림 줄 없는 시작 전 실패 검사",
    );
    let failed = false;
    let firstMessagesServed!: () => void;
    const messagesServed = new Promise<void>((resolve) => {
      firstMessagesServed = resolve;
    });
    await routeMessages(
      page,
      conversationId,
      () => [],
      () => firstMessagesServed(),
    );
    const afterMessageId = await lastMessageId(page, conversationId);
    await routeFailedDeliveries(page, conversationId, () =>
      failed
        ? [{ deliveryId: DELIVERY_ID, status: "FAILED", afterMessageId }]
        : [],
    );
    let eventRequests = 0;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async (route: Route) => {
        eventRequests += 1;
        if (eventRequests > 1) {
          await new Promise(() => {});
          return;
        }
        await messagesServed;
        failed = true;
        await route.fulfill({
          status: 200,
          headers: SSE_HEADERS,
          body: eventStream([
            {
              type: "error",
              conversationId,
              code: "HERMES_UNAVAILABLE",
              message: "connection refused",
            },
          ]),
        });
      },
    );

    await page.goto(`/chat/${conversationId}`);

    await expect(
      page
        .getByTestId("failed-delivery")
        .getByRole("button", { name: "결과 다시 전달" }),
    ).toBeEnabled();
    await expect(page.getByTestId("system-message")).toHaveCount(0);
  });

  await test.step("다른 turn 이 도는 동안 단추가 막히고 그 turn 이 끝나면 다시 눌린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(
      page,
      "다른 turn 진행 중 검사",
    );
    await routeMessages(page, conversationId, () => [
      notice(EARLIER_NOTICE_ID, EARLIER_NOTICE, null),
      notice(LAST_NOTICE_ID, LAST_NOTICE, {
        id: DELIVERY_ID,
        status: "FAILED",
      }),
    ]);
    // 자동 turn 의 앞부분을 먼저 보내고, 화면이 다시 연결하면 시험이 막힌 단추를 본 다음에 끝 사건을 보낸다.
    let releaseDone!: () => void;
    const doneReleased = new Promise<void>((resolve) => {
      releaseDone = resolve;
    });
    let eventRequests = 0;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async (route: Route) => {
        eventRequests += 1;
        if (eventRequests === 1) {
          await route.fulfill({
            status: 200,
            headers: SSE_HEADERS,
            body: eventStream([
              {
                type: "started",
                conversationId,
                executionId: RETRY_EXECUTION_ID,
              },
              { type: "delta", text: RETRY_ANSWER },
            ]),
          });
          return;
        }
        if (eventRequests === 2) {
          await doneReleased;
          await route.fulfill({
            status: 200,
            headers: SSE_HEADERS,
            body: eventStream([
              {
                type: "done",
                conversationId,
                messageId: RETRY_ANSWER_ID,
                executionId: RETRY_EXECUTION_ID,
              },
            ]),
          });
          return;
        }
        await new Promise(() => {});
      },
    );
    const retryRequests: string[] = [];
    await page.route(
      `**/api/chat/conversations/${conversationId}/deliveries/*/retry`,
      async (route: Route) => {
        retryRequests.push(route.request().url());
        await route.fulfill({
          status: 409,
          json: { code: "CONVERSATION_BUSY", message: "busy" },
        });
      },
    );

    // 화면이 닫힌 사건 연결을 다시 여는 5초는 가상 시계로 앞당긴다.
    await page.clock.install();
    await page.goto(`/chat/${conversationId}`);

    const button = page.getByRole("button", { name: "결과 다시 전달" });
    const composer = page.getByTestId("composer-shell");
    await expect(composer.getByRole("button", { name: "중지" })).toBeVisible();
    await expect(button).toBeDisabled();
    // 막힌 단추를 눌러도 요청이 나가지 않는다.
    await button.click({ force: true });
    releaseDone();

    await advanceClockUntil(
      page,
      EVENTS_RECONNECT_MS,
      async () =>
        (await composer.getByRole("button", { name: "중지" }).count()) === 0,
      "다시 연 사건 연결의 끝 사건",
    );
    await expect(button).toBeEnabled();
    expect(retryRequests).toEqual([]);
  });
});

test("결과 전달의 실패 단추는 지금 실패한 전달에만 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("옛 실패가 있는 대화에 뒤 메시지가 있으면 단추를 보이지 않고, 앞 메시지를 더 불러와도 그대로다", async () => {
    const conversationId = await createConversation(page, "지난 실패 검사");
    const older = [
      answer(80_000_001, "오래전에 맡긴 답이에요.", 80_000_101),
      answer(80_000_002, "그다음에 맡긴 답이에요.", 80_000_102),
    ];
    let loadedOlder = false;
    await page.route(
      `**/api/chat/conversations/${conversationId}/messages/page*`,
      async (route: Route) => {
        if (new URL(route.request().url()).searchParams.has("before")) {
          loadedOlder = true;
          await route.fulfill({ json: asPage(older, false, true) });
          return;
        }
        const response = await route.fetch();
        const turns = (await response.json()).messages as Row[];
        // 옛 메시지보다 번호가 큰 뒤 대화를 덧붙인다
        await route.fulfill({
          response,
          json: asPage(
            [...turns, answer(90_000_001, "며칠 뒤의 답이에요.", 90_000_101)],
            true,
          ),
        });
      },
    );
    await routeFailedDeliveries(page, conversationId, () => OLD_FAILURES);
    await holdEvents(page, conversationId);
    const tasksServed = page.waitForResponse(
      `**/api/chat/conversations/${conversationId}/tasks`,
    );
    await page.goto(`/chat/${conversationId}`);
    await (await tasksServed).finished();
    await expect(page.getByTestId("assistant-message").first()).toBeVisible();

    const retry = page.getByTestId("failed-delivery");
    await expect
      .poll(async () => {
        await page
          .getByTestId("assistant-message")
          .first()
          .scrollIntoViewIfNeeded();
        return loadedOlder;
      })
      .toBe(true);
    await expect(page.getByText("오래전에 맡긴 답이에요.")).toBeVisible();
    await expect(retry).toHaveCount(0);
  });

  await test.step("방금 실패한 결과 전달은 마지막 답 아래에 단추를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page, "방금 실패 검사");
    await routeMessages(page, conversationId, () => [
      answer(RETRY_ANSWER_ID, "맡겼어요.", RETRY_EXECUTION_ID),
    ]);
    await routeFailedDeliveries(page, conversationId, () => [
      {
        deliveryId: DELIVERY_ID,
        status: "FAILED",
        afterMessageId: RETRY_ANSWER_ID,
      },
    ]);
    await holdEvents(page, conversationId);
    await page.goto(`/chat/${conversationId}`);

    await expect(
      page.getByTestId("failed-delivery").getByTestId("delivery-retry"),
    ).toBeEnabled();
  });

  await test.step("중지한 전달은 같은 이름의 단추를 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openWithDelivery(page, "전달 중지 표시 검사", {
      id: DELIVERY_ID,
      status: "STOPPED",
    });

    const last = page.getByTestId("system-message").nth(1);
    await expect(last.getByTestId("delivery-status")).toHaveText(
      "결과 정리를 중지했어요",
    );
    await expect(
      last.getByRole("button", { name: "결과 다시 전달" }),
    ).toBeEnabled();
  });

  for (const [name, delivery] of [
    ["전달 상태가 없는", null],
    ["전달이 끝난", { id: DELIVERY_ID, status: "DELIVERED" }],
    ["전달이 도는 중인", { id: DELIVERY_ID, status: "DELIVERING" }],
  ] as [string, Delivery][]) {
    await test.step(`${name} 알림 줄에는 상태 글과 단추가 없다`, async () => {
      if (testInfo.project.name !== "desktop") return;
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await openWithDelivery(page, "전달 상태 숨김 검사", delivery);

      await expect(page.getByTestId("system-message").nth(1)).toContainText(
        LAST_NOTICE,
      );
      await expect(page.getByTestId("delivery-status")).toHaveCount(0);
      await expect(page.getByTestId("delivery-retry")).toHaveCount(0);
      await expect(
        page.getByTestId("system-message").getByRole("button"),
      ).toHaveCount(0);
    });
  }

  await test.step("알림 줄 없이 온 결과 답의 묶음이 실패하면 그 답 아래에 상태와 단추를 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(
      page,
      "결과 답 아래 단추 검사",
    );
    await routeMessages(page, conversationId, () => [
      answer(RETRY_ANSWER_ID, "정리하다 멈춘 답", RETRY_EXECUTION_ID, {
        id: DELIVERY_ID,
        status: "STOPPED",
      }),
    ]);
    await holdEvents(page, conversationId);
    await page.goto(`/chat/${conversationId}`);

    const resultAnswer = page.getByTestId("assistant-message").last();
    await expect(resultAnswer).toContainText("정리하다 멈춘 답");
    await expect(resultAnswer.getByTestId("delivery-status")).toHaveText(
      "결과 정리를 중지했어요",
    );
    await expect(
      resultAnswer.getByRole("button", { name: "결과 다시 전달" }),
    ).toBeEnabled();
    await expect(page.getByTestId("system-message")).toHaveCount(0);
    await expect(page.getByTestId("delivery-retry")).toHaveCount(1);
  });
});

test("다시 전달은 한 번만 보내고 답을 그린 뒤 단추를 치우며 한도에 닿으면 알린다", async ({
  page,
}) => {
  await test.step("누르면 단추를 막고 한 번만 보내며 다시 전달한 답을 그린 뒤 단추가 사라진다", async () => {
    const conversationId = await createConversation(
      page,
      "전달 다시 전달 검사",
    );
    let retried = false;
    await routeMessages(page, conversationId, () =>
      retried
        ? [
            notice(EARLIER_NOTICE_ID, EARLIER_NOTICE, null),
            notice(LAST_NOTICE_ID, LAST_NOTICE, null),
            notice(RETRY_NOTICE_ID, RETRY_NOTICE, {
              id: DELIVERY_ID,
              status: "DELIVERED",
            }),
            answer(RETRY_ANSWER_ID, RETRY_ANSWER, RETRY_EXECUTION_ID),
          ]
        : [
            notice(EARLIER_NOTICE_ID, EARLIER_NOTICE, null),
            notice(LAST_NOTICE_ID, LAST_NOTICE, {
              id: DELIVERY_ID,
              status: "FAILED",
            }),
          ],
    );
    await holdEvents(page, conversationId);
    const retryRequests: string[] = [];
    let releaseRetry!: () => void;
    const retryReleased = new Promise<void>((resolve) => {
      releaseRetry = resolve;
    });
    await page.route(
      `**/api/chat/conversations/${conversationId}/deliveries/*/retry`,
      async (route: Route) => {
        retryRequests.push(
          `${route.request().method()} ${new URL(route.request().url()).pathname}`,
        );
        // 시험이 막힌 단추를 본 다음에 응답한다.
        await retryReleased;
        retried = true;
        await route.fulfill({
          status: 200,
          headers: SSE_HEADERS,
          body: eventStream([
            {
              type: "system",
              conversationId,
              messageId: RETRY_NOTICE_ID,
              text: RETRY_NOTICE,
            },
            {
              type: "started",
              conversationId,
              executionId: RETRY_EXECUTION_ID,
            },
            { type: "delta", text: RETRY_ANSWER },
            {
              type: "done",
              conversationId,
              messageId: RETRY_ANSWER_ID,
              executionId: RETRY_EXECUTION_ID,
            },
          ]),
        });
      },
    );
    await page.goto(`/chat/${conversationId}`);

    await expect(page.getByTestId("system-message")).toHaveCount(2);
    const notices = page.getByTestId("system-message");
    await expect(notices.nth(1)).toContainText(LAST_NOTICE);
    await expect(notices.nth(1).getByTestId("delivery-status")).toHaveText(
      "결과를 정리하지 못했어요",
    );
    await expect(
      notices.nth(1).getByRole("button", { name: "결과 다시 전달" }),
    ).toBeEnabled();
    await expect(notices.first()).toContainText(EARLIER_NOTICE);
    await expect(notices.first().getByTestId("delivery-status")).toHaveCount(0);
    await expect(notices.first().getByRole("button")).toHaveCount(0);
    await expect(page.getByTestId("delivery-retry")).toHaveCount(1);

    const button = page.getByRole("button", { name: "결과 다시 전달" });
    await button.click();
    await expect(button).toBeDisabled();
    // 막힌 단추를 다시 눌러도 요청이 늘지 않는다.
    await button.click({ force: true });
    releaseRetry();

    const answers = page.getByTestId("assistant-message");
    await expect(answers.last()).toContainText(RETRY_ANSWER);
    await expect(answers.last().locator("time")).toHaveCount(1);
    await expect(answers).toHaveCount(2);
    await expect(page.getByTestId("system-message")).toHaveCount(3);
    await expect(page.getByTestId("delivery-retry")).toHaveCount(0);
    await expect(page.getByTestId("delivery-status")).toHaveCount(0);
    expect(retryRequests).toEqual([
      `POST /api/chat/conversations/${conversationId}/deliveries/${DELIVERY_ID}/retry`,
    ]);
  });

  await test.step("한도에 닿으면 안내를 보이고 단추를 다시 누를 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page, "전달 한도 검사");
    await routeMessages(page, conversationId, () => [
      notice(EARLIER_NOTICE_ID, EARLIER_NOTICE, null),
      notice(LAST_NOTICE_ID, LAST_NOTICE, {
        id: DELIVERY_ID,
        status: "FAILED",
      }),
    ]);
    await holdEvents(page, conversationId);
    await page.route(
      `**/api/chat/conversations/${conversationId}/deliveries/*/retry`,
      (route: Route) =>
        route.fulfill({
          status: 409,
          json: { code: "USER_BUSY", message: "too many running" },
        }),
    );
    await page.goto(`/chat/${conversationId}`);

    const button = page.getByRole("button", { name: "결과 다시 전달" });
    await button.click();

    await expect(
      page.getByText(
        "진행 중인 작업이 많아요. 진행 중인 작업이 끝난 뒤 다시 보내 주세요.",
      ),
    ).toBeVisible();
    await expect(button).toBeEnabled();
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
  });

  await test.step("알림 줄도 결과 답도 없는 실패 묶음은 대화 끝에 단추를 보이고, 다시 전달한 뒤 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page, "대화 끝 단추 검사");
    let retried = false;
    await routeMessages(page, conversationId, () =>
      retried
        ? [
            notice(RETRY_NOTICE_ID, RETRY_NOTICE, {
              id: DELIVERY_ID,
              status: "DELIVERED",
            }),
            answer(RETRY_ANSWER_ID, RETRY_ANSWER, RETRY_EXECUTION_ID),
          ]
        : [],
    );
    const afterMessageId = await lastMessageId(page, conversationId);
    await routeFailedDeliveries(page, conversationId, () =>
      retried
        ? []
        : [{ deliveryId: DELIVERY_ID, status: "FAILED", afterMessageId }],
    );
    await holdEvents(page, conversationId);
    const retryRequests: string[] = [];
    await page.route(
      `**/api/chat/conversations/${conversationId}/deliveries/*/retry`,
      async (route: Route) => {
        retryRequests.push(new URL(route.request().url()).pathname);
        retried = true;
        await route.fulfill({
          status: 200,
          headers: SSE_HEADERS,
          body: eventStream([
            {
              type: "system",
              conversationId,
              messageId: RETRY_NOTICE_ID,
              text: RETRY_NOTICE,
            },
            {
              type: "started",
              conversationId,
              executionId: RETRY_EXECUTION_ID,
            },
            { type: "delta", text: RETRY_ANSWER },
            {
              type: "done",
              conversationId,
              messageId: RETRY_ANSWER_ID,
              executionId: RETRY_EXECUTION_ID,
            },
          ]),
        });
      },
    );
    await page.goto(`/chat/${conversationId}`);

    const end = page.getByTestId("failed-delivery");
    await expect(end.getByTestId("delivery-status")).toHaveText(
      "결과를 정리하지 못했어요",
    );
    await end.getByRole("button", { name: "결과 다시 전달" }).click();

    await expect(page.getByTestId("assistant-message").last()).toContainText(
      RETRY_ANSWER,
    );
    await expect(page.getByTestId("failed-delivery")).toHaveCount(0);
    await expect(page.getByTestId("delivery-retry")).toHaveCount(0);
    expect(retryRequests).toEqual([
      `/api/chat/conversations/${conversationId}/deliveries/${DELIVERY_ID}/retry`,
    ]);
  });
});

const OLD_FAILURES = [
  { deliveryId: DELIVERY_ID, status: "FAILED", afterMessageId: 80_000_001 },
  {
    deliveryId: DELIVERY_ID + 1,
    status: "STOPPED",
    afterMessageId: 80_000_002,
  },
];
