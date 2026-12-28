import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { asPage, messagePages } from "./message-pages.ts";
import { advanceClockUntil } from "./helpers.ts";

/**
 * 로그인을 마친 뒤 이어 간 답을 앞 답에 붙여 그리는지 본다(multi-task-card 스펙 REQ10, 설계 「비서의 먼저 로그인(PR4)」).
 *
 * <p>서버가 이어 가는 turn 을 열고 `continuesMessageId` 를 적는 것은 backend 의 `ConnectorHandoffEndpointTest` 가 본다.
 * 여기서는 그 모양의 줄을 이력 응답 끝에 더해 화면이 내 메시지 없이 같은 답 아래에 붙여 그리는 것만 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };

async function signInAsNewPerson(page: Page, testInfo: TestInfo) {
  const profile = `contans${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "이어짐 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: profile,
    },
  });
  expect(
    added.ok(),
    `사람을 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  await setSession(page.context(), person);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
}

/** 이력에 저장된 앞 답이다. 화면은 답을 저장하기 전에도 그리므로, 화면에 보인 것만으로는 이력에 있다고 볼 수 없다. */
async function savedAnswer(page: Page, roomId: string) {
  let answer: Record<string, unknown> | undefined;
  await expect
    .poll(
      async () => {
        const history = await page.request.get(
          `/api/chat/conversations/${roomId}/messages/page`,
        );
        const turns = (await history.json()).messages as Record<
          string,
          unknown
        >[];
        answer = turns.findLast((turn) => turn.role === "ASSISTANT");
        return answer?.id;
      },
      { message: "앞 답이 이력에 저장되지 않았다" },
    )
    .toBeTruthy();
  return answer!;
}

test("로그인 뒤 이어 간 답은 내 메시지 없이 앞 답 바로 아래에 머리 줄 없이 붙는다 @both", async ({
  page,
}, testInfo) => {
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("주문 목록 정리해 줘");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await savedAnswer(page, roomId);

  await page.route(messagePages(roomId), async (route: Route) => {
    const response = await route.fetch();
    const turns = (await response.json()).messages as Record<string, unknown>[];
    const answer = turns.findLast((turn) => turn.role === "ASSISTANT")!;
    await route.fulfill({
      response,
      json: asPage([
        ...turns,
        {
          ...answer,
          id: 9_000_000_040,
          content: "로그인을 마쳐서 이어서 정리했어요",
          replacesMessageId: null,
          continuesMessageId: answer.id,
        },
      ]),
    });
  });
  await page.reload();

  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  const [first, continued] = [answers.nth(0), answers.nth(1)];
  await expect(continued).toContainText("로그인을 마쳐서 이어서 정리했어요");
  await expect(continued).toHaveAttribute("data-continued", "");
  await expect(first).not.toHaveAttribute("data-continued", "");
  // 내 메시지는 처음 보낸 하나뿐이고, 이어진 답에는 이름표와 이름, 보낸 시각 줄이 없다
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  await expect(continued.getByTestId("answer-agent-name")).toHaveCount(0);
  await expect(continued.locator("time")).toHaveCount(0);

  // 앞 답 바로 아래에 붙는다. 보통 답 사이 간격(1.5rem)보다 좁다
  const above = await first.boundingBox();
  const below = await continued.boundingBox();
  expect(above && below).toBeTruthy();
  const gap = below!.y - (above!.y + above!.height);
  expect(gap).toBeGreaterThanOrEqual(0);
  expect(gap).toBeLessThan(16);
  // 좁은 화면에서도 가로로 넘치지 않는다
  const width = page.viewportSize()!.width;
  expect(below!.x + below!.width).toBeLessThanOrEqual(width);
});

/** 화면이 대화 단위 SSE 를 다시 열기까지 기다리는 시간이다. 화면의 `EVENTS_RECONNECT_MS` 와 같다. */
const EVENTS_RECONNECT_MS = 5_000;
const CONTINUED_ID = 9_000_000_041;
const CONTINUED_EXECUTION_ID = 9_000_000_042;
const CONTINUED_TEXT = "로그인을 마쳐서 이어서 정리하는 중이에요";

function eventStream(events: Record<string, unknown>[]): string {
  return events.map((event) => `data: ${JSON.stringify(event)}\n\n`).join("");
}

/**
 * 사건 스트림 연결마다 한 묶음씩 준다. 응답이 닫히면 화면은 다시 연결하며 도는 turn 을 묻고, 돌지 않는다는 답을 받으면
 * 그 turn 을 정리하고 이력을 다시 읽는다. 그래서 단계마다 연결 하나를 쓰고, 다음 연결은 시험이 앞 단계의 모양을 본 뒤에 푼다.
 */
test("이어 가는 turn 은 기다리는 동안과 흐르는 동안에도 앞 답에 붙고 저장된 뒤에도 자리가 움직이지 않는다 @both", async ({
  page,
}, testInfo) => {
  test.setTimeout(90_000);
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("주문 목록 정리해 줘");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  const answer = await savedAnswer(page, roomId);

  const started = {
    type: "started",
    conversationId: roomId,
    executionId: CONTINUED_EXECUTION_ID,
    continuesMessageId: answer.id,
  };
  const batches = [
    [started],
    [started, { type: "delta", text: CONTINUED_TEXT }],
    [],
  ];
  const releases = batches.map(() => Promise.withResolvers<void>());
  let continuedSaved = false;
  let requests = 0;
  await page.route(
    `**/api/chat/conversations/${roomId}/running`,
    (route: Route) =>
      route.fulfill({
        json: { running: false, executionId: null, startedAt: null },
      }),
  );
  await page.route(
    `**/api/chat/conversations/${roomId}/events`,
    async (route: Route) => {
      const at = requests++;
      if (at >= batches.length) return new Promise(() => {});
      await releases[at].promise;
      // 마지막 연결은 사건 없이 열린다. 화면이 끝난 turn 을 정리하며 이력을 다시 읽어 저장된 답을 받는다
      if (at === batches.length - 1) continuedSaved = true;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: eventStream(batches[at]),
      });
    },
  );
  await page.route(messagePages(roomId), async (route: Route) => {
    const response = await route.fetch();
    const turns = (await response.json()).messages as Record<string, unknown>[];
    const saved = continuedSaved
      ? [
          {
            ...answer,
            id: CONTINUED_ID,
            executionId: CONTINUED_EXECUTION_ID,
            content: CONTINUED_TEXT,
            replacesMessageId: null,
            continuesMessageId: answer.id,
          },
        ]
      : [];
    await route.fulfill({ response, json: asPage([...turns, ...saved]) });
  });
  // 사건 스트림을 다시 여는 5초 주기는 가상 시계로 앞당긴다. 단계마다 모양을 본 뒤에 다음 연결을 푸는 순서는 그대로다.
  await page.clock.install();
  await page.reload();
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(1);
  const first = answers.nth(0);

  // 답이 오기 전의 기다림 줄도 이름표와 이름 없이 앞 답 바로 아래에 붙는다
  releases[0].resolve();
  const waiting = page.getByTestId("pending-assistant");
  await expect(waiting).toHaveAttribute("data-continued", "");
  await expect(waiting.getByTestId("answer-agent-name")).toHaveCount(0);

  // 흐르는 답도 처음부터 붙은 모양이다
  releases[1].resolve();
  const streaming = page.locator("[data-live-answer]");
  await advanceClockUntil(
    page,
    EVENTS_RECONNECT_MS,
    async () =>
      (await streaming.allTextContents()).some((text) =>
        text.includes(CONTINUED_TEXT),
      ),
    "다시 연 사건 스트림의 흐르는 답",
  );
  await expect(streaming).toHaveAttribute("data-continued", "");
  await expect(streaming.getByTestId("answer-agent-name")).toHaveCount(0);
  await expect(page.getByTestId("user-message")).toHaveCount(1);
  const above = (await first.boundingBox())!;
  const during = (await streaming.boundingBox())!;
  const gap = during.y - (above.y + above.height);
  expect(gap).toBeGreaterThanOrEqual(0);
  expect(gap).toBeLessThan(16);

  // 저장된 답으로 바뀌어도 머리 줄이 생기거나 자리가 당겨지지 않는다
  releases[2].resolve();
  const settled = page.locator(`[data-message-id="${CONTINUED_ID}"]`);
  await advanceClockUntil(
    page,
    EVENTS_RECONNECT_MS,
    async () => (await settled.count()) === 1,
    "다시 연 사건 스트림 뒤 저장된 답",
  );
  await expect(settled).toHaveAttribute("data-continued", "");
  await expect(settled.locator("time")).toHaveCount(0);
  await expect(page.locator("[data-live-answer]")).toHaveCount(0);
  await expect(answers).toHaveCount(2);
  const after = (await settled.boundingBox())!;
  expect(Math.abs(after.y - during.y)).toBeLessThan(2);
  expect(after.x + after.width).toBeLessThanOrEqual(page.viewportSize()!.width);
});
