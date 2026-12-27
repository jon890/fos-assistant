import {
  CONVERSATION_URL,
  conversationIdOf,
  expect,
  test,
  waitForStreamedContentAfterLoad,
  type FakeHermesControl,
} from "./fixtures.ts";
import type {
  BrowserContext,
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { openStart, advanceClockUntil } from "./helpers.ts";

/**
 * 두 창과 실제 실행이 걸린 흐름만 본다. 언제 다시 묻고 몇 번 만에 그만두는지, 끊긴 뒤 무엇으로 끝내는지는
 * `web/test/node/running-turn.test.ts` 가 서버 없이 본다.
 */

/** 보는 창이 도는 turn 을 다시 묻는 주기다. 화면의 값과 같아야 한다. */
const OBSERVE_INTERVAL_MS = 3_000;

/** 실패시킨 조회가 돌려주는 문구다. 화면 어디에도 나오지 않아야 한다. */
const FAILED_RUNNING_MESSAGE = "도는 turn 을 묻지 못한 응답";

/** 보낸 창에서 답을 붙잡아 두고 보낸다. 붙잡힌 turn 의 대화 식별자를 돌려준다. */
async function startHeldTurn(
  page: Page,
  hermes: FakeHermesControl,
  text: string,
): Promise<string> {
  await hermes.holdNextRun();
  await openStart(page);
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
  await hermes.waitForHeldRun();
  await expect(page).toHaveURL(CONVERSATION_URL);
  return conversationIdOf(page.url());
}

/** 같은 사용자로 둘째 창을 열어 그 대화를 연다. */
async function openOtherWindow(
  context: BrowserContext,
  conversationId: string,
): Promise<Page> {
  const other = await context.newPage();
  waitForStreamedContentAfterLoad(other);
  await other.goto(`/chat/${conversationId}`);
  return other;
}

/** 붙잡은 run 을 풀고 보낸 창의 turn 이 끝날 때까지 기다린다. 다음 검사가 붙잡힌 run 에 걸리지 않게 한다. */
async function releaseAndSettle(page: Page, hermes: FakeHermesControl) {
  await hermes.releaseHeldRun();
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
}

function composer(page: Page) {
  return page.getByTestId("composer-shell");
}

function stopButton(page: Page) {
  return composer(page).getByRole("button", { name: "중지" });
}

/** 붙잡힌 run 이 이미 사건을 남겼으면 작업 과정이, 아니면 기다리는 점이 보인다. 어느 쪽이든 기다리는 표시다. */
function waitingMark(page: Page) {
  return page
    .getByLabel(/답을 준비하고 있어요/)
    .or(page.locator('[data-testid="activity-block"][data-mode="live"]'))
    .first();
}

/** 실제 응답이 그려질 때까지 관찰 주기를 진행한다. */
async function advanceUntilObserved(page: Page, target: Locator) {
  await advanceClockUntil(
    page,
    OBSERVE_INTERVAL_MS,
    () => target.isVisible(),
    "관찰 주기가 지나도 기다리던 화면이 나타나지 않는다",
  );
}

/** 메시지 열과 안내 상자가 같은 가로 위치와 너비인지 확인한다. */
async function expectAlignedWithMessageColumn(page: Page, element: Locator) {
  const messageColumn = page
    .getByTestId("message-scroll")
    .locator(":scope > div")
    .first();
  await expect(messageColumn).toBeVisible();

  const [messageColumnBox, elementBox] = await Promise.all([
    messageColumn.boundingBox(),
    element.boundingBox(),
  ]);
  if (!messageColumnBox || !elementBox)
    throw new Error("메시지 열 또는 안내 상자의 위치를 읽지 못했다.");

  expect(
    Math.abs(messageColumnBox.x - elementBox.x),
    "안내 상자의 왼쪽 끝이 메시지 열과 다르다",
  ).toBeLessThan(1);
  expect(
    Math.abs(messageColumnBox.width - elementBox.width),
    "안내 상자의 너비가 메시지 열과 다르다",
  ).toBeLessThan(1);
}

/** 끊김 문구의 앞부분이다. 넘어간 창에는 나오지 않아야 한다. */
const INTERRUPTED_MESSAGE = "응답 연결이 끊겼어요";

/**
 * 그 창의 `/api/chat/stream` 응답을 시험이 끊을 수 있게 감싼다. `cutChatStream()` 을 부르면 화면은 읽던 스트림이
 * 깨지고, 받아 오던 연결은 취소된다.
 *
 * <p>`route.fetch()` 는 붙잡은 실행이 끝날 때까지 응답 전체를 기다리므로 흘러오는 중에 끊을 수 없다. 그래서
 * 화면의 fetch 를 감싸 흘러오는 본문을 그대로 넘기다가 그 자리에서 끊는다. 시험만 이 감싸기를 넣고 운영
 * 코드에는 아무 문도 두지 않는다.
 */
async function makeChatStreamCuttable(page: Page) {
  await page.addInitScript(() => {
    const original = window.fetch.bind(window);
    const cuts: Array<() => void> = [];
    (window as unknown as { cutChatStream(): boolean }).cutChatStream = () => {
      const pending = cuts.splice(0);
      for (const cut of pending) cut();
      return pending.length > 0;
    };
    window.fetch = async (input, init) => {
      const response = await original(input, init);
      const url =
        typeof input === "string"
          ? input
          : input instanceof URL
            ? input.href
            : input.url;
      if (
        new URL(url, location.href).pathname !== "/api/chat/stream" ||
        !response.body
      )
        return response;
      const reader = response.body.getReader();
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          cuts.push(() => {
            controller.error(new TypeError("시험이 끊은 연결"));
            void reader.cancel().catch(() => {});
          });
        },
        async pull(controller) {
          try {
            const { value, done } = await reader.read();
            if (done) controller.close();
            else controller.enqueue(value);
          } catch (reason) {
            // 끊은 뒤 끝난 읽기다. 이미 깨진 스트림이면 error() 는 아무 일도 하지 않는다.
            controller.error(reason);
          }
        },
      });
      return new Response(body, {
        status: response.status,
        statusText: response.statusText,
        headers: response.headers,
      });
    };
  });
}

async function cutChatStream(page: Page) {
  // Hermes 가 실행을 받은 뒤에도 브라우저에는 아직 스트림이 열리지 않았을 수 있다.
  await expect
    .poll(
      () =>
        page.evaluate(() =>
          (window as unknown as { cutChatStream(): boolean }).cutChatStream(),
        ),
      { message: "끊을 대화 스트림이 열리지 않았다" },
    )
    .toBe(true);
}

/** 도는 turn 이 없다는 응답이다. */
const NOT_RUNNING = { running: false, executionId: null, startedAt: null };

/** 푼 run 이 끝나기를 기다리는 한계다. 붙잡힌 turn 을 기다리는 다른 검사와 같다. */
const FINISH_TIMEOUT_MS = 30_000;

/** 푼 run 이 끝났는지 되묻는 사이의 간격이다. */
const FINISH_CHECK_INTERVAL_MS = 200;

/** 그 대화에 도는 turn 이 있는지 Control Plane 에 실제로 묻는다. 화면에 건 route 를 거치지 않는다. */
async function isRunning(page: Page, conversationId: string): Promise<boolean> {
  const response = await page.request.get(
    `/api/chat/conversations/${conversationId}/running`,
  );
  expect(
    response.ok(),
    `도는 turn 조회가 실패했다: ${response.status()}`,
  ).toBeTruthy();
  return ((await response.json()) as { running: boolean }).running;
}

test("다른 창과 새로 고친 창은 답하는 동안 기다리는 표시를 보이고 끝나면 답을 읽는다", async ({
  context,
  page,
  hermes,
}) => {
  await page.clock.install();
  const conversationId = await startHeldTurn(page, hermes, "다른 창 보기 검사");
  try {
    const other = await openOtherWindow(context, conversationId);
    await test.step("다른 창은 기다리는 표시와 중지를 보이고 입력창을 잠그지 않는다", async () => {
      await expect(waitingMark(other)).toBeVisible();
      await expect(stopButton(other)).toBeEnabled({ timeout: 10_000 });
      // 다른 창이 보낸 turn 을 볼 때는 안내 줄을 보이지 않는다(사용자 결정 2026-12-03).
      await expect(other.getByTestId("observing-notice")).toHaveCount(0);
      // 보는 창의 입력창도 잠기지 않는다. 보내기는 중지 옆에 그대로 있다.
      await expect(
        composer(other).getByRole("button", { name: "보내기" }),
      ).toBeVisible();
    });

    await test.step("보낸 창을 새로 고쳐도 기다리는 표시를 보인다", async () => {
      await page.reload();
      await expect(waitingMark(page)).toBeVisible();
      // 새로 고친 창은 자기가 보낸 turn 인지 몰라 다른 창과 같이 안내 줄 없이 기다린다.
      await expect(page.getByTestId("observing-notice")).toHaveCount(0);
      await expect(page.getByTestId("no-answer")).toHaveCount(0);
      await expect(page.getByTestId("turn-error")).toHaveCount(0);
    });

    await hermes.releaseHeldRun();
    for (const watching of [other, page])
      await test.step(`${watching === other ? "다른 창" : "새로 고친 창"}은 끝난 답을 읽는다`, async () => {
        await advanceUntilObserved(
          watching,
          watching.getByTestId("assistant-message"),
        );
        await expect(watching.getByTestId("assistant-message")).toHaveCount(1, {
          timeout: 30_000,
        });
        await expect(watching.getByTestId("observing-notice")).toHaveCount(0);
        await expect(watching.getByTestId("no-answer")).toHaveCount(0);
        await expect(stopButton(watching)).toHaveCount(0);
      });
  } finally {
    await releaseAndSettle(page, hermes);
  }
});

test("다른 창에서 중지를 못 하면 메시지 열에 맞춰 알리고 다시 중지하면 두 창 모두 중지된 답을 본다", async ({
  context,
  page,
  hermes,
}) => {
  await page.clock.install();
  const conversationId = await startHeldTurn(page, hermes, "다른 창 중지 검사");
  try {
    await expect(page.getByTestId("assistant-message")).toContainText(
      "화면에서만",
      { timeout: 30_000 },
    );
    const other = await openOtherWindow(context, conversationId);
    const stopPath = "**/api/chat/executions/*/stop";
    await expect(stopButton(other)).toBeEnabled({ timeout: 10_000 });

    await test.step("중지하지 못하면 오류 안내가 메시지 열에 맞는다", async () => {
      await other.route(stopPath, (route) =>
        route.fulfill({
          status: 503,
          json: { code: "HERMES_UNAVAILABLE", message: "중지하지 못했다" },
        }),
      );
      await stopButton(other).click();
      const errorNotice = other.locator(
        '[data-slot="notice"][data-variant="error"]',
      );
      await expect(errorNotice).toBeVisible();
      await expect(other.getByTestId("observing-notice")).toHaveCount(0);
      await expectAlignedWithMessageColumn(other, errorNotice);
      await other.unroute(stopPath);
    });

    await test.step("다시 중지하면 두 창이 중지된 답을 본다", async () => {
      await expect(stopButton(other)).toBeEnabled();
      await stopButton(other).click();
      await advanceUntilObserved(other, other.getByTestId("stopped-mark"));
      await expect(page.getByTestId("stopped-mark")).toBeVisible({
        timeout: 30_000,
      });
      await expect(other.getByTestId("observing-notice")).toHaveCount(0);
    });
  } finally {
    await releaseAndSettle(page, hermes);
  }
});

test("도는 turn 조회가 이어 실패하면 오류 없이 기다리는 표시를 거두고, 그사이 보낸 글이 거절돼도 조회가 닿으면 중지를 다시 보인다", async ({
  context,
  page,
  hermes,
}) => {
  await page.clock.install();
  const conversationId = await startHeldTurn(
    page,
    hermes,
    "다른 창 이어 실패 검사",
  );
  try {
    const other = await openOtherWindow(context, conversationId);
    const stop = stopButton(other);
    const input = composer(other).getByRole("textbox", { name: "메시지" });
    await expect(stop).toBeEnabled({ timeout: 10_000 });
    const runningPath = `**/api/chat/conversations/${conversationId}/running`;

    await test.step("세 번 이어 실패하면 오류 없이 기다리는 표시를 거둔다", async () => {
      let failedRequests = 0;
      await other.route(runningPath, async (route) => {
        await route.fulfill({
          status: 503,
          json: { code: "HERMES_UNAVAILABLE", message: FAILED_RUNNING_MESSAGE },
        });
        failedRequests += 1;
      });
      for (const failures of [1, 2, 3]) {
        await advanceClockUntil(
          other,
          OBSERVE_INTERVAL_MS,
          () => failedRequests === failures,
          `도는 turn 조회의 ${failures}번째 실패 응답을 받지 못했다`,
        );
      }
      await expect(stop).toHaveCount(0);
      expect(
        failedRequests,
        "조회가 세 번 실패한 뒤에도 조회를 이어 갔다",
      ).toBe(3);
      await expect(
        other.getByText("연결할 수 없어요. 잠시 뒤 다시 시도해 주세요."),
      ).toHaveCount(0);
      await expect(other.getByText(FAILED_RUNNING_MESSAGE)).toHaveCount(0);
      await expect(other.getByTestId("turn-error")).toHaveCount(0);
    });

    await test.step("다시 묻는 사이에 보낸 글이 거절되면 글을 되돌리고 도는 답의 중지를 다시 보인다", async () => {
      // 보낸 요청을 붙잡아 둔 채 다시 묻는 주기를 여러 번 지나게 한다.
      const held = Promise.withResolvers<void>();
      await other.route("**/api/chat/stream", async (route) => {
        await held.promise;
        await route.fulfill({
          // 5xx 는 서버가 받았을 수도 있다고 보므로 확실한 거절인 4xx 로 답한다.
          status: 400,
          json: { code: "INVALID_REQUEST", message: "거절된 보내기" },
        });
      });
      const sent = other.waitForRequest("**/api/chat/stream");
      await input.fill("거절될 글");
      await composer(other).getByRole("button", { name: "보내기" }).click();
      await sent;
      // 대화 단위 SSE 는 끊기지 않았다. 조회만 다시 닿는다.
      await other.unroute(runningPath);
      for (let step = 0; step < 3; step += 1)
        await other.clock.runFor(OBSERVE_INTERVAL_MS);
      held.resolve();
      await expect(input).toHaveValue("거절될 글");
      await advanceClockUntil(
        other,
        OBSERVE_INTERVAL_MS,
        async () => (await stop.count()) === 1 && (await stop.isEnabled()),
        "보낸 글이 거절된 뒤 도는 답의 중지가 보이지 않았다",
      );
    });

    await test.step("답이 끝나면 중지를 거두고 저장된 답을 보인다", async () => {
      await releaseAndSettle(page, hermes);
      await advanceClockUntil(
        other,
        OBSERVE_INTERVAL_MS,
        async () => (await stop.count()) === 0,
        "답이 끝난 뒤에도 중지가 남았다",
      );
      await expect(
        other.getByTestId("assistant-message").last().locator("time"),
      ).toHaveCount(1);
    });
  } finally {
    await hermes.releaseHeldRun();
  }
});

test("보낸 창의 스트림이 끊겨도 turn 이 돌면 기다리는 표시로 바뀌고 끝나면 저장된 것만 남는다", async ({
  page,
  hermes,
}) => {
  await page.clock.install();
  await makeChatStreamCuttable(page);
  const text = "스트림 끊김 넘어가기 검사";
  await startHeldTurn(page, hermes, text);
  try {
    await cutChatStream(page);
    const notice = page.getByTestId("observing-notice");
    await expect(notice).toBeVisible();
    await expect(notice).toContainText("답을 기다리고 있어요");
    await expect(notice).not.toContainText("다른 창");
    await expectAlignedWithMessageColumn(page, notice);
    await expect(waitingMark(page)).toBeVisible();
    await expect(page.getByText(INTERRUPTED_MESSAGE)).toHaveCount(0);
    await expect(page.getByTestId("turn-error")).toHaveCount(0);
    await expect(page.getByTestId("user-message")).toHaveCount(1);

    await hermes.releaseHeldRun();
    await advanceUntilObserved(page, page.getByTestId("assistant-message"));
    await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
      timeout: 30_000,
    });
    await expect(notice).toHaveCount(0);
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    await expect(page.getByTestId("user-message").first()).toContainText(text);
    await expect(page.getByText(INTERRUPTED_MESSAGE)).toHaveCount(0);
    await expect(
      composer(page).getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
  } finally {
    await releaseAndSettle(page, hermes);
  }
});

/**
 * 그 대화의 도는 turn 조회를 처음 `failures` 번은 연결 실패로 끊는다. 배포로 웹 서버가 다시 뜨는 동안과 같다.
 * 그 뒤의 조회는 `after` 가 맡고, 없으면 실제 Control Plane 으로 보낸다. 받은 조회 수를 돌려준다.
 */
async function failRunningAtFirst(
  page: Page,
  conversationId: string,
  failures: number,
  after?: (route: Route) => Promise<void>,
): Promise<() => number> {
  let requests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/running`,
    async (route) => {
      requests += 1;
      if (requests <= failures) await route.abort("connectionfailed");
      else if (after) await after(route);
      else await route.continue();
    },
  );
  return () => requests;
}

test("스트림이 끊긴 뒤 상태 조회와 이력 읽기가 한동안 실패해도 서버 turn 이 성공하면 오류 없이 저장된 답을 보인다", async ({
  page,
  hermes,
}) => {
  await page.clock.install();
  await makeChatStreamCuttable(page);
  const conversationId = await startHeldTurn(
    page,
    hermes,
    "스트림 끊김 뒤 웹 서버 재시작 검사",
  );
  try {
    // 닿은 조회에는 붙잡은 run 을 풀고 실제로 끝난 뒤의 응답을 넘긴다.
    const requests = await failRunningAtFirst(
      page,
      conversationId,
      3,
      async (route) => {
        await hermes.releaseHeldRun();
        const deadline = Date.now() + FINISH_TIMEOUT_MS;
        while (Date.now() < deadline) {
          const response = await route.fetch();
          if (!((await response.json()) as { running: boolean }).running)
            return route.fulfill({ response });
          // route handler 안이라 expect.poll 로 기다릴 수 없다. 되묻는 사이만 짧게 쉰다.
          await new Promise((done) =>
            setTimeout(done, FINISH_CHECK_INTERVAL_MS),
          );
        }
        // 끝내 끝나지 않았다. 조회를 실패시켜 아래 단언이 답이 없다는 것으로 분명히 실패하게 한다.
        await route.abort();
      },
    );
    let pageReads = 0;
    await page.route(
      (url) =>
        url.pathname ===
        `/api/chat/conversations/${conversationId}/messages/page`,
      async (route) => {
        pageReads += 1;
        if (pageReads <= 2)
          await route.fulfill({
            status: 503,
            json: { code: "SERVICE_UPDATING", message: "업데이트 중" },
          });
        else await route.continue();
      },
    );
    await cutChatStream(page);
    await test.step("상태 조회가 닿지 않는 동안에는 실패로 보이지 않고 기다린다", async () => {
      for (const asked of [1, 2, 3]) {
        await advanceClockUntil(
          page,
          OBSERVE_INTERVAL_MS,
          () => requests() >= asked,
          `끊긴 뒤 ${asked}번째 상태 조회를 보내지 않았다`,
        );
        await expect(page.getByText(INTERRUPTED_MESSAGE)).toHaveCount(0);
        await expect(page.getByTestId("turn-error")).toHaveCount(0);
      }
    });
    await test.step("이력 읽기가 재기동 중 오류면 다시 읽어 저장된 답을 보인다", async () => {
      // 끊긴 뒤 받던 답 조각도 답 줄로 보이므로, 이력을 다시 읽어 보내기가 끝날 때까지 기다린다.
      await advanceClockUntil(
        page,
        OBSERVE_INTERVAL_MS,
        () => pageReads >= 3,
        "재기동 중 오류 뒤에 이력을 다시 읽지 않았다",
      );
      await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
      await expect(page.getByTestId("assistant-message")).toHaveCount(1);
      await expect(page.getByTestId("user-message")).toHaveCount(1);
      await expect(page.getByTestId("observing-notice")).toHaveCount(0);
      await expect(page.getByText(INTERRUPTED_MESSAGE)).toHaveCount(0);
      await expect(page.getByTestId("turn-error")).toHaveCount(0);
    });
  } finally {
    await releaseAndSettle(page, hermes);
  }
});

test("스트림이 끊기고 상태 조회가 닿은 뒤 서버 turn 도 답 없이 끝났을 때만 끊김 문구를 보인다", async ({
  page,
  hermes,
}) => {
  await page.clock.install();
  await makeChatStreamCuttable(page);
  const conversationId = await startHeldTurn(
    page,
    hermes,
    "스트림 끊김 뒤 서버 실패 검사",
  );
  try {
    const requests = await failRunningAtFirst(
      page,
      conversationId,
      2,
      (route) =>
        route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify(NOT_RUNNING),
        }),
    );
    await cutChatStream(page);
    await advanceClockUntil(
      page,
      OBSERVE_INTERVAL_MS,
      () => requests() >= 2,
      "끊긴 뒤 두 번째 상태 조회를 보내지 않았다",
    );
    await expect(page.getByTestId("turn-error")).toHaveCount(0);
    await advanceClockUntil(
      page,
      OBSERVE_INTERVAL_MS,
      () => page.getByTestId("turn-error").isVisible(),
      "서버 turn 이 답 없이 끝났는데 끊김 문구가 나오지 않았다",
    );
    await expect(page.getByTestId("turn-error")).toContainText(
      INTERRUPTED_MESSAGE,
    );
    expect(requests(), "돌지 않는다는 답을 받은 뒤에도 다시 물었다").toBe(3);
    await expect(page.getByTestId("observing-notice")).toHaveCount(0);
    await expect(page.getByTestId("assistant-message")).toHaveCount(0);
    await expect(page.getByTestId("user-message")).toHaveCount(1);
    await expect(stopButton(page)).toHaveCount(0);
  } finally {
    await releaseAndSettle(page, hermes);
  }
});

test("스트림이 끊긴 뒤 대화가 지워졌으면 대화를 찾을 수 없다는 화면으로 간다", async ({
  page,
  hermes,
}) => {
  await makeChatStreamCuttable(page);
  const conversationId = await startHeldTurn(
    page,
    hermes,
    "스트림 끊김 대화 지움 검사",
  );
  const runningPath = `**/api/chat/conversations/${conversationId}/running`;
  try {
    await page.route(runningPath, (route) =>
      route.fulfill({
        status: 404,
        contentType: "application/json",
        body: JSON.stringify({
          code: "CONVERSATION_NOT_FOUND",
          message: "대화가 없다",
        }),
      }),
    );
    await cutChatStream(page);
    await expect(page.getByTestId("conversation-not-found")).toBeVisible();
    await expect(page.getByText(INTERRUPTED_MESSAGE)).toHaveCount(0);
  } finally {
    // 대화를 찾을 수 없다는 화면에는 보내기 단추가 없어 화면으로 끝을 볼 수 없다. 실제 조회로 turn 이 끝난 것을 본다.
    await hermes.releaseHeldRun();
    await page.unroute(runningPath);
    await expect
      .poll(() => isRunning(page, conversationId), {
        timeout: FINISH_TIMEOUT_MS,
      })
      .toBe(false);
  }
});
