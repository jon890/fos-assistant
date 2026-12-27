import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { advanceClockUntil } from "./helpers.ts";
import { HANDOFF, ID, STATE } from "./login-card-values.ts";
import { asPage } from "./message-pages.ts";

/** 화면이 대화 단위 SSE 를 다시 열기까지 기다리는 시간이다. 화면의 값과 같아야 한다. */
const EVENTS_RECONNECT_MS = 5_000;

/** 보는 창이 도는 turn 을 다시 묻는 주기다. 화면의 값과 같아야 한다. */
const OBSERVE_INTERVAL_MS = 3_000;

/** 시험이 채워 넣는 메시지 번호다. 실제로 저장된 메시지 번호와 겹치지 않게 크게 둔다. */
const SYSTEM_MESSAGE_ID = 90_000_001;
const AUTO_ANSWER_ID = 90_000_002;
const AUTO_EXECUTION_ID = 90_000_003;

const NOTICE = "위임한 작업의 결과가 도착했어요.";
const AUTO_ANSWER = "위임 결과를 정리했어요.";

type ChatEventBody = Record<string, unknown> & { type: string };

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 그 공개 식별자를 돌려준다. */
async function createConversation(page: Page, label: string): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

function eventStream(events: ChatEventBody[]): string {
  return events.map((event) => `data: ${JSON.stringify(event)}\n\n`).join("");
}

/**
 * 대화 단위 SSE 의 첫 요청에 `first` 사건을 한 번에 채워 주고, 두 번째 요청부터는 사건 없이 붙잡아 둔다.
 *
 * <p>한 번에 채운 응답은 곧바로 닫히므로 화면이 다시 연결한다. 붙잡아 두어야 같은 사건을 두 번 받지 않는다.
 * 받은 요청 수를 읽는 함수를 돌려준다.
 */
async function routeEvents(
  page: Page,
  conversationId: string,
  first: ChatEventBody[],
  beforeFirst?: () => Promise<void>,
) {
  let requests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      requests += 1;
      if (requests === 1) {
        await beforeFirst?.();
        await route.fulfill({
          status: 200,
          headers: {
            "Content-Type": "text/event-stream; charset=utf-8",
            "Cache-Control": "no-cache",
          },
          body: eventStream(first),
        });
        return;
      }
      // 연결을 붙잡아 둔다. 시험이 끝나며 경로를 풀 때 함께 버려진다.
      await new Promise(() => {});
    },
  );
  return () => requests;
}

/** 닫힌 SSE 를 다시 여는 타이머를 진행하고 두 번째 요청을 확인한다. */
async function advanceUntilReconnected(page: Page, requests: () => number) {
  await advanceClockUntil(
    page,
    EVENTS_RECONNECT_MS,
    () => requests() >= 2,
    "대화 단위 SSE 를 다시 열지 않았다",
  );
}

/** 저장된 메시지 끝에 알림 줄과 그 뒤의 답을 덧붙인다. `ready` 가 참일 때만 덧붙인다. */
async function routeMessagesWithWake(
  page: Page,
  conversationId: string,
  notice: string,
  ready: () => boolean,
  onServed?: () => void,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      if (ready()) {
        const createdAt = new Date().toISOString();
        turns.push(
          {
            id: SYSTEM_MESSAGE_ID,
            role: "SYSTEM",
            content: notice,
            senderName: null,
            executionId: null,
            hasChildren: false,
            switchedTo: null,
            replacesMessageId: null,
            createdAt,
            attachments: [],
            artifacts: [],
            activity: null,
            status: null,
          },
          {
            id: AUTO_ANSWER_ID,
            role: "ASSISTANT",
            content: AUTO_ANSWER,
            senderName: null,
            executionId: AUTO_EXECUTION_ID,
            hasChildren: false,
            switchedTo: null,
            replacesMessageId: null,
            createdAt,
            attachments: [],
            artifacts: [],
            activity: null,
            status: "SUCCEEDED",
          },
        );
      }
      await route.fulfill({ response, json: asPage(turns) });
      onServed?.();
    },
  );
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("대화를 연 채로 자동 turn 이 오면 알림 줄과 답이 보인다", async ({
  page,
}) => {
  const conversationId = await createConversation(
    page,
    "위임 깨우기 실시간 검사",
  );
  // 처음 읽는 이력에는 알림 줄과 답이 없다. 그 이력을 준 뒤에 사건을 보내야 화면이 사건으로 그린 것을 본다.
  let delivered = false;
  let firstMessagesServed!: () => void;
  const messagesServed = new Promise<void>((resolve) => {
    firstMessagesServed = resolve;
  });
  await routeMessagesWithWake(
    page,
    conversationId,
    NOTICE,
    () => delivered,
    () => firstMessagesServed(),
  );
  await routeEvents(
    page,
    conversationId,
    [
      {
        type: "system",
        conversationId,
        messageId: SYSTEM_MESSAGE_ID,
        text: NOTICE,
      },
      { type: "started", conversationId, executionId: AUTO_EXECUTION_ID },
      { type: "delta", text: AUTO_ANSWER },
      {
        type: "done",
        conversationId,
        messageId: AUTO_ANSWER_ID,
        executionId: AUTO_EXECUTION_ID,
      },
    ],
    async () => {
      await messagesServed;
      delivered = true;
    },
  );

  await page.goto(`/chat/${conversationId}`);

  await expect(page.getByTestId("system-message")).toHaveText(NOTICE);
  const answer = page.getByTestId("assistant-message").last();
  await expect(answer).toContainText(AUTO_ANSWER);
  // 끝난 뒤 저장된 이력으로 맞춰져 알림 줄과 답이 한 번씩만 보인다.
  await expect(answer.locator("time")).toHaveCount(1);
  await expect(page.getByTestId("system-message")).toHaveCount(1);
  await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0);
});

test("저장된 알림 줄은 버튼 없는 한 줄로 보이고 그 뒤 답은 다시 만들 수 없으며 가로로 넘치지 않는다 @both", async ({
  page,
}) => {
  const conversationId = await createConversation(page, "알림 줄 표시 검사");
  // 띄어 쓸 자리가 없는 긴 글도 줄바꿈해야 한다.
  const longNotice = `${NOTICE} ${"결과".repeat(20)}${"a".repeat(240)}`;
  await routeMessagesWithWake(page, conversationId, longNotice, () => true);
  await routeEvents(page, conversationId, []);

  await page.goto(`/chat/${conversationId}`);

  const notice = page.getByTestId("system-message");
  await expect(notice).toHaveText(longNotice);
  await expect(notice.getByRole("button")).toHaveCount(0);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  await expect(answers.last()).toContainText(AUTO_ANSWER);
  // 저장된 이력을 그린 뒤라 시각이 붙는다. 그때까지 기다려야 단추가 그려진 뒤를 본다.
  await expect(answers.last().locator("time")).toHaveCount(1);
  // 동작 줄이 그려졌는지 복사 단추로 본다.
  await expect(
    answers.last().getByRole("button", { name: /복사/ }),
  ).toHaveCount(1);

  const width = page.viewportSize()!.width;
  const box = await notice.boundingBox();
  expect(box, "알림 줄이 그려지지 않았다").not.toBeNull();
  expect(box!.x).toBeGreaterThanOrEqual(0);
  expect(
    box!.x + box!.width,
    `알림 줄이 화면 폭 ${width} 을 넘었다`,
  ).toBeLessThanOrEqual(width);
  expect(
    await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    ),
  ).toBeLessThanOrEqual(0);
  expect(
    await page
      .getByTestId("message-scroll")
      .evaluate((element) => element.scrollWidth - element.clientWidth),
  ).toBeLessThanOrEqual(0);
});

test("대화 단위 SSE 가 닫히면 5초 뒤 다시 연결하고 같은 사건을 두 번 그리지 않는다", async ({
  page,
}) => {
  const conversationId = await createConversation(
    page,
    "대화 SSE 다시 연결 검사",
  );
  const firstResponse = Promise.withResolvers<void>();
  const requests = await routeEvents(
    page,
    conversationId,
    [
      {
        type: "system",
        conversationId,
        messageId: SYSTEM_MESSAGE_ID,
        text: NOTICE,
      },
    ],
    () => firstResponse.promise,
  );

  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);
  // 첫 응답을 닫기 전에 시계를 멈춰 렌더링 속도가 재연결 시각에 섞이지 않게 한다.
  const now = await page.evaluate(() => Date.now());
  await page.clock.pauseAt(now + 1_000);
  firstResponse.resolve();

  await expect(page.getByTestId("system-message")).toHaveText(NOTICE);
  await page.clock.runFor(EVENTS_RECONNECT_MS - 500);
  expect(requests(), "재연결 간격을 채우기 전에 연결을 열었다").toBe(1);
  await page.clock.runFor(1_000);
  await expect
    .poll(requests, { message: "재연결 간격 뒤에도 연결을 열지 않았다" })
    .toBe(2);
  await expect(page.getByTestId("system-message")).toHaveCount(1);
});

test("보낸 turn 이 도는 중에 자동 turn 사건이 와도 보낸 답과 알림 줄과 자동 답이 모두 남고 자동 turn 이 끝날 때까지 중지를 보인다", async ({
  page,
}) => {
  const conversationId = await createConversation(
    page,
    "보낸 turn 과 자동 turn 겹침 검사",
  );
  const question = `겹침 검사 질문 ${Date.now()}`;
  let wakeSaved = false;
  await routeMessagesWithWake(page, conversationId, NOTICE, () => wakeSaved);

  let markUserSent!: () => void;
  const userSent = new Promise<void>((resolve) => {
    markUserSent = resolve;
  });
  const reconnected = Promise.withResolvers<void>();
  let releaseAutoDone!: () => void;
  const autoDoneReleased = new Promise<void>((resolve) => {
    releaseAutoDone = resolve;
  });
  let eventRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      eventRequests += 1;
      const headers = {
        "Content-Type": "text/event-stream; charset=utf-8",
        "Cache-Control": "no-cache",
      };
      if (eventRequests === 1) {
        // 보낸 turn 의 스트림이 끝나기 전에 자동 turn 의 앞부분을 보낸다. 응답이 닫혀 화면이 다시 연결한다.
        await userSent;
        await route.fulfill({
          status: 200,
          headers,
          body: eventStream([
            {
              type: "system",
              conversationId,
              messageId: SYSTEM_MESSAGE_ID,
              text: NOTICE,
            },
            { type: "started", conversationId, executionId: AUTO_EXECUTION_ID },
            { type: "delta", text: AUTO_ANSWER },
          ]),
        });
        return;
      }
      if (eventRequests === 2) {
        reconnected.resolve();
        // 다시 연결한 뒤 시험이 막힌 입력창을 본 다음에 자동 turn 을 끝낸다.
        await autoDoneReleased;
        wakeSaved = true;
        await route.fulfill({
          status: 200,
          headers,
          body: eventStream([
            {
              type: "done",
              conversationId,
              messageId: AUTO_ANSWER_ID,
              executionId: AUTO_EXECUTION_ID,
            },
          ]),
        });
        return;
      }
      await new Promise(() => {});
    },
  );
  await page.route("**/api/chat/stream", async (route: Route) => {
    markUserSent();
    // 화면이 앞의 사건을 읽고 다시 연결한 뒤에 보낸 turn 의 스트림을 돌려준다.
    await reconnected.promise;
    const response = await route.fetch();
    await route.fulfill({ response });
  });

  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(1);
  await page.getByRole("textbox", { name: "메시지" }).fill(question);
  await page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "보내기" })
    .click();
  await advanceUntilReconnected(page, () => eventRequests);

  // 보낸 turn 의 답이 저장된 이력으로 바뀐 뒤에도 알림 줄과 흘러온 자동 답이 남아 있다.
  await expect(page.getByTestId("user-message").last()).toContainText(question);
  await expect(answers.nth(1).locator("time")).toHaveCount(1);
  await expect(page.getByTestId("system-message")).toHaveText(NOTICE);
  await expect(answers).toHaveCount(3);
  await expect(answers.last()).toContainText(AUTO_ANSWER);
  const composer = page.getByTestId("composer-shell");
  await expect(composer.getByRole("button", { name: "중지" })).toBeVisible();

  releaseAutoDone();

  await expect(composer.getByRole("button", { name: "중지" })).toHaveCount(0);
  await expect(answers.last().locator("time")).toHaveCount(1);
  await expect(answers).toHaveCount(3);
  await expect(answers.last()).toContainText(AUTO_ANSWER);
  await expect(page.getByTestId("system-message")).toHaveCount(1);
});

test("대화 단위 SSE 가 다시 연결되면 끊긴 사이 끝난 자동 turn 을 이력에서 읽어 보인다", async ({
  page,
}) => {
  const conversationId = await createConversation(page, "다시 연결 이력 검사");
  // 처음 이력을 준 뒤 연결이 끊긴 사이에 자동 turn 이 열리고 끝난 것으로 둔다.
  let wakeSaved = false;
  let firstMessagesServed!: () => void;
  const messagesServed = new Promise<void>((resolve) => {
    firstMessagesServed = resolve;
  });
  await routeMessagesWithWake(
    page,
    conversationId,
    NOTICE,
    () => wakeSaved,
    () => firstMessagesServed(),
  );
  // 화면은 다시 연 연결의 응답을 받은 뒤 이력을 읽는다. 그래서 두 번째 요청까지는 사건 없이 응답하고 그 뒤로는 붙잡아 둔다.
  let eventRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      eventRequests += 1;
      if (eventRequests > 2) {
        await new Promise(() => {});
        return;
      }
      if (eventRequests === 1) await messagesServed;
      // 첫 연결도 이력을 읽고 한참 뒤에 붙으면 한 번 맞춘다. 끊긴 사이에 끝난 것으로 보이게 두 번째 연결을 받을 때 저장한다.
      else wakeSaved = true;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: "",
      });
    },
  );

  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);

  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await expect(page.getByTestId("system-message")).toHaveCount(0);
  await advanceUntilReconnected(page, () => eventRequests);
  await expect(page.getByTestId("system-message")).toHaveText(NOTICE);
  expect(
    eventRequests,
    "다시 연결하기 전에 이력을 다시 읽었다",
  ).toBeGreaterThanOrEqual(2);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  await expect(answers.last()).toContainText(AUTO_ANSWER);
});

test("자동 turn 을 받던 중 대화 단위 SSE 가 끊겨 끝 사건을 놓쳐도 그 turn 이 돌지 않으면 저장된 답을 보이고 입력창을 풀며, 이력을 읽는 동안에도 로그인 카드는 그 답 아래에 남는다", async ({
  page,
}) => {
  const conversationId = await createConversation(
    page,
    "자동 turn 끝 놓침 검사",
  );
  let wakeSaved = false;
  await routeMessagesWithWake(page, conversationId, NOTICE, () => wakeSaved);
  // 자동 turn 의 답이 띄운 로그인 카드다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) =>
      route.fulfill({
        json: [{ ...HANDOFF, originExecutionId: AUTO_EXECUTION_ID }],
      }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route: Route) =>
    route.fulfill({ json: STATE }),
  );
  // 다시 연결한 뒤의 이력 읽기를 붙잡아, 읽는 동안의 화면을 본다.
  let releaseHistory!: () => void;
  const historyReleased = new Promise<void>((resolve) => {
    releaseHistory = resolve;
  });
  let heldReads = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      if (wakeSaved) {
        heldReads += 1;
        await historyReleased;
      }
      await route.fallback();
    },
  );
  // 처음 읽은 이력이 그려진 뒤에 사건을 보낸다. 이력을 합칠 때 번호 없는 임시 답 줄은 버려지기 때문이다.
  let releaseEvents!: () => void;
  const eventsReleased = new Promise<void>((resolve) => {
    releaseEvents = resolve;
  });
  // 끊긴 사이 자동 turn 이 끝났다. 다시 연결해도 끝 사건은 오지 않고, 도는 turn 도 없다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/running`,
    (route: Route) =>
      route.fulfill({
        json: { running: false, executionId: null, startedAt: null },
      }),
  );
  let releaseReconnect!: () => void;
  const reconnectReleased = new Promise<void>((resolve) => {
    releaseReconnect = resolve;
  });
  let eventRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      eventRequests += 1;
      const headers = {
        "Content-Type": "text/event-stream; charset=utf-8",
        "Cache-Control": "no-cache",
      };
      if (eventRequests === 1) {
        await eventsReleased;
        await route.fulfill({
          status: 200,
          headers,
          body: eventStream([
            {
              type: "system",
              conversationId,
              messageId: SYSTEM_MESSAGE_ID,
              text: NOTICE,
            },
            { type: "started", conversationId, executionId: AUTO_EXECUTION_ID },
            { type: "delta", text: AUTO_ANSWER },
          ]),
        });
        return;
      }
      if (eventRequests === 2) {
        // 시험이 막힌 입력창을 본 다음에 다시 연결을 받는다.
        await reconnectReleased;
        wakeSaved = true;
        await route.fulfill({ status: 200, headers, body: "" });
        return;
      }
      await new Promise(() => {});
    },
  );

  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);

  const answers = page.getByTestId("assistant-message");
  const composer = page.getByTestId("composer-shell");
  await expect(answers.first().locator("time")).toHaveCount(1);
  releaseEvents();
  await expect(page.getByTestId("system-message")).toHaveText(NOTICE);
  await expect(answers.last()).toContainText(AUTO_ANSWER);
  await expect(composer.getByRole("button", { name: "중지" })).toBeVisible();
  const card = answers.last().getByTestId("login-card");
  await expect(card).toBeVisible();
  await advanceUntilReconnected(page, () => eventRequests);
  releaseReconnect();

  await expect.poll(() => heldReads).toBeGreaterThan(0);
  // 화면이 그려질 틈을 두 번 준 뒤에 본다. 카드가 대화 맨 아래로 갔으면 답 안에 없다.
  await page.evaluate(
    () =>
      new Promise((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(resolve)),
      ),
  );
  expect(await card.count(), "이력을 읽는 동안 카드가 답 아래를 떠났다").toBe(
    1,
  );
  releaseHistory();

  await expect(composer.getByRole("button", { name: "중지" })).toHaveCount(0);
  expect(
    eventRequests,
    "다시 연결하기 전에 입력창이 풀렸다",
  ).toBeGreaterThanOrEqual(2);
  await expect(answers).toHaveCount(2);
  await expect(answers.last().locator("time")).toHaveCount(1);
  await expect(answers.last()).toContainText(AUTO_ANSWER);
  await expect(page.getByTestId("system-message")).toHaveCount(1);
  await expect(card).toHaveCount(1);
});

/** 첫 연결을 `first` 사건으로 닫고 두 번째 연결은 사건 없이 닫는다. 그 뒤로는 붙잡아 둔다. 받은 요청 수를 읽는 함수를 돌려준다. */
async function routeEventsMissingStart(
  page: Page,
  conversationId: string,
  first: ChatEventBody[],
  beforeFirst: () => Promise<void>,
) {
  let requests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      requests += 1;
      if (requests > 2) {
        await new Promise(() => {});
        return;
      }
      const body = requests === 1 ? eventStream(first) : "";
      if (requests === 1) await beforeFirst();
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body,
      });
    },
  );
  return () => requests;
}

for (const { name, finishedBefore, failures } of [
  { name: "처음 열린 자동 turn", finishedBefore: false, failures: 0 },
  {
    name: "앞 답이 끝난 뒤 열린 자동 turn",
    finishedBefore: true,
    failures: 0,
  },
  {
    name: "다시 연결된 직후 조회가 한 번 실패",
    finishedBefore: false,
    failures: 1,
  },
]) {
  test(`대화 단위 SSE 가 끊긴 사이 시작한 답이 다시 연결된 뒤에도 돌면 끝날 때까지 중지를 보인다: ${name}`, async ({
    page,
  }) => {
    const conversationId = await createConversation(page, "시작 놓침 검사");
    let wakeSaved = false;
    await routeMessagesWithWake(page, conversationId, NOTICE, () => wakeSaved);
    let running = false;
    let failuresLeft = failures;
    await page.route(
      `**/api/chat/conversations/${conversationId}/running`,
      (route: Route) => {
        if (running && failuresLeft > 0) {
          failuresLeft -= 1;
          return route.fulfill({
            status: 503,
            json: { code: "SERVICE_UPDATING", message: "updating" },
          });
        }
        return route.fulfill({
          json: {
            running,
            executionId: running ? AUTO_EXECUTION_ID : null,
            startedAt: running ? new Date().toISOString() : null,
          },
        });
      },
    );
    const eventsReleased = Promise.withResolvers<void>();
    const earlier = { conversationId, executionId: AUTO_EXECUTION_ID + 1 };
    const requests = await routeEventsMissingStart(
      page,
      conversationId,
      finishedBefore
        ? [
            { type: "started", ...earlier },
            { type: "delta", text: "앞 답" },
            { type: "done", messageId: AUTO_ANSWER_ID + 10, ...earlier },
          ]
        : [],
      () => eventsReleased.promise,
    );

    await page.clock.install();
    await page.goto(`/chat/${conversationId}`);
    const answers = page.getByTestId("assistant-message");
    const stop = page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "중지" });
    await expect(answers.first().locator("time")).toHaveCount(1);
    await expect(stop).toHaveCount(0);
    // 처음 조회는 돌지 않는다고 답했다. 첫 연결이 닫힌 뒤에 시작한 답은 `started` 가 오지 않는다.
    running = true;
    eventsReleased.resolve();
    await advanceUntilReconnected(page, requests);
    if (failures > 0)
      await advanceClockUntil(
        page,
        OBSERVE_INTERVAL_MS,
        async () => (await stop.count()) === 1,
        "조회가 다시 닿은 뒤에도 중지가 보이지 않았다",
      );

    await expect(stop).toBeEnabled();

    running = false;
    wakeSaved = true;
    await advanceClockUntil(
      page,
      OBSERVE_INTERVAL_MS,
      async () => (await stop.count()) === 0,
      "답이 끝난 뒤에도 중지가 남았다",
    );
    await expect(answers).toHaveCount(2);
    await expect(answers.last()).toContainText(AUTO_ANSWER);
  });
}

test("자동 turn 을 받던 중 끊긴 뒤 도는지 묻지 못했어도, 이력을 읽는 사이 탭이 다시 보여 그 답이 도는 것을 알면 기다리는 표시와 중지를 지우지 않는다", async ({
  page,
}) => {
  const conversationId = await createConversation(page, "다시 보기 검사");
  // 다시 연결한 직후의 물음만 실패하고 그 뒤로는 돈다고 답한다.
  let phase: "before" | "failing" | "running" = "before";
  await page.route(
    `**/api/chat/conversations/${conversationId}/running`,
    (route: Route) => {
      if (phase === "failing") {
        phase = "running";
        return route.fulfill({
          status: 503,
          json: { code: "SERVICE_UPDATING", message: "updating" },
        });
      }
      const running = phase === "running";
      return route.fulfill({
        json: {
          running,
          executionId: running ? AUTO_EXECUTION_ID : null,
          startedAt: running ? new Date().toISOString() : null,
        },
      });
    },
  );
  // 다시 연결한 뒤의 첫 이력 읽기만 붙잡는다. 탭이 다시 보여 읽는 이력은 곧바로 온다.
  const historyReleased = Promise.withResolvers<void>();
  let reads = 0;
  let firstServed = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const first = phase === "running" && (reads += 1) === 1;
      if (first) await historyReleased.promise;
      const response = await route.fetch();
      await route.fulfill({ response });
      if (first) firstServed = true;
    },
  );
  const eventsReleased = Promise.withResolvers<void>();
  const requests = await routeEventsMissingStart(
    page,
    conversationId,
    [
      { type: "started", conversationId, executionId: AUTO_EXECUTION_ID },
      { type: "delta", text: AUTO_ANSWER },
    ],
    () => eventsReleased.promise,
  );

  await page.clock.install();
  await page.goto(`/chat/${conversationId}`);
  const stop = page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
  const waiting = page
    .getByLabel(/답을 준비하고 있어요/)
    .or(page.locator('[data-testid="activity-block"][data-mode="live"]'))
    .first();
  await expect(
    page.getByTestId("assistant-message").first().locator("time"),
  ).toHaveCount(1);
  eventsReleased.resolve();
  await expect(stop).toBeVisible();
  phase = "failing";
  await advanceUntilReconnected(page, requests);
  await expect.poll(() => reads).toBe(1);

  await page.evaluate(() =>
    document.dispatchEvent(new Event("visibilitychange")),
  );
  await expect.poll(() => reads).toBe(2);
  await expect(waiting).toBeVisible();
  historyReleased.resolve();
  await expect.poll(() => firstServed).toBe(true);
  // 붙잡았던 이력을 읽은 뒤의 정리가 끝나도록 다음 주기까지 지켜본다.
  await page.clock.runFor(OBSERVE_INTERVAL_MS);

  await expect(waiting).toBeVisible();
  await expect(stop).toBeVisible();
});

/** 저장된 메시지 끝에 Hermes 내장 위임 결과 알림 줄 하나와 보통 알림 줄 하나를 덧붙인다. */
async function routeMessagesWithNativeResult(
  page: Page,
  conversationId: string,
  notice: string,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      const createdAt = new Date().toISOString();
      const base = {
        senderName: null,
        executionId: null,
        hasChildren: false,
        switchedTo: null,
        replacesMessageId: null,
        createdAt,
        attachments: [],
        artifacts: [],
        activity: null,
        status: null,
      };
      turns.push(
        {
          ...base,
          id: SYSTEM_MESSAGE_ID,
          role: "SYSTEM",
          content: notice,
          nativeResult: { status: "SUCCEEDED" },
        },
        {
          ...base,
          id: AUTO_ANSWER_ID,
          role: "SYSTEM",
          content: NOTICE,
          nativeResult: null,
        },
      );
      await route.fulfill({ response, json: asPage(turns) });
    },
  );
}

test("내장 위임 결과 알림 줄은 대화 에이전트의 이름표와 저장된 글로 보이고 보통 알림 줄은 글만 보인다", async ({
  page,
}) => {
  const conversationId = await createConversation(
    page,
    "내장 위임 결과 줄 검사",
  );
  const notice = "하위 작업이 끝났어요 · 장보기 목록 정리";
  await routeMessagesWithNativeResult(page, conversationId, notice);
  await routeEvents(page, conversationId, []);

  await page.goto(`/chat/${conversationId}`);

  const line = page.getByTestId("native-result-line");
  await expect(line).toHaveCount(1);
  await expect(line).toHaveAttribute("data-status", "SUCCEEDED");
  await expect(line).toContainText(notice);
  // 이름표 자리는 대화 에이전트의 캐릭터다(agent-avatar spec REQ10, DECISION25).
  await expect(line.getByTestId("result-avatar")).toHaveCount(1);
  const plain = page.getByTestId("system-message").filter({ hasText: NOTICE });
  await expect(plain.getByTestId("result-avatar")).toHaveCount(0);
});

test("대화 단위 SSE 의 내장 위임 결과 알림 줄은 이력을 다시 읽기 전에도 상태와 이름표로 보인다", async ({
  page,
}) => {
  const conversationId = await createConversation(
    page,
    "내장 위임 결과 사건 검사",
  );
  const notice = "하위 작업을 하지 못했어요 · 메일 정리";
  let firstMessagesServed!: () => void;
  const messagesServed = new Promise<void>((resolve) => {
    firstMessagesServed = resolve;
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      await route.continue();
      firstMessagesServed();
    },
  );
  await routeEvents(
    page,
    conversationId,
    [
      {
        type: "system",
        conversationId,
        messageId: SYSTEM_MESSAGE_ID,
        text: notice,
        nativeResult: { status: "FAILED" },
      },
    ],
    async () => {
      await messagesServed;
    },
  );

  await page.goto(`/chat/${conversationId}`);

  const line = page.getByTestId("native-result-line");
  await expect(line).toHaveAttribute("data-status", "FAILED");
  await expect(line).toContainText(notice);
  // 열어 둔 대화에서 받은 실패 줄이라 대화 에이전트 캐릭터가 실패 동작을 한 번 한다(agent-avatar spec REQ10).
  await expect(line.getByTestId("result-avatar")).toHaveAttribute(
    "data-mood",
    "failed",
  );
  await expect(line.getByTestId("result-avatar")).toHaveAttribute(
    "data-motion",
    "once",
  );
});
