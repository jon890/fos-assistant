import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { TaskCard } from "../../src/lib/task-card.ts";
import { asPage } from "./message-pages.ts";
import { advanceClockUntil } from "./helpers.ts";
import type {
  Locator,
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 맡긴 일 카드와 결과 줄의 전문 에이전트 캐릭터를 본다(docs/features/chat/agent-avatar/spec.md 의 REQ8, REQ9, REQ10).
 *
 * <p>맡긴 일은 가짜 Hermes 가 만들지 않으므로 카드 응답, 이력, 대화 단위 SSE 를 대역한다. 대화와 첫 답은 실제로 저장한다.
 * 카드 응답을 다시 읽게 할 때는 화면이 앞으로 돌아온 사건(`visibilitychange`)을 보낸다. 휴대폰 폭은 스펙대로 360px 이다.
 */

/** 이모지를 고르지 않은 전문 에이전트다. 배지 없는 색 젤리다(assistant-presence spec DECISION5) */
/** 화면이 닫힌 대화 사건 연결을 다시 여는 시간이다. 화면의 `EVENTS_RECONNECT_MS` 와 같다. */
const EVENTS_RECONNECT_MS = 5_000;

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};
const SHOPPER = {
  code: "shopper",
  name: "쇼핑 담당",
  icon: "🛍️",
  color: "ROSE",
};
const RESULT_MESSAGE_ID = 92_000_001;
const NATIVE_MESSAGE_ID = 92_000_002;

type Turn = Record<string, unknown>;

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

/** 기본 비서(`browser`)와 새 대화를 만들어 질문 하나와 답 하나를 저장하고 대화 번호와 답의 실행 번호를 돌려준다. */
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
    startedAt: "2026-12-04T00:00:00Z",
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

/**
 * 대화 단위 SSE 를 대역한다. 연결마다 `batches` 의 다음 묶음을 그 묶음의 `ready` 가 풀린 뒤 보내고 닫는다. 묶음이 떨어지면 사건 없이 붙잡는다.
 * 화면은 닫힌 연결을 잠시 뒤 다시 연다.
 */
async function routeEvents(
  page: Page,
  conversationId: string,
  batches: { ready: Promise<void>; events: Record<string, unknown>[] }[],
) {
  let count = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      const batch = batches[count];
      count += 1;
      if (!batch) {
        await new Promise(() => {});
        return;
      }
      await batch.ready;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: batch.events
          .map((event) => `data: ${JSON.stringify(event)}\n\n`)
          .join(""),
      });
    },
  );
}

function gate(): { ready: Promise<void>; open: () => void } {
  let open = () => {};
  const ready = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { ready, open };
}

/** 카드 응답을 다시 읽게 한다. 화면이 앞으로 돌아온 것과 같다 */
async function reloadCards(page: Page) {
  await page.evaluate(() =>
    document.dispatchEvent(new Event("visibilitychange")),
  );
}

async function expectLook(jelly: Locator, mood: string, motion: string) {
  await expect(jelly).toHaveAttribute("data-mood", mood);
  await expect(jelly).toHaveAttribute("data-motion", motion);
}

async function animationOf(jelly: Locator, selector: string): Promise<string> {
  return jelly
    .locator(selector)
    .first()
    .evaluate((node) => getComputedStyle(node).animationName);
}

/**
 * 화면을 라이트와 다크로 찍어 `warm-` 사진으로 남긴다. CI 가 통과한 검사의 이 사진을 산출물로 올린다(warm-companion 설계 "스크린샷 기준").
 * 움직임은 멈춘 채 찍는다.
 */
async function shoot(page: Page, testInfo: TestInfo, name: string) {
  for (const theme of ["light", "dark"] as const) {
    await page.evaluate(
      (dark) => document.documentElement.classList.toggle("dark", dark),
      theme === "dark",
    );
    const path = testInfo.outputPath(
      `warm-agent-avatar-${name}-${testInfo.project.name}-${theme}.png`,
    );
    await page.screenshot({ path, animations: "disabled" });
    await testInfo.attach(`${name}-${theme}`, {
      path,
      contentType: "image/png",
    });
  }
  await page.evaluate(() => document.documentElement.classList.remove("dark"));
}

function activity(
  conversationId: string,
  executionId: number,
  toolName: string,
  phase: "started" | "completed",
) {
  return {
    type: "delegation_activity",
    conversationId,
    executionId,
    toolName,
    phase,
    delegation: {
      executionId,
      parentExecutionId: executionId - 1000,
      status: "RUNNING",
      agent: SHOPPING,
    },
  };
}

test.describe("움직임을 켠 브라우저", () => {
  test.use({ reducedMotion: "no-preference" });

  test("맡긴 일 카드의 캐릭터가 맡은 에이전트의 지금 일과 카드 상태를 따라 바뀌고, 끝나면 한 번 움직인 뒤 멈춘다 @both", async ({
    page,
  }, testInfo) => {
    const { conversationId, executionId } = await createConversation(
      page,
      `운동화 맡기기 ${Date.now()}`,
    );
    const taskId = executionId + 1000;
    // 넘기기 뒤 다시 맡긴 실행처럼 카드 번호와 다른 맡긴 실행도 카드가 본다(설계 DECISION11).
    const again = taskId + 5;
    let cards = [
      card(executionId, "RUNNING", { delegationIds: [taskId, again] }),
    ];
    await routeTasks(page, conversationId, () => cards);
    const started = gate();
    const completed = gate();
    await routeEvents(page, conversationId, [
      {
        ready: started.ready,
        events: [activity(conversationId, again, "browser_exec", "started")],
      },
      {
        ready: completed.ready,
        events: [
          activity(conversationId, again, "browser_exec", "started"),
          activity(conversationId, again, "web_search", "started"),
          activity(conversationId, again, "browser_exec", "completed"),
        ],
      },
    ]);
    // 닫힌 사건 연결을 다시 여는 5초는 가상 시계로 앞당긴다. 움직임 단언은 CSS 계산값이라 영향을 받지 않는다.
    await page.clock.install();
    await page.goto(`/chat/${conversationId}`);

    const inline = page.getByTestId("task-card");
    const jelly = inline.getByTestId("task-avatar");
    // 도는 도구를 모르면 생각 중이다. 이모지 없는 에이전트는 배지 없는 색 젤리다(assistant-presence spec DECISION5).
    await expectLook(jelly, "thinking", "loop");
    await expect(inline.getByTestId("agent-avatar-badge")).toHaveCount(0);
    await expect(inline.locator(".agent-avatar")).toHaveClass(/avatar-tint-/);

    started.open();
    await expectLook(jelly, "browser", "loop");
    await inline.scrollIntoViewIfNeeded();
    await shoot(page, testInfo, "task-card");
    completed.open();
    // 다시 붙은 연결에서 브라우저 도구가 끝나고 검색만 돌면 도구 사용이다. 끝난 도구의 모습은 남지 않는다(스펙 DECISION23).
    // 화면은 닫힌 연결을 5초 뒤 다시 열므로 그만큼 시계를 앞당기며 본다.
    await advanceClockUntil(
      page,
      EVENTS_RECONNECT_MS,
      async () => (await jelly.getAttribute("data-mood")) === "tool",
      "다시 연 사건 연결 뒤 도구 사용 모습",
    );

    cards = [card(executionId, "NEEDS_ACTION")];
    await reloadCards(page);
    await expectLook(jelly, "waiting", "loop");

    cards = [
      card(executionId, "SUCCEEDED", { resultExecutionId: executionId }),
    ];
    await reloadCards(page);
    await expectLook(jelly, "done", "once");
    expect(await animationOf(jelly, ".jelly-jig")).toBe("jelly-hop");

    // 새로 고치면 처음부터 멈춘 표정이다(스펙 DECISION17).
    await page.reload();
    await expectLook(
      page.getByTestId("task-card").getByTestId("task-avatar"),
      "done",
      "still",
    );
    expect(
      await animationOf(page.getByTestId("task-avatar"), ".jelly-jig"),
    ).toBe("none");
  });

  test("실패한 카드는 실패 동작을 한 번 하고, 그만둔 카드는 멈춘 기본 모습이다", async ({
    page,
  }) => {
    const { conversationId, executionId } = await createConversation(
      page,
      `운동화 실패 ${Date.now()}`,
    );
    let cards = [
      card(executionId, "RUNNING"),
      card(executionId, "STOPPED", { taskId: executionId + 2000 }),
    ];
    await routeTasks(page, conversationId, () => cards);
    await page.goto(`/chat/${conversationId}`);

    const avatars = page.getByTestId("task-card").getByTestId("task-avatar");
    await expect(avatars).toHaveCount(2);
    await expectLook(avatars.nth(1), "idle", "still");

    cards = [
      card(executionId, "FAILED"),
      card(executionId, "STOPPED", { taskId: executionId + 2000 }),
    ];
    await reloadCards(page);
    await expectLook(avatars.nth(0), "failed", "once");
    expect(await animationOf(avatars.nth(0), ".jelly-jig")).toBe("jelly-slump");
    await expectLook(avatars.nth(1), "idle", "still");
  });

  test("열어 둔 대화에서 받은 결과 줄은 한 번 움직이고, 새로 고치면 처음부터 멈춘 표정이다", async ({
    page,
  }, testInfo) => {
    const { conversationId, executionId } = await createConversation(
      page,
      `결과 줄 ${Date.now()}`,
    );
    await routeTasks(page, conversationId, () => []);
    const arrived = gate();
    const result = {
      executionId: executionId + 3000,
      parentExecutionId: executionId,
      status: "SUCCEEDED",
      agent: SHOPPER,
    };
    await routeEvents(page, conversationId, [
      {
        ready: arrived.ready,
        events: [
          {
            type: "system",
            conversationId,
            messageId: RESULT_MESSAGE_ID,
            text: "쇼핑 담당 에이전트의 결과가 도착했어요",
            deliveredResults: [result],
          },
          {
            type: "system",
            conversationId,
            messageId: NATIVE_MESSAGE_ID,
            text: "도우미가 멈췄어요",
            nativeResult: { status: "FAILED" },
          },
        ],
      },
    ]);
    await page.goto(`/chat/${conversationId}`);
    arrived.open();

    const arrival = page
      .getByTestId("result-arrival")
      .getByTestId("result-avatar");
    await expectLook(arrival, "done", "once");
    await expect(
      page.getByTestId("result-arrival").getByTestId("agent-avatar-badge"),
    ).toHaveText("🛍️");
    // 이름 없는 하위 실행의 줄은 대화 에이전트(기본 비서)의 캐릭터라 배지가 없다(스펙 DECISION25).
    const native = page.getByTestId("native-result-line");
    await expectLook(native.getByTestId("result-avatar"), "failed", "once");
    await expect(native.getByTestId("agent-avatar-badge")).toHaveCount(0);
    await shoot(page, testInfo, "result-lines");

    // 새로 고친 뒤 이력에서 읽은 같은 줄은 멈춘 표정이다.
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await routeTasks(page, conversationId, () => []);
    await page.route(
      `**/api/chat/conversations/${conversationId}/messages/page*`,
      async (route: Route) => {
        const response = await route.fetch();
        const turns = (await response.json()).messages as Turn[];
        const base = {
          senderName: null,
          executionId: null,
          createdAt: new Date().toISOString(),
          attachments: [],
          artifacts: [],
          activity: null,
          status: null,
          delegations: [],
        };
        await route.fulfill({
          response,
          json: asPage([
            ...turns,
            {
              ...base,
              id: RESULT_MESSAGE_ID,
              role: "SYSTEM",
              content: "쇼핑 담당 에이전트의 결과가 도착했어요",
              deliveredResults: [result],
            },
            {
              ...base,
              id: NATIVE_MESSAGE_ID,
              role: "SYSTEM",
              content: "도우미가 멈췄어요",
              deliveredResults: [],
              nativeResult: { status: "FAILED" },
            },
          ]),
        });
      },
    );
    await page.reload();
    await expectLook(
      page.getByTestId("result-arrival").getByTestId("result-avatar"),
      "done",
      "still",
    );
    await expectLook(
      page.getByTestId("native-result-line").getByTestId("result-avatar"),
      "failed",
      "still",
    );
  });
});

test("움직임 줄이기에서는 카드 캐릭터가 멈춘 그림이고 그림과 배지가 읽기 프로그램에 숨는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createConversation(
    page,
    `운동화 멈춤 ${Date.now()}`,
  );
  await routeTasks(page, conversationId, () => [
    card(executionId, "NEEDS_ACTION"),
  ]);
  await page.goto(`/chat/${conversationId}`);

  const jelly = page.getByTestId("task-card").getByTestId("task-avatar");
  await expectLook(jelly, "waiting", "loop");
  const names = await jelly.evaluate((svg) =>
    [svg, ...svg.querySelectorAll("*")]
      .map((node) => getComputedStyle(node).animationName)
      .filter((name) => name !== "none"),
  );
  expect(names).toEqual([]);
  await expect(jelly.locator(".jelly-prop-waiting")).toBeVisible();
  // 그림과 배지를 감싼 상자가 읽기 프로그램에 숨는다. 카드 머리 줄의 글이 에이전트 이름과 상태를 말한다.
  await expect(
    page.getByTestId("task-card").locator(".agent-avatar"),
  ).toHaveAttribute("aria-hidden", "true");
});
