import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { advanceClockUntil } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

/**
 * 오래 열어 둔 대화 화면이 새로 고치지 않아도 서버에 저장된 답을 보이고, 풀린 오류 글을 지우는지 본다.
 * 대화 단위 SSE 와 보내기 스트림은 끝나지 않는 연결이라 화면의 fetch 를 감싸 시험이 사건을 넣고 닫는다.
 */

/** 화면이 대화 단위 SSE 를 다시 열기까지 기다리는 시간이다. 화면의 값과 같아야 한다. */
const EVENTS_RECONNECT_MS = 5_000;
/** 이만큼 조용한 스트림을 끊긴 것으로 본다. 화면의 값과 같아야 한다. */
const STREAM_SILENT_MS = 60_000;
/** 이력을 읽고 이보다 늦게 처음 붙은 SSE 는 그사이를 맞춘다. 화면의 값과 같아야 한다. */
const FIRST_EVENTS_GAP_MS = 3_000;
/** 보는 창이 도는 turn 을 다시 묻는 주기다. 화면의 값과 같아야 한다. */
const OBSERVE_INTERVAL_MS = 3_000;

const LATE_ANSWER = "뒤늦게 저장된 답이에요.";
const FAILED_TEXT = "실패한 turn 의 오류 글";
const EXECUTION_ID = 90_100_001;

type StreamWindow = {
  /** 연 대화 단위 SSE 의 수다 */
  eventsOpened(): number;
  /** 가장 최근 스트림에 사건을 넣는다 */
  pushEvent(kind: "events" | "send", event: unknown): void;
  /** 가장 최근 스트림을 끝낸다 */
  closeStream(kind: "events" | "send"): void;
};

/** 대화 단위 SSE 와 보내기 응답을 시험이 다루는 스트림으로 바꾼다. `eventsStatus` 를 주면 첫 SSE 는 그 상태로 거절한다. */
async function controlStreams(
  page: Page,
  {
    eventsStatus,
    send = false,
  }: { eventsStatus?: number; send?: boolean } = {},
) {
  await page.addInitScript(
    ({ eventsStatus, send }) => {
      const original = window.fetch.bind(window);
      type Controller = ReadableStreamDefaultController<Uint8Array>;
      const latest: Record<string, Controller | undefined> = {};
      let opened = 0;
      const open = (kind: string, signal?: AbortSignal | null) =>
        new Response(
          new ReadableStream<Uint8Array>({
            start(controller) {
              latest[kind] = controller;
              signal?.addEventListener("abort", () =>
                controller.error(new DOMException("끊음", "AbortError")),
              );
            },
          }),
          { headers: { "Content-Type": "text/event-stream" } },
        );
      Object.assign(window, {
        eventsOpened: () => opened,
        pushEvent: (kind: string, event: unknown) =>
          latest[kind]!.enqueue(
            new TextEncoder().encode(`data: ${JSON.stringify(event)}\n\n`),
          ),
        closeStream: (kind: string) => latest[kind]!.close(),
      });
      window.fetch = async (input, init) => {
        const { pathname } = new URL(
          input instanceof Request ? input.url : input,
          location.href,
        );
        if (/^\/api\/chat\/conversations\/[^/]+\/events$/.test(pathname)) {
          opened += 1;
          if (eventsStatus !== undefined && opened === 1)
            return new Response("{}", { status: eventsStatus });
          return open("events", init?.signal);
        }
        if (send && pathname === "/api/chat/stream") return open("send");
        return original(input, init);
      };
    },
    { eventsStatus, send },
  );
  return {
    opened: () =>
      page.evaluate(() => (window as unknown as StreamWindow).eventsOpened()),
    push: (kind: "events" | "send", event: Record<string, unknown>) =>
      page.evaluate(
        ([kind, event]) =>
          (window as unknown as StreamWindow).pushEvent(kind, event),
        [kind, event] as const,
      ),
    close: (kind: "events" | "send") =>
      page.evaluate(
        (kind) => (window as unknown as StreamWindow).closeStream(kind),
        kind,
      ),
  };
}

/** 저장된 줄의 빈 칸이다. */
const EMPTY_ROW = {
  senderName: null,
  executionId: null,
  hasChildren: false,
  switchedTo: null,
  replacesMessageId: null,
  attachments: [],
  artifacts: [],
  activity: null,
  status: null,
};

/** 질문과 답 하나가 저장된 대화를 만들고, 이력과 도는 turn 조회를 시험이 바꾸는 상태로 답한다. */
async function openableConversation(page: Page) {
  const created = await page.request.post("/api/chat", {
    data: { text: `멈춘 화면 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok(), "대화를 만든 응답").toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  const server = {
    conversationId,
    question: null as string | null,
    answered: false,
    running: false,
    /** 이력 조회를 이만큼 503 으로 실패시킨다 */
    historyFailures: 0,
    historyReads: 0,
    runningReads: 0,
  };
  const api = `**/api/chat/conversations/${conversationId}`;
  await page.route(`${api}/running`, (route: Route) => {
    server.runningReads += 1;
    return route.fulfill({
      json: {
        running: server.running,
        executionId: server.running ? EXECUTION_ID : null,
        startedAt: server.running ? new Date().toISOString() : null,
      },
    });
  });
  await page.route(`${api}/messages/page*`, async (route: Route) => {
    if (server.historyFailures > 0) {
      server.historyFailures -= 1;
      await route.fulfill({
        status: 503,
        json: { code: "SERVICE_UPDATING", message: "updating" },
      });
      return;
    }
    // 읽기를 받은 때의 저장 상태로 답한다.
    const { question, answered } = server;
    const response = await route.fetch();
    const turns = (await response.json()).messages as Record<string, unknown>[];
    const createdAt = new Date().toISOString();
    if (question !== null)
      turns.push({
        ...EMPTY_ROW,
        id: 90_100_010,
        role: "USER",
        content: question,
        createdAt,
      });
    if (answered)
      turns.push({
        ...EMPTY_ROW,
        id: 90_100_011,
        role: "ASSISTANT",
        content: LATE_ANSWER,
        executionId: EXECUTION_ID,
        status: "SUCCEEDED",
        createdAt,
      });
    await route.fulfill({ response, json: asPage(turns) });
    server.historyReads += 1;
  });
  return server;
}

/** 탭이 뒤에 있다가 다시 보인 것을 알린다. */
async function showTab(page: Page) {
  await page.evaluate(() =>
    document.dispatchEvent(new Event("visibilitychange")),
  );
}

async function open(page: Page, conversationId: string) {
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
}

async function expectLateAnswer(page: Page) {
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  await expect(answers.last()).toContainText(LATE_ANSWER);
}

const stopButton = (page: Page) =>
  page.getByTestId("composer-shell").getByRole("button", { name: "중지" });

/** 넓은 폭과 휴대폰 폭을 오간다. 오류 글이 사라진 것이 폭과 상관없는지 본다. */
async function resizeAcross(page: Page, check: () => Promise<void>) {
  for (const width of [390, 1280]) {
    await page.setViewportSize({ width, height: 844 });
    await check();
  }
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("사건을 놓친 답을 탭이 다시 보일 때 한 번 물어 보이고 되풀이해 묻지 않는다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page);
  await page.clock.install();
  await open(page, server.conversationId);
  await expect.poll(streams.opened).toBe(1);

  server.answered = true;
  const before = server.runningReads;
  await showTab(page);
  await expectLateAnswer(page);
  await page.clock.runFor(OBSERVE_INTERVAL_MS * 5);
  expect(server.runningReads - before, "되풀이해 물었다").toBe(1);
  expect(await streams.opened(), "살아 있는 연결을 다시 열었다").toBe(1);
});

test("탭이 뒤에 있는 동안 시작한 답은 다시 보일 때부터 중지를 보이고 끝나면 답을 보인다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  await controlStreams(page);
  await page.clock.install();
  await open(page, server.conversationId);
  await expect(stopButton(page)).toHaveCount(0);

  server.running = true;
  await showTab(page);
  await expect(stopButton(page)).toBeEnabled();

  server.running = false;
  server.answered = true;
  await advanceClockUntil(
    page,
    OBSERVE_INTERVAL_MS,
    async () => (await stopButton(page).count()) === 0,
    "답이 끝난 뒤에도 중지가 남았다",
  );
  await expectLateAnswer(page);
});

test("끝났다는 신호 없이 조용해진 대화 단위 SSE 는 다시 열어 놓친 답을 보인다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page);
  await page.clock.install();
  await open(page, server.conversationId);
  await expect.poll(streams.opened).toBe(1);

  server.answered = true;
  await page.clock.fastForward(STREAM_SILENT_MS);
  await advanceClockUntil(
    page,
    EVENTS_RECONNECT_MS,
    async () => (await streams.opened()) === 2,
    "조용한 연결을 다시 열지 않았다",
  );
  await expectLateAnswer(page);
});

test("거절돼 닫힌 대화 단위 SSE 는 탭이 다시 보일 때 다시 열어 놓친 답을 보인다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page, { eventsStatus: 404 });
  await page.clock.install();
  await open(page, server.conversationId);
  await page.clock.runFor(EVENTS_RECONNECT_MS * 2);
  expect(await streams.opened(), "4xx 뒤에 되풀이해 열었다").toBe(1);

  server.answered = true;
  await showTab(page);
  await expect.poll(streams.opened).toBe(2);
  await expectLateAnswer(page);
});

test("이력을 읽고 한참 뒤에야 대화 단위 SSE 가 처음 붙으면 그사이 저장된 답을 보인다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const release = Promise.withResolvers<void>();
  let requests = 0;
  await page.route(
    `**/api/chat/conversations/${server.conversationId}/events`,
    async (route) => {
      requests += 1;
      if (requests > 1) return new Promise<void>(() => {});
      await release.promise;
      await route.fulfill({
        status: 200,
        headers: { "Content-Type": "text/event-stream; charset=utf-8" },
        body: ": connected\n\n",
      });
    },
  );
  await page.clock.install();
  await open(page, server.conversationId);

  server.answered = true;
  await page.clock.fastForward(FIRST_EVENTS_GAP_MS + 1_000);
  release.resolve();
  await expectLateAnswer(page);
  expect(requests, "다시 연결한 뒤에야 보였다").toBe(1);
});

test("답이 끝난 사건 뒤 이력 읽기가 한동안 실패해도 다시 읽어 답을 보인다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page);
  await page.clock.install();
  await open(page, server.conversationId);
  await expect.poll(streams.opened).toBe(1);

  // 기동 정리가 저장한 답은 `started` 없이 `done` 만 온다.
  server.answered = true;
  server.historyFailures = 2;
  await streams.push("events", {
    type: "done",
    conversationId: server.conversationId,
    messageId: 90_100_011,
    executionId: EXECUTION_ID,
  });
  await expect.poll(() => server.historyFailures).toBe(1);
  await advanceClockUntil(
    page,
    OBSERVE_INTERVAL_MS,
    async () => (await page.getByTestId("assistant-message").count()) === 2,
    "이력을 다시 읽지 않았다",
  );
  await expectLateAnswer(page);
  const reads = server.historyReads;
  await page.clock.runFor(OBSERVE_INTERVAL_MS * 5);
  expect(server.historyReads, "답을 보인 뒤에도 되풀이해 읽었다").toBe(reads);
});

test("보낸 답의 스트림이 신호 없이 조용해지면 도는지 물어 저장된 답을 보이고 입력창을 푼다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page, { send: true });
  await page.clock.install();
  await open(page, server.conversationId);
  const question = "조용해진 스트림 질문";
  await page.getByRole("textbox", { name: "메시지" }).fill(question);
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(stopButton(page)).toBeVisible();
  await streams.push("send", {
    type: "started",
    conversationId: server.conversationId,
    executionId: EXECUTION_ID,
  });
  await expect(stopButton(page)).toBeEnabled();

  server.question = question;
  server.answered = true;
  await page.clock.fastForward(STREAM_SILENT_MS);
  await expectLateAnswer(page);
  await expect(stopButton(page)).toHaveCount(0);
  await expect(page.getByTestId("turn-error")).toHaveCount(0);
});

test("질문의 오류 글은 끝까지 실패하면 남고 그 질문이 이어지면 폭을 바꿔도 다시 보이지 않는다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page, { send: true });
  await page.clock.install();
  await open(page, server.conversationId);
  const turnError = page.getByTestId("turn-error");
  const question = "실패했다 이어지는 질문";
  await page.getByRole("textbox", { name: "메시지" }).fill(question);
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(stopButton(page)).toBeVisible();
  server.question = question;
  await streams.push("send", {
    type: "started",
    conversationId: server.conversationId,
    executionId: EXECUTION_ID,
  });
  await streams.push("send", { type: "error", message: FAILED_TEXT });
  await streams.close("send");
  await expect(turnError).toBeVisible();
  const retry = page.getByRole("button", { name: "다시 시도" });

  await test.step("이력을 다시 읽어도 답이 없으면 오류 글과 다시 시도가 남는다", async () => {
    const reads = server.historyReads;
    await showTab(page);
    await expect.poll(() => server.historyReads).toBeGreaterThan(reads);
    await resizeAcross(page, async () => {
      await expect(turnError).toBeVisible();
      await expect(retry).toBeVisible();
    });
  });

  await test.step("서버에서 이어 돌면 보기 시작할 때 지운다", async () => {
    server.running = true;
    await showTab(page);
    await expect(stopButton(page)).toBeEnabled();
    await expect(turnError).toHaveCount(0);
  });

  await test.step("답이 끝난 뒤 폭을 오가도 오류 글이 없다", async () => {
    server.running = false;
    server.answered = true;
    await advanceClockUntil(
      page,
      OBSERVE_INTERVAL_MS,
      async () => (await stopButton(page).count()) === 0,
      "답이 끝난 뒤에도 중지가 남았다",
    );
    await expectLateAnswer(page);
    await resizeAcross(page, async () => {
      await expect(turnError).toHaveCount(0);
      await expect(retry).toHaveCount(0);
    });
  });
});

test("오류를 알린 뒤 도는 것을 보지 못하고 답만 저장돼 있어도 오류 글을 지운다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page);
  await open(page, server.conversationId);
  await expect.poll(streams.opened).toBe(1);
  await streams.push("events", {
    type: "started",
    conversationId: server.conversationId,
    executionId: EXECUTION_ID,
  });
  await expect(stopButton(page)).toBeVisible();
  await streams.push("events", { type: "error", message: FAILED_TEXT });
  const turnError = page.getByTestId("turn-error");
  await expect(stopButton(page)).toHaveCount(0);
  await expect(turnError).toBeVisible();

  server.answered = true;
  await showTab(page);
  await expectLateAnswer(page);
  await resizeAcross(page, async () => {
    await expect(turnError).toHaveCount(0);
  });
});

test("대기 메시지를 보내지 못한 오류 글은 그 메시지의 답이 시작하면 지운다", async ({
  page,
}) => {
  const server = await openableConversation(page);
  const streams = await controlStreams(page);
  await page.route(
    `**/api/chat/conversations/${server.conversationId}/pending`,
    (route) =>
      route.fulfill({
        json: {
          held: false,
          items: [
            {
              id: 90_100_101,
              text: "보내지 못한 대기 글",
              createdAt: new Date().toISOString(),
            },
          ],
        },
      }),
  );
  await open(page, server.conversationId);
  await expect(page.getByTestId("queued-bubble")).toHaveCount(1);
  await expect.poll(streams.opened).toBe(1);
  await streams.push("events", { type: "error", message: FAILED_TEXT });
  const notice = page.getByText(FAILED_TEXT);
  await expect(notice).toBeVisible();

  await streams.push("events", {
    type: "started",
    conversationId: server.conversationId,
    executionId: EXECUTION_ID,
  });
  await expect(stopButton(page)).toBeVisible();
  await resizeAcross(page, async () => {
    await expect(notice).toHaveCount(0);
  });
});
