import { expect, test } from "./fixtures.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";
import { resumeByServer } from "./server-resume.ts";
import { HANDOFF_PRESS_AGAIN } from "../../src/lib/handoff.ts";

/**
 * 답 안 요청 카드와 상태 줄을 본다(docs/features/connectors/chat-service-connection/spec.md 의 REQ9, REQ10, REQ11 과 DECISION97 부터 DECISION99).
 *
 * <p>저장된 답의 작업 과정에 브라우저 도구를 넣고, 카드 탭과 그림 응답, 열린 넘기기를 route 로 바꿔 상태를 만든다. 그림 요청은 횟수만 센다.
 */

const TAB = "TAB123";
const FRAME = Buffer.from(
  "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AKp//2Q==",
  "base64",
);

/** 16x10 PNG 다. 카드가 그림 자리를 브라우저 화면 비율(여기서는 16:10)로 잡는지 본다. */
const WIDE_FRAME = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAABAAAAAKCAIAAAAy3EnLAAAAFElEQVR4nGMwTptJEmIY1TA0NQAA1RS/QZn22rUAAAAASUVORK5CYII=",
  "base64",
);

type Turn = Record<string, unknown>;

async function createAnswer(page: Page, text: string, conversationId?: string) {
  const created = await page.request.post("/api/chat", {
    data: conversationId
      ? { conversationId, text }
      : { text, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return (await created.json()) as {
    conversationId: string;
    executionId: number;
  };
}

/** 저장된 답 가운데 `browsing` 의 실행 번호인 답(`"all"` 이면 모든 답)에 브라우저 도구를 쓴 작업 과정을 넣는다. */
async function routeBrowsingAnswers(
  page: Page,
  conversationId: string,
  browsing: number[] | "all",
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Turn[];
      await route.fulfill({
        response,
        json: asPage(
          turns.map((turn) =>
            turn.role === "ASSISTANT" &&
            (browsing === "all" ||
              browsing.includes(turn.executionId as number))
              ? {
                  ...turn,
                  activity: {
                    toolCount: 3,
                    subagentCount: 0,
                    durationMs: 1000,
                    uses: [
                      {
                        kind: "TOOL",
                        toolName: "mcp__fos__browser_page_act",
                        site: "saved.example.com",
                      },
                      {
                        kind: "TOOL",
                        toolName: "mcp__fos__browser_page_act",
                        site: "saved.example.com",
                      },
                      {
                        kind: "TOOL",
                        toolName: "mcp__fos__browser_page_read",
                        site: "saved.example.com",
                      },
                    ],
                  },
                }
              : turn,
          ),
        ),
      });
    },
  );
}

async function routeCard(
  page: Page,
  conversationId: string,
  frame: { body: Buffer; contentType: string } = {
    body: FRAME,
    contentType: "image/jpeg",
  },
) {
  const frames: number[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-card`,
    (route) =>
      route.fulfill({
        json: { site: "news.example.com", live: true, changed: false },
      }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-frame`,
    (route) => {
      frames.push(Number(route.request().url().split("/").at(-2)));
      return route.fulfill({
        status: 200,
        contentType: frame.contentType,
        headers: { "Cache-Control": "no-store" },
        body: frame.body,
      });
    },
  );
  return frames;
}

/** 그 답이 띄운 열린 넘기기(로그인 밖) 하나를 돌려준다. `open()` 이 거짓이면 빈 목록이다. */
async function routeHandoff(
  page: Page,
  conversationId: string,
  executionId: number,
  open: () => boolean = () => true,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: !open()
          ? []
          : [
              {
                handoffId: "0190f5b4-0000-7000-8000-0000000000ac",
                connectorId: "naver-shopping",
                connectorTitle: "네이버 쇼핑",
                need: "UNEXPECTED_PAGE",
                tab: TAB,
                createdAt: "2026-11-10T00:00:00Z",
                originExecutionId: executionId,
              },
            ],
      }),
  );
}

/** 답이 끝난 뒤 승인한 화면 조작이 도는 중이라고 답한다. 카드가 일하는 중으로 열려 있게 한다. */
async function routeRunningAction(
  page: Page,
  conversationId: string,
  executionId: number,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0190f5b4-0000-7000-8000-0000000000ad",
            connectorId: "browser",
            toolName: "browser_page_act",
            title: "화면 조작",
            risk: "WRITE",
            status: "EXECUTING",
            argsJson: "{}",
            resultText: null,
            errorCode: null,
            createdAt: "2026-12-07T00:00:00Z",
            expiresAt: "2026-12-08T00:00:00Z",
            grantAllowed: false,
            hiddenArgs: false,
            rootExecutionId: executionId,
          },
        ],
      }),
  );
}

test("끝난 답을 다시 열면 요청 카드가 없고 그림을 부르지 않으며, 앞 답의 열린 넘기기는 그 답의 요청 카드 자리에 보이고 상태 줄에는 보이지 않는다 @both", async ({
  page,
}) => {
  const first = await createAnswer(page, "뉴스 사이트 읽어 줘");
  const second = await createAnswer(page, "고마워", first.conversationId);
  await routeBrowsingAnswers(page, first.conversationId, [first.executionId]);
  const frames = await routeCard(page, first.conversationId);

  await page.goto(`/chat/${first.conversationId}`);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(2);
  // 브라우저를 쓴 답도 끝났으면 "끝났어요" 와 사이트 이름 한 줄을 남기지 않는다(DECISION99).
  await expect(answers.first().getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("browser-card")).toHaveCount(0);
  await expect(answers.first()).not.toContainText("saved.example.com");
  await expect(page.getByTestId("status-line")).toHaveCount(0);
  expect(frames).toEqual([]);
  expect(second.executionId).not.toBe(first.executionId);

  await test.step("앞 답에 열린 넘기기가 있으면 그 답의 요청 카드 자리에 보인다", async () => {
    await routeHandoff(page, first.conversationId, first.executionId);
    await page.reload();
    const answer = page.getByTestId("assistant-message").first();
    const card = answer.getByTestId("request-card");
    await expect(card.getByTestId("handoff-card")).toBeVisible();
    await expect(answer.getByTestId("browser-card")).toHaveCount(0);
    await expect(page.getByTestId("status-line")).toHaveCount(0);
  });
});

test("마지막 답의 로그인 카드가 열려 있으면 요청 카드 자리에 로그인 카드만 보이고, 상태 줄은 「로그인을 기다리는 중」 이고 누르면 그 카드로 간다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 확인해 줘",
  );
  await routeBrowsingAnswers(page, conversationId, [executionId]);
  const frames = await routeCard(page, conversationId);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            handoffId: "0190f5b4-0000-7000-8000-0000000000ab",
            connectorId: "naver-shopping",
            connectorTitle: "네이버 쇼핑",
            need: "LOGIN",
            tab: TAB,
            createdAt: "2026-11-10T00:00:00Z",
            originExecutionId: executionId,
          },
        ],
      }),
  );

  await page.goto(`/chat/${conversationId}`);
  const answer = page.getByTestId("assistant-message").last();
  const card = answer.getByTestId("request-card");
  await expect(card).toHaveCount(1);
  // 로그인 카드가 그림 대신 그 자리에 보이고 브라우저 그림 카드가 나란히 뜨지 않는다(DECISION98).
  await expect(card.getByTestId("login-card")).toHaveAttribute(
    "data-card-frame",
    "",
  );
  await expect(answer.getByTestId("browser-card")).toHaveCount(0);
  expect(frames).toEqual([]);

  const status =
    testInfo.project.name === "mobile"
      ? page.getByRole("banner").getByTestId("status-line")
      : page.getByTestId("header-presence").getByTestId("status-line");
  await expect(status).toHaveText("로그인을 기다리는 중");
  // 상태 줄은 이름 아래 한 줄을 쓰고 얼굴과 이름은 남는다(assistant-presence spec DECISION10).
  // 검사 사용자의 기본 비서는 「브라우저 비서」 로 지은 이름이다.
  if (testInfo.project.name === "mobile") {
    await expect(page.getByTestId("top-bar-title")).toHaveText("브라우저 비서");
    await expect(
      page.getByRole("banner").getByTestId("assistant-face"),
    ).toBeVisible();
  } else {
    await expect(page.getByTestId("header-assistant-name")).toHaveText(
      "브라우저 비서",
    );
    await expect(page.getByTestId("header-assistant-face")).toBeVisible();
  }
  await status.click();
  await expect(card).toBeInViewport();
});

/** 처음 본 요청 카드의 실행 번호와 접기 시작을 기록한다. 접는 움직임은 짧아 끝난 뒤 읽지 않고 시작을 기록한다(test/browser/README.md 의 「독립성과 대기」). */
async function watchRequestCards(page: Page) {
  await page.addInitScript(() => {
    const seen = window as unknown as {
      requestCards?: string[];
      requestCardClosing?: boolean;
    };
    seen.requestCards = [];
    new MutationObserver(() => {
      for (const card of document.querySelectorAll<HTMLElement>(
        "[data-request-card]",
      )) {
        const id = card.dataset.requestCard ?? "";
        if (!seen.requestCards?.includes(id)) seen.requestCards?.push(id);
        if (card.dataset.closing === "true") seen.requestCardClosing = true;
      }
    }).observe(document, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ["data-closing"],
    });
  });
  return () =>
    page.evaluate(() => {
      const seen = window as unknown as {
        requestCards?: string[];
        requestCardClosing?: boolean;
      };
      return {
        cards: seen.requestCards ?? [],
        closing: seen.requestCardClosing === true,
      };
    });
}

test("넘기기를 마치면 이어 간 답은 카드를 새로 만들지 않고, 처음 요청 카드가 이어 간 답까지 끝난 뒤 접히며 사라진다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 확인해 줘",
  );
  // 이어 간 답도 브라우저를 쓴 답으로 만든다. 묶이지 않으면 그 답 아래에 카드가 따로 생기거나 처음 카드가 기다림을 마칠 때까지 남는다.
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  let open = true;
  await routeHandoff(page, conversationId, executionId, () => open);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs/*/close`,
    async (route) => {
      open = false;
      await resumeByServer(
        page,
        conversationId,
        "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
        executionId,
      );
      return route.fulfill({ json: { result: "RESUMED" } });
    },
  );
  const watched = await watchRequestCards(page);

  await page.goto(`/chat/${conversationId}`);
  const answers = page.getByTestId("assistant-message");
  await expect(answers).toHaveCount(1);
  await answers
    .first()
    .getByTestId("request-card")
    .getByRole("button", { name: "다 했어요" })
    .click();
  // 「다 했어요」 뒤에 서버가 이어 간 실행이 답한다(DECISION97).
  await expect(answers).toHaveCount(2);
  await expect(page.getByTestId("request-card")).toHaveCount(0);
  const seen = await watched();
  expect(seen.cards).toEqual([String(executionId)]);
  expect(seen.closing).toBe(true);
  await expect(answers.last().getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("browser-card")).toHaveCount(0);
  await expect(page.locator("main")).not.toContainText("끝났어요");
});

test("이어 가지 못한 넘기기를 다시 눌러 이어 간 답이 끝나면, 요청 카드가 일하는 중으로 남지 않고 사라진다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 확인해 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId);
  let open = true;
  let closes = 0;
  await routeHandoff(page, conversationId, executionId, () => open);
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs/*/close`,
    async (route) => {
      closes += 1;
      if (closes === 2) {
        open = false;
        await resumeByServer(
          page,
          conversationId,
          "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
          executionId,
        );
      }
      return route.fulfill({ json: { result: "RESUMED" } });
    },
  );
  let refuse = () => {};
  const refused = new Promise<void>((resolve) => {
    refuse = resolve;
  });
  let streams = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route) => {
      streams += 1;
      if (streams > 1) return route.continue();
      await refused;
      return route.fulfill({
        status: 200,
        contentType: "text/event-stream",
        body: `data: ${JSON.stringify({ type: "system", messageId: executionId + 1_000_000, text: HANDOFF_PRESS_AGAIN })}\n\n`,
      });
    },
  );

  await page.goto(`/chat/${conversationId}`);
  const answers = page.getByTestId("assistant-message");
  const done = answers
    .first()
    .getByTestId("request-card")
    .getByRole("button", { name: "다 했어요" });
  await done.click();
  await expect(done).toHaveCount(0);
  refuse();
  await done.click();
  // 대역이 끊은 실시간 연결을 화면이 5초 뒤 다시 붙인 다음에 이어 간 답이 보인다
  await expect(answers).toHaveCount(2, { timeout: 15_000 });
  // 앞 시도의 기록이 남으면 뒤 기록이 이어 간 답을 못 찾아 30초 동안 일하는 중으로 보인다
  await expect(page.getByTestId("request-card")).toHaveCount(0);
});

test("맡긴 일의 로그인 카드는 그 일 카드 안에 보이고 맡긴 답 아래에 요청 카드를 따로 두지 않는다 @both", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "쇼핑 담당에게 맡겨 줘",
  );
  const handoffId = "0190f5b4-0000-7000-8000-0000000000ad";
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: [
          {
            handoffId,
            connectorId: "naver-shopping",
            connectorTitle: "네이버 쇼핑",
            need: "LOGIN",
            tab: TAB,
            createdAt: "2026-11-10T00:00:00Z",
            originExecutionId: executionId,
          },
        ],
      }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/tasks`,
    (route) =>
      route.fulfill({
        json: {
          cards: [
            taskCardFixture({
              taskId: executionId + 1000,
              answerExecutionId: executionId,
              state: "NEEDS_ACTION",
              agent: {
                code: "shopping",
                name: "쇼핑 담당",
                icon: null,
                color: null,
              },
              startedAt: "2026-11-29T00:00:00Z",
              handoffIds: [handoffId],
            }),
          ],
          recheckAt: null,
        },
      }),
  );

  await page.goto(`/chat/${conversationId}`);
  const task = page.getByTestId("task-card");
  await expect(task.getByTestId("login-card")).toHaveCount(1);
  // 일 카드가 그 요청의 카드라 맡긴 답 아래에 요청 카드와 로그인 카드가 따로 뜨지 않는다(DECISION100).
  await expect(page.getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("login-card")).toHaveCount(1);
});

test("비서가 브라우저를 쓰는 동안 카드의 그림은 카드 폭을 꽉 채워 화면 비율대로 보이고 눌러도 화면을 열지 않으며, 화면이 다른 작업으로 바뀌면 그림 대신 알린다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId, {
    body: WIDE_FRAME,
    contentType: "image/png",
  });
  let changed = false;
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-card`,
    (route) =>
      route.fulfill({
        // 다른 작업이 쓰는 화면도 살아 있다. 바뀌었다는 것만으로 열지 못해야 한다.
        json: { site: "news.example.com", live: true, changed },
      }),
  );
  await routeRunningAction(page, conversationId, executionId);

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-image")).toBeVisible();
  const frame = card.getByTestId("browser-card-frame");
  // 그림을 받은 뒤 그림 비율(16:10)로 높이가 바뀌기를 기다린다.
  await expect
    .poll(async () => {
      const box = await frame.boundingBox();
      return box ? Math.round((box.width / box.height) * 100) / 100 : 0;
    })
    .toBeCloseTo(1.6, 1);
  const [frameBox, cardBox] = await Promise.all([
    frame.boundingBox(),
    card.boundingBox(),
  ]);
  // 카드 안쪽 여백(양쪽 12px)과 테두리만 빼고 폭을 꽉 채운다.
  expect(cardBox!.width - frameBox!.width).toBeLessThanOrEqual(28);

  // 비서가 쓰는 동안에도 그림은 보기만 하고 눌러도 원격 화면을 열지 않는다
  await frame.click();
  await expect(page.getByTestId("screen-bar")).toHaveCount(0);

  await test.step("그 답이 본 화면이 다른 작업으로 바뀌면 그림 대신 알리고 원격 화면을 열지 않는다", async () => {
    await expect(card.getByTestId("browser-card-changed")).toHaveCount(0);

    // 카드는 2초마다 상태를 다시 읽는다. 다음 읽기부터 화면이 바뀌었다고 답한다.
    changed = true;
    await page.clock.runFor(2_000);
    await expect(card.getByTestId("browser-card-changed")).toHaveText(
      "화면이 다른 작업으로 바뀌었어요",
      { timeout: 10_000 },
    );
    await expect(card.getByTestId("browser-card-image")).toHaveCount(0);
    // 화면은 비서가 입력을 부탁한 카드에서만 연다
    await frame.click();
    await expect(page.getByTestId("screen-bar")).toHaveCount(0);
  });
});
