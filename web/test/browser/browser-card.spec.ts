import { expect, test } from "./fixtures.ts";
import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";
import { FRAME as SCREEN_FRAME, fakeScreen } from "./fake-screen.ts";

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
        json: asPage(turns.map((turn) =>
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
        )),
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
        json: { tabId: TAB, site: "news.example.com", live: true },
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
        json: !open() ? [] : [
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

test("끝난 답을 다시 열면 요청 카드가 없고 그림을 부르지 않는다", async ({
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
});

test("마지막 답의 로그인 카드가 열려 있으면 요청 카드 자리에 로그인 카드만 보이고, 상태 줄은 「로그인을 기다리는 중」 이고 누르면 그 카드로 간다", async ({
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
    await expect(page.getByRole("banner").getByTestId("assistant-face")).toBeVisible();
  } else {
    await expect(page.getByTestId("header-assistant-name")).toHaveText("브라우저 비서");
    await expect(page.getByTestId("header-assistant-face")).toBeVisible();
  }
  await status.click();
  await expect(card).toBeInViewport();
});

test("앞 답의 열린 넘기기는 그 답의 요청 카드 자리에 보이고 상태 줄에는 보이지 않는다", async ({
  page,
}) => {
  const first = await createAnswer(page, "사이트에서 확인해 줘");
  await createAnswer(page, "다른 질문", first.conversationId);
  await routeBrowsingAnswers(page, first.conversationId, [first.executionId]);
  await routeCard(page, first.conversationId);
  await routeHandoff(page, first.conversationId, first.executionId);

  await page.goto(`/chat/${first.conversationId}`);
  const answer = page.getByTestId("assistant-message").first();
  const card = answer.getByTestId("request-card");
  await expect(card.getByTestId("handoff-card")).toBeVisible();
  await expect(answer.getByTestId("browser-card")).toHaveCount(0);
  await expect(page.getByTestId("status-line")).toHaveCount(0);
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

test("넘기기를 마치면 이어 간 답은 카드를 새로 만들지 않고, 처음 요청 카드가 이어 간 답까지 끝난 뒤 접히며 사라진다", async ({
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
    (route) => {
      open = false;
      return route.fulfill({ json: { result: "CONTINUE" } });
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
  // 「다 했어요」 가 보낸 이어 가는 글에 비서가 답한다(DECISION97).
  await expect(answers).toHaveCount(2);
  await expect(page.getByTestId("request-card")).toHaveCount(0);
  const seen = await watched();
  expect(seen.cards).toEqual([String(executionId)]);
  expect(seen.closing).toBe(true);
  await expect(answers.last().getByTestId("request-card")).toHaveCount(0);
  await expect(page.getByTestId("browser-card")).toHaveCount(0);
  await expect(page.locator("main")).not.toContainText("끝났어요");
});

test("맡긴 일의 로그인 카드는 그 일 카드 안에 보이고 맡긴 답 아래에 요청 카드를 따로 두지 않는다", async ({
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
  await page.route(`**/api/chat/conversations/${conversationId}/tasks`, (route) =>
    route.fulfill({
      json: {
        cards: [
          {
            taskId: executionId + 1000,
            answerExecutionId: executionId,
            state: "NEEDS_ACTION",
            agent: { code: "shopping", name: "쇼핑 담당", icon: null, color: null },
            startedAt: "2026-11-29T00:00:00Z",
            handoffIds: [handoffId],
            approvalIds: [],
            subtasks: [],
            workTitle: null,
            resultMessageId: null,
            resultExecutionId: null,
          },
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

test("비서가 브라우저를 쓰는 동안 카드의 그림은 카드 폭을 꽉 채우고 브라우저 화면 비율대로 높이를 잡는다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(
    page,
    "사이트에서 읽어 줘",
  );
  await routeBrowsingAnswers(page, conversationId, "all");
  await routeCard(page, conversationId, {
    body: WIDE_FRAME,
    contentType: "image/png",
  });
  // 답이 끝난 뒤 승인한 화면 조작이 도는 중이라 카드는 일하는 중으로 열려 있다.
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
});


/** 그 답의 작업 과정에 보여 주려고 남긴 탭 줄을 넣는다. */
async function routeKeptAnswer(page: Page, conversationId: string, executionId: number) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Turn[];
      await route.fulfill({
        response,
        json: asPage(
          turns.map((turn) =>
            turn.role === "ASSISTANT" && turn.executionId === executionId
              ? {
                  ...turn,
                  activity: {
                    toolCount: 2,
                    subagentCount: 0,
                    durationMs: 1000,
                    uses: [
                      { kind: "TOOL", toolName: "mcp__fos__browser_tab_open", site: null },
                      { kind: "TOOL", toolName: "mcp__fos__browser_tab_keep", site: "map.naver.com", tabId: TAB },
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

test("보여 주려고 남긴 탭은 끝난 답 아래 「열어 둔 탭」 카드로 남고, 누르면 그 탭을 화면으로 열며 탭이 없으면 「탭이 닫혔어요」 다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { conversationId, executionId } = await createAnswer(page, "지도에서 강남역 열어 줘");
  await routeKeptAnswer(page, conversationId, executionId);

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("kept-tab-card");
  await expect(card).toContainText("열어 둔 탭: map.naver.com");
  await card.getByRole("button", { name: "보기" }).click();
  await expect.poll(fake.opens).toHaveLength(1);
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    ["tabs", [{ id: "OTHER", title: "다른 탭", url: "https://example.com", active: true, agent: false }]],
  ]);
  await expect(card.getByTestId("kept-tab-gone")).toHaveText("탭이 닫혔어요");
  await expect(card.getByTestId("kept-tab-screen")).toHaveCount(0);
});

test("남긴 탭이 그대로 있으면 「열어 둔 탭」 카드가 그 탭으로 옮겨 화면을 연다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const { conversationId, executionId } = await createAnswer(page, "지도에서 강남역 열어 줘");
  await routeKeptAnswer(page, conversationId, executionId);

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("kept-tab-card");
  await card.getByRole("button", { name: "보기" }).click();
  await expect.poll(fake.opens).toHaveLength(1);
  await fake.push([
    ["frame", { data: SCREEN_FRAME, width: 400, height: 600 }],
    [
      "tabs",
      [
        { id: "OTHER", title: "다른 탭", url: "https://example.com", active: true, agent: false },
        { id: TAB, title: "지도", url: "https://map.naver.com", active: false, agent: false },
      ],
    ],
  ]);
  await expect(card.getByTestId("kept-tab-screen")).toBeVisible();
  await expect.poll(() => fake.inputs.filter((input) => input.type === "tab")).toEqual([{ type: "tab", id: TAB }]);
  await expect(card.getByTestId("kept-tab-gone")).toHaveCount(0);
});

test("비서가 일을 마치며 닫은 탭은 답의 브라우저 카드에 「탭이 닫혔어요」 로 보인다", async ({
  page,
}) => {
  const { conversationId, executionId } = await createAnswer(page, "사이트에서 읽어 줘");
  await routeBrowsingAnswers(page, conversationId, "all");
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-card`,
    (route) => route.fulfill({ json: { tabId: TAB, site: "news.example.com", live: false } }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/executions/*/browser-frame`,
    (route) => route.fulfill({ status: 404, json: { code: "NOT_FOUND", message: "" } }),
  );
  // 답이 끝난 뒤 승인한 화면 조작이 도는 중이라 카드가 열려 있다.
  await page.route(`**/api/chat/conversations/${conversationId}/connector-actions`, (route) =>
    route.fulfill({
      json: [
        {
          actionId: "0190f5b4-0000-7000-8000-0000000000ae",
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

  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("browser-card");
  await expect(card.getByTestId("browser-card-gone")).toHaveText("탭이 닫혔어요");
  await expect(card.getByTestId("browser-card-frame")).toBeDisabled();
});
